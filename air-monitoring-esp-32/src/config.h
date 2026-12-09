#ifndef __CONFIG__
#define __CONFIG__

#include "secrets.h"

#define GAS_PIN 34
#define TEMP_PIN 35
#define FAN_PIN 25
#define RED_LED 26
#define GREEN_LED 27

#define RETRY_RECONNECTION_DELAY_MS 5000
constexpr float MQ7_R0 = 1.60;
#define MQ7_NUMBER_OF_SAMPLES 10
#define TMP36_NUMBER_OF_SAMPLES 5

#define MQTT_BROKER "broker.mqtt-dashboard.com"
#define MQTT_PORT 1883
#define MQTT_TOPIC "Dido-Calvitium-Parking-Lot/parking/air"
#define MQTT_TOPIC_DATA "data"
#define MQTT_TOPIC_CONFIGURATION "config"
#define MQTT_TOPIC_VENTILATION "ventilation"
#define MQTT_TOPIC_STATUS "status"


#endif
