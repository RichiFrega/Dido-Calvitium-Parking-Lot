#include <Arduino.h>
#include "devices/Fan.h"

Fan::Fan(int pin) : pin(pin) {
    ledcAttach(pin, 25000, 8);
    setLevel(0);
}

void Fan::setLevel(int percent) {
    percent = constrain(percent, 0, 100);
    ledcWrite(pin, map(percent, 0, 100, 0, 255));
}