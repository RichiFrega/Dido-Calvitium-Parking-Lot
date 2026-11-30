#include <Arduino.h>
#include <math.h>
#include "devices/GasSensorMQ7.h"
#include "kernel/Logger.h"

/**
 * MQ7: sensing interval [20ppm,  2000ppm]
 * 
 * V_ADC = VRL * (R2 / (R1 + R2))
 * V_ADC = (ADC value / 4095) * 3,3
 * VRL = V_ADC * ((R1 + R2) / R2)
 * Rs = ((Vc / VRL) - 1) * RL
 * 
 * y = m * x + c
 * 
 *      log10(RS/RO) = m * log10(ppm) + c
 * 
 * ppm = 10^((log10(RS/R0) - c) / m)
 * 
 * Watching the datasheet we can see:
 *  1°: At ppm=100 we have: Rs/R0=1,0
 *  2°: At ppm=1000 we have: Rs/R0=0,22
 *  Clean air: Rs/R0 = 27.5 -> R0 = Rs_air / 27.5
 * 
 * 
 * m = (log10(0,22) - log10(1,0)) / (log10(1000) - log10(100)) = -0,658
 * c = log10(1,0) - (m * log10(100)) = 1,315
 * 
 * so:
 *      m = -0,658
 *      c = 1,315
 *      RL = 10Kohm
 *      R0 = Rs_air / 27.5
 *      Rs = ((Vc / VRL) - 1) * RL = (Vc / (V_ADC * ((R1 + R2) / R2))) -1) * RL =
 *         = (Vc / (((ADC value / 4095) * 3,3 ) * ((R1 + R2) / R2))) -1) * RL
 *      ppm = 10^((log10(RS/R0) - c) / m)
 */

/**
 * MQ7: sensing interval [20ppm, 2000ppm]
 * 
 * V_ADC = VRL * (R2 / (R1 + R2))
 * V_ADC = analogReadMilliVolts(pin) / 1000.0
 * VRL = V_ADC * ((R1 + R2) / R2)
 * Rs = ((Vc / VRL) - 1) * RL
 * 
 * y = m * x + c
 * 
 *      log10(RS/R0) = m * log10(ppm) + c
 * 
 * ppm = 10^((log10(RS/R0) - c) / m)
 * 
 * Watching the datasheet we can see:
 *  1°: At ppm=100 we have: Rs/R0=1,0
 *  2°: At ppm=1000 we have: Rs/R0=0,22
 *  Clean air: Rs/R0 = 27.5 -> R0 = Rs_air / 27.5
 * 
 * m = (log10(0,22) - log10(1,0)) / (log10(1000) - log10(100)) = -0,658
 * c = log10(1,0) - (m * log10(100)) = 1,315
 * 
 * so:
 *      m = -0,658
 *      c = 1,315
 *      RL = 10Kohm
 *      R0 = Rs_air / 27.5
 *      Rs = ((Vc / VRL) - 1) * RL = ((Vc / (V_ADC * ((R1 + R2) / R2))) - 1) * RL
 *      ppm = 10^((log10(RS/R0) - c) / m)
 */

GasSensorMQ7::GasSensorMQ7(int pin, float r0) : pin(pin), R0(r0) {}

/** 
 * float GasSensorMQ7::readRs() {
    int adc_value = analogRead(this->pin);
    if (adc_value <= 0) adc_value = 1;

    float V_adc = (adc_value / 4095.0) * 3.3;

    float VRL = V_adc * ((10.0 + 20.0) / 20.0);

    // if VRL > V_C we can have NaN, if VRL == V_C -> RS=0 -> log10(0) = -inf
    if (VRL >= 5.0) VRL = 5.0 - 0.001;

    return ((5.0 / VRL) - 1.0) * 10.0;
}
*/

float GasSensorMQ7::readRs() {
    float mv = analogReadMilliVolts(this->pin);
    if (mv == 0) mv = 1;

    float V_adc = mv / 1000.0;
    float VRL = V_adc * ((10.0 + 20.0) / 20.0);

    // if VRL > V_C we can have NaN, if VRL == V_C -> RS=0 -> log10(0) = -inf
    if (VRL >= 5.0) VRL = 5.0 - 0.001;

    return ((5.0 / VRL) - 1.0) * 10.0;
}

float GasSensorMQ7::calibrateR0(int samples) {
    float rs_sum = 0.0;
    for (int i = 0; i < samples; i++) {
        rs_sum += readRs();
        delay(50);
    }
    float rs_air = rs_sum / (float)samples;
    this->R0 = rs_air / 27.5;

    Logger.log(String("Calibrated MQ7 R0: ") + this->R0 + " kOhm");
    return this->R0;
}

float GasSensorMQ7::getPPM() {
    float Rs = readRs();
    float ratio = Rs / this->R0;

    float m = -0.658;
    float c = 1.315;

    float ppm = pow(10.0f, (log10(ratio) - c) / m);

    // Range declared in the datasheet
    if (ppm < 20.0) ppm = 20.0;
    if (ppm > 2000.0) ppm = 2000.0;

    Logger.log(String("Measured CO ppm: ") + ppm);
    return ppm;
}