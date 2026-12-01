#ifndef __GAS_SENSOR_MQ7__
#define __GAS_SENSOR_MQ7__

#include "GasSensor.h"

class GasSensorMQ7: public GasSensor {
    private:
        int pin;
        float R0;
        float readRs();

    public:
        GasSensorMQ7(int pin, float r0 = 1.0);
        float calibrateR0(int samples = 50);
        virtual float getPPM();
};

#endif