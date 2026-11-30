package it.unibo.esiot.parking.web;

import it.unibo.esiot.parking.model.api.AirMonitor;
import it.unibo.esiot.parking.model.api.History;
import it.unibo.esiot.parking.model.api.ParkingState;

/**
 * What HttpApi needs from the Control Unit. Implemented by ControlUnitVerticle.
 *
 * The model is exposed only to be read: HttpApi turns it into JSON. Every
 * change goes through the command methods, because a change must also reach
 * the other subsystems (for example, closing the parking lot sends PARK:CLOSED
 * to the Gate and records an event).
 */
public interface ControlUnitService {

    /* ---------- reading ---------- */

    ParkingState parking();

    AirMonitor air();

    History history();

    /** CONNECTED, SLEEPING or DISCONNECTED. */
    String gateLinkState();

    /** OPEN, CLOSED or UNKNOWN. */
    String barrierState();

    /** True if the ESP32 said it is online or has sent a recent sample. */
    boolean isEspOnline();

    /* ---------- commands ---------- */

    /** Operator reset of the air alarm. False if the level was not ALARM. */
    boolean resetAlarm();

    /** Sends CMD:OPEN to the Gate. False if the Gate is not connected. */
    boolean openGate();

    void closeParking();

    void openParking();

    /** Manual ventilation, from 0 to 100 (the range is checked by the caller). */
    void setManualVentilation(int level);

    void setAutoVentilation();

    /**
     * Changes the capacity and tells the Gate the new free spots.
     *
     * @throws IllegalArgumentException if the capacity is not valid
     */
    void changeCapacity(int capacity);
}
