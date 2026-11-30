package it.unibo.esiot.parking.air;

/**
 * Receives what arrives from the Air Monitoring subsystem through AirLink
 * (observer pattern, module-2.4). Implemented by ControlUnitVerticle.
 */
public interface AirListener {

    /** The connection to the broker is ready: the current period and ventilation should be published again. */
    void onBrokerConnected();

    /**
     * A sample has arrived.
     *
     * @param temperature temperature, in °C
     * @param co carbon monoxide, in ppm
     * @param seq sequence number of the sample, or -1 if the ESP32 did not send it
     */
    void onSample(double temperature, double co, long seq);

    /** The ESP32 said it is online, or the broker published its Last Will (offline). */
    void onEspStatus(boolean online);
}
