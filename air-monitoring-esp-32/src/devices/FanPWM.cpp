#include <Arduino.h>
#include "devices/FanPWM.h"

FanPWM::FanPWM(int pin) : pin(pin) {
    ledcAttach(pin, 1000, 8);
    setLevel(0);
}

void FanPWM::setLevel(int percent) {
    percent = constrain(percent, 0, 100);
    ledcWrite(pin, map(percent, 0, 100, 0, 255));
}