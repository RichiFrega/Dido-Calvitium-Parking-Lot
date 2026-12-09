#include <Arduino.h>
#include "devices/TempSensorTMP36.h"
#include "kernel/Logger.h"
#include "config.h"

/**
 * - TMP36: sensing interval [-40°C, +125°C] mapped linearly in [0.1Vdc, 1.7Vdc]
 * - 0°C => tension: 500mV (0.5V)
 * - change of 1°C => change of 10mV (0.01V)
 * - precision: +- 2°C
 *  formula °C = (Voltage - Offset) / stepVoltPerDegree
 *  formula °C = (Voltage - 0.5) / 0.01
 *  where:
 *  - Voltage = analogReadMilliVolts(pin) / 1000.0
 *  - 0.5 = Tension at 0°C [V]
 *  - 0.01 = stepVoltPerDegree [V/°C]
 */

TempSensorTMP36::TempSensorTMP36(int pin) : pin(pin) {}

float TempSensorTMP36::getTemperature() {
    float sum = 0;
    for (int i = 0; i < TMP36_NUMBER_OF_SAMPLES; i++) {
        float voltage = analogReadMilliVolts(this->pin) / 1000.0;
        float tempInCelsius = (voltage - 0.5) / 0.01;
        sum += tempInCelsius;
        Logger.log(String(i + 1) + String("° Measured Temperature:") + tempInCelsius + String("°C"));
    }
    float avg = sum / TMP36_NUMBER_OF_SAMPLES;
    Logger.log(String("Average Temp:") + avg + String("°C"));
    return avg;
}