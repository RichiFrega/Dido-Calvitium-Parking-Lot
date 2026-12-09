#ifndef __FAN_PWM__
#define __FAN_PWM__

#include "Fan.h"

class FanPWM: public Fan {
    private:
        int pin;

    public:
        FanPWM(int pin);
        virtual void setLevel(int percent);
};

#endif