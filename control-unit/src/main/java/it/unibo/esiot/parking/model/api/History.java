package it.unibo.esiot.parking.model.api;

import java.util.List;

/**
 * History kept by the Control Unit for the dashboard (GET /api/history,
 * doc/interfacce.md, §5.2): the last events, the last air samples and the
 * statistics of temperature and CO since midnight.
 *
 * Times are in milliseconds since 1/1/1970. Lists are ordered from the oldest
 * to the most recent, so the dashboard can pass them straight to a chart.
 */
public interface History {

    /** Kinds of event, with the names used by the API. */
    enum EventType {
        ENTER, EXIT, ABORT, MANUAL_OPEN, REMOTE_OPEN,
        ALARM_ON, ALARM_OFF, ALARM_RESET, PARKING_CLOSED, PARKING_OPENED
    }

    /** Something that happened, and when. */
    record Event(long timestamp, EventType type) { }

    /** One air sample: when it arrived, temperature in °C, CO in ppm. */
    record Sample(long timestamp, double temperature, double co) { }

    /** Minimum, maximum and average of a quantity over count samples (all 0 when count is 0). */
    record Stats(double min, double max, double avg, int count) { }

    /** Records an event. */
    void addEvent(EventType type, long timestamp);

    /** Records an air sample and adds it to the statistics of its day. */
    void addSample(double temperature, double co, long timestamp);

    /** The last n events (fewer if there are not so many), oldest first. */
    List<Event> lastEvents(int n);

    /** The last n air samples (fewer if there are not so many), oldest first. */
    List<Sample> lastSamples(int n);

    /** Statistics of the temperature since statsSince(). */
    Stats temperatureStats();

    /** Statistics of the CO since statsSince(). */
    Stats coStats();

    /** Start of the period covered by the statistics: midnight of the current day. */
    long statsSince();
}
