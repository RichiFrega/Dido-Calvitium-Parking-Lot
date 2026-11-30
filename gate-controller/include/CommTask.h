#ifndef __COMM_TASK__
#define __COMM_TASK__

#include <Arduino.h>
#include "Task.h"
#include "ParkingContext.h"

/* COMMUNICATION WITH THE CONTROL UNIT (doc/interfacce.md, §3) */
constexpr unsigned long COMM_TASK_MS    = 100UL;   // period of the CommTask
constexpr unsigned long HELLO_PERIOD_MS = 1000UL;  // HELLO every second until the CU answers (§3.4, §3.6)
constexpr unsigned long LINK_TIMEOUT_MS = 6000UL;  // no message from the CU for 6 s = degraded mode (§3.6)
constexpr uint8_t       LINE_SIZE       = 32;      // longest line, terminator included (§3.1)

/*
 * Serial protocol with the Control Unit: the Arduino side of GateLink.
 *
 * At every tick it:
 * - reads the lines sent by the CU and applies them to the ParkingContext
 *   (FREE, ALARM, PARK, CMD:OPEN) or answers them (PING -> PONG);
 * - sends the events queued by the other tasks (EV, GATE, BTN, SLEEP, WAKE);
 * - checks the link: HELLO until the CU answers, degraded mode after 6 s of silence.
 *
 * Only this task writes protocol lines on the serial; the other tasks may write
 * only debug lines starting with '#'.
 */
class CommTask : public Task
{
public:
    CommTask(ParkingContext *context);
    void init(int period);
    void tick();

private:
    ParkingContext *context;

    char line[LINE_SIZE];        // characters of the line being received
    uint8_t lineLength;          // how many characters are in line
    bool lineTooLong;            // the current line overflowed: it will be discarded

    bool connected;              // a message from the CU has arrived since startup
    unsigned long lastContact;   // millis() of the last message from the CU
    unsigned long lastHello;     // millis() of the last HELLO sent

    void readLines();
    void handleLine();
    void sendEvents();
    void checkLink();
    void sendHello();
};

#endif
