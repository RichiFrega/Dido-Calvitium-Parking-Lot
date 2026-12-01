#include "CommTask.h"
#include <stdlib.h>
#include <string.h>

/* The protocol line for an event, or nullptr for EV_NONE. F() keeps the text in flash, not in RAM. */
static const __FlashStringHelper *messageFor(GateEvent e)
{
    switch (e)
    {
    case EV_ENTER:       return F("EV:ENTER");
    case EV_EXIT:        return F("EV:EXIT");
    case EV_ABORT:       return F("EV:ABORT");
    case EV_GATE_OPEN:   return F("GATE:OPEN");
    case EV_GATE_CLOSED: return F("GATE:CLOSED");
    case EV_BUTTON_OPEN: return F("BTN:OPEN");
    case EV_SLEEP:       return F("SLEEP");
    case EV_WAKE:        return F("WAKE");
    default:             return nullptr;
    }
}

CommTask::CommTask(ParkingContext *context)
{
    this->context = context;
}

void CommTask::init(int period)
{
    Task::init(period);
    lineLength = 0;
    lineTooLong = false;
    connected = false;
    lastContact = millis();
    lastHello = 0;
    sendHello();
}

void CommTask::tick()
{
    readLines();
    sendEvents();
    checkLink();
}

/* Collects the received characters; at every '\n' the line is complete. */
void CommTask::readLines()
{
    while (Serial.available() > 0)
    {
        char c = (char)Serial.read();
        if (c == '\r')
        {
            continue;                     // the CU may send "\r\n"
        }
        if (c == '\n')
        {
            if (!lineTooLong && lineLength > 0)
            {
                line[lineLength] = '\0';  // a C string ends with the character 0
                handleLine();
            }
            lineLength = 0;
            lineTooLong = false;
        }
        else if (lineLength < LINE_SIZE - 1)
        {
            line[lineLength] = c;
            lineLength++;
        }
        else
        {
            lineTooLong = true;           // longer than the protocol allows: discarded
        }
    }
}

/* Applies one line received from the CU (§3.3). */
void CommTask::handleLine()
{
    lastContact = millis();
    connected = true;

    if (strncmp(line, "FREE:", 5) == 0)
    {
        char *end;
        long n = strtol(line + 5, &end, 10);
        if (end == line + 5 || *end != '\0' || n < 0)
        {
            Serial.print(F("# malformed message: "));
            Serial.println(line);
            return;
        }
        context->setFreeSpots((int)n);
        if (context->isOffline())
        {
            context->setOffline(false);   // the CU has the counters: back to normal (§3.6)
            Serial.println(F("# CU back: degraded mode off"));
        }
    }
    else if (strcmp(line, "ALARM:ON") == 0)
    {
        context->setAlarm(true);
    }
    else if (strcmp(line, "ALARM:OFF") == 0)
    {
        context->setAlarm(false);
    }
    else if (strcmp(line, "PARK:CLOSED") == 0)
    {
        context->setParkingClosed(true);
    }
    else if (strcmp(line, "PARK:OPEN") == 0)
    {
        context->setParkingClosed(false);
    }
    else if (strcmp(line, "CMD:OPEN") == 0)
    {
        context->requestOpen();
    }
    else if (strcmp(line, "PING") == 0)
    {
        Serial.println(F("PONG"));
    }
    else
    {
        Serial.print(F("# unknown message: "));
        Serial.println(line);
    }
}

/* Sends the queued events, oldest first. In degraded mode they are only counted (§3.6). */
void CommTask::sendEvents()
{
    while (context->hasEvent())
    {
        GateEvent e = context->takeEvent();
        if (context->isOffline())
        {
            continue;      // entries and exits are in the HELLO counters
        }
        const __FlashStringHelper *message = messageFor(e);
        if (message != nullptr)
        {
            Serial.println(message);
        }
        if (e == EV_SLEEP || e == EV_WAKE)
        {
            lastContact = millis();   // the silence around sleep is expected
        }
    }
}

/* HELLO until the CU answers; degraded mode if the CU is silent for too long. */
void CommTask::checkLink()
{
    unsigned long now = millis();

    if (!context->isOffline() && now - lastContact > LINK_TIMEOUT_MS)
    {
        context->setOffline(true);
        Serial.println(F("# CU not responding: degraded mode on"));
    }

    if ((!connected || context->isOffline()) && now - lastHello >= HELLO_PERIOD_MS)
    {
        sendHello();
    }
}

/* HELLO:<entries>:<exits>, with the counters of the degraded mode (0:0 otherwise). */
void CommTask::sendHello()
{
    Serial.print(F("HELLO:"));
    Serial.print(context->getOfflineEntries());
    Serial.print(':');
    Serial.println(context->getOfflineExits());
    lastHello = millis();
}
