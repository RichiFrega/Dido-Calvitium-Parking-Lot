package it.unibo.esiot.parking.model.impl;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import it.unibo.esiot.parking.model.api.History;

/**
 * History kept in memory: at most maxSize events and maxSize samples. When a
 * list is full, the oldest element is dropped (a bounded queue).
 *
 * The statistics restart at midnight: the first sample of a new day resets them.
 */
public class HistoryImpl implements History {

    private final int maxSize;
    private final ZoneId zone;

    private final Deque<Event> events = new ArrayDeque<>();
    private final Deque<Sample> samples = new ArrayDeque<>();

    private final Accumulator temperature = new Accumulator();
    private final Accumulator co = new Accumulator();
    private long dayStart;       // midnight of the day of the statistics, in ms
    private long nextDayStart;   // midnight of the following day, in ms

    /**
     * @param maxSize how many events and how many samples to keep, at least 1
     * @param zone time zone used to find midnight, for example ZoneId.systemDefault()
     * @throws IllegalArgumentException if maxSize is less than 1
     */
    public HistoryImpl(final int maxSize, final ZoneId zone) {
        if (maxSize < 1) {
            throw new IllegalArgumentException("maxSize must be at least 1, received " + maxSize);
        }
        this.maxSize = maxSize;
        this.zone = zone;
        startDay(System.currentTimeMillis());
    }

    @Override
    public void addEvent(final EventType type, final long timestamp) {
        addBounded(this.events, new Event(timestamp, type));
    }

    @Override
    public void addSample(final double temperature, final double co, final long timestamp) {
        addBounded(this.samples, new Sample(timestamp, temperature, co));
        if (timestamp >= this.nextDayStart) {
            startDay(timestamp);
        }
        this.temperature.add(temperature);
        this.co.add(co);
    }

    @Override
    public List<Event> lastEvents(final int n) {
        return last(this.events, n);
    }

    @Override
    public List<Sample> lastSamples(final int n) {
        return last(this.samples, n);
    }

    @Override
    public Stats temperatureStats() {
        return this.temperature.stats();
    }

    @Override
    public Stats coStats() {
        return this.co.stats();
    }

    @Override
    public long statsSince() {
        return this.dayStart;
    }

    /** Computes midnight of the day of the given instant and resets the statistics. */
    private void startDay(final long timestamp) {
        final LocalDate day = Instant.ofEpochMilli(timestamp).atZone(this.zone).toLocalDate();
        this.dayStart = day.atStartOfDay(this.zone).toInstant().toEpochMilli();
        this.nextDayStart = day.plusDays(1).atStartOfDay(this.zone).toInstant().toEpochMilli();
        this.temperature.reset();
        this.co.reset();
    }

    /** Adds at the end; if the queue grows beyond maxSize, removes the oldest element. */
    private <T> void addBounded(final Deque<T> queue, final T element) {
        queue.addLast(element);
        if (queue.size() > this.maxSize) {
            queue.removeFirst();
        }
    }

    /** A copy of the last n elements of the queue, oldest first. */
    private static <T> List<T> last(final Deque<T> queue, final int n) {
        final List<T> all = new ArrayList<>(queue);
        final int from = Math.max(0, all.size() - n);
        return List.copyOf(all.subList(from, all.size()));
    }

    /** Running minimum, maximum and sum of a quantity, without keeping the values. */
    private static final class Accumulator {

        private double min;
        private double max;
        private double sum;
        private int count;

        void add(final double value) {
            if (this.count == 0 || value < this.min) {
                this.min = value;
            }
            if (this.count == 0 || value > this.max) {
                this.max = value;
            }
            this.sum += value;
            this.count++;
        }

        void reset() {
            this.sum = 0;
            this.count = 0;
        }

        Stats stats() {
            if (this.count == 0) {
                return new Stats(0, 0, 0, 0);
            }
            return new Stats(this.min, this.max, this.sum / this.count, this.count);
        }
    }
}
