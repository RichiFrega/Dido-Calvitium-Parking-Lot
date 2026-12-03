#include "GateTask.h"
#include <Arduino.h>
#include "config.h"
#include <avr/sleep.h>

GateTask::GateTask(ProximitySensor *sensorA, ProximitySensor *sensorB,
                   ServoMotor *barrier, ParkingContext *context)
{
    this->sensorA = sensorA;
    this->sensorB = sensorB;
    this->barrier = barrier;
    this->context = context;
}

static void wakeUp() {}

void GateTask::setState(State s)
{
    state = s;
    stateStart = millis();

    switch (s)
    {
    case CLOSED:
        Serial.println(F("# Gate -> CLOSED"));
        break;
    case OPENING:
        if (direction == ENTERING)
            Serial.println(F("# Gate -> OPENING (entering)"));
        else if (direction == EXITING)
            Serial.println(F("# Gate -> OPENING (exiting)"));
        else
            Serial.println(F("# Gate -> OPENING (manual)"));
        break;
    case OPEN:
        if (direction == ENTERING)
            Serial.println(F("# Gate -> OPEN (entering)"));
        else if (direction == EXITING)
            Serial.println(F("# Gate -> OPEN (exiting)"));
        else
            Serial.println(F("# Gate -> OPEN (manual)"));
        break;
    case WAIT_CLEAR:
        Serial.println(F("# Gate -> WAIT_CLEAR"));
        break;
    case CLOSING:
        Serial.println(F("# Gate -> CLOSING"));
        break;
    case GOING_TO_SLEEP:
        Serial.println(F("# Gate -> GOING_TO_SLEEP"));
        break;
    }
}

unsigned long GateTask::elapsedInState()
{
    return millis() - stateStart;
}

void GateTask::init(int period)
{
    Task::init(period);
    barrier->on();
    barrier->setPosition(BARRIER_ANGLE_CLOSED);
    delay(BARRIER_TRAVEL_MS); // only at startup: the scheduler is not running yet
    barrier->off();
    passed = false;
    direction = ENTERING;
    setState(CLOSED);
    sampleA = true;
}

void GateTask::openFor(Direction d)
{
    barrier->on();
    barrier->setPosition(BARRIER_ANGLE_OPEN);
    direction = d;
    passed = false;
    setState(OPENING);
}

void GateTask::sleepNow()
{
    Serial.println(F("# going to sleep"));
    Serial.flush();
    barrier->off();
    EIFR = bit(INTF1); // clear any old INT1 edge, or we wake up immediately
    attachInterrupt(digitalPinToInterrupt(PIN_PIR), wakeUp, RISING);

    set_sleep_mode(SLEEP_MODE_PWR_DOWN);
    do
    {
        sleep_enable();
        sleep_mode();    // the CPU stops here
        sleep_disable(); // ...and continues here
    } while (digitalRead(PIN_PIR) == LOW && digitalRead(PIN_BUTTON) == LOW); // spurious wake-up: sleep again

    detachInterrupt(digitalPinToInterrupt(PIN_PIR));
    Serial.println(F("# woke up"));
}

void GateTask::tick()
{
    if (sampleA)
    {
        sensorA->sample();
    }
    else
    {
        sensorB->sample();
    }
    sampleA = !sampleA;

    bool a = sensorA->isDetected();
    bool b = sensorB->isDetected();

    bool openRequest = context->takeOpenRequest(); // leggo ad ogni tick

    switch (state)
    {
    case CLOSED:
    {
        if (a && !b && context->canEnter())
        {
            openFor(ENTERING);
        }
        else if (!a && b)
        {
            openFor(EXITING);
        }
        else if (openRequest)
        {
            openFor(MANUAL); // non controllo canEnter()
        }
        else if (elapsedInState() >= T_SLEEP_MS && !context->isAlarmOn() && !context->isOffline())
        {
            context->registerSleep();
            setState(GOING_TO_SLEEP);
        }

        break;
    }

    case OPENING:
    {
        if (elapsedInState() >= BARRIER_TRAVEL_MS)
        {
            barrier->off();
            context->registerGateOpen();
            setState(OPEN);
        }

        break;
    }

    case OPEN:
    {
        if (direction == MANUAL)
        {
            if (elapsedInState() >= T1_MS)
            {
                setState(WAIT_CLEAR); // transito non contato
            }
            break;
        }

        bool opposite = (direction == ENTERING) ? b : a;

        if (opposite)
        {
            passed = true; // il veicolo è al sensore opposto
        }
        else if (passed)
        {
            if (direction == ENTERING) // ha raggiunto l'opposto e l'ha liberato
            {
                context->registerEnter();
            }
            else
            {
                context->registerExit();
            }
            setState(WAIT_CLEAR);
        }
        else if (elapsedInState() >= T1_MS) // mai arrivato entro T1
        {
            context->registerAbort();
            setState(WAIT_CLEAR);
        }

        break;
    }

    case WAIT_CLEAR:
    {
        if (!a && !b) // entrambi i sensori liberi
        {
            barrier->on();
            barrier->setPosition(BARRIER_ANGLE_CLOSED);
            setState(CLOSING);
        }

        break;
    }

    case CLOSING:
    {
        if (elapsedInState() >= BARRIER_TRAVEL_MS) // attesa per la chiusura
        {
            barrier->off();
            context->registerGateClosed();
            setState(CLOSED);
        }
        else if (a || b) // ostacolo durante la chiusura
        {
            barrier->setPosition(BARRIER_ANGLE_OPEN);
            setState(WAIT_CLEAR);
        }

        break;
    }

    case GOING_TO_SLEEP:
    {
        if (a || b || openRequest || context->isAlarmOn())
        {
            context->registerWake();
            setState(CLOSED); // something happened: do not sleep
        }
        else if (!context->hasEvent())
        { // SLEEP has been sent by the CommTask
            sleepNow();
            context->registerWake();
            setState(CLOSED);
        }
        break;
    }
    }
}