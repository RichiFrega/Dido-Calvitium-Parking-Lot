package it.unibo.esiot.parking;

import java.time.ZoneId;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.vertx.core.AbstractVerticle;
import io.vertx.core.json.JsonObject;
import it.unibo.esiot.parking.air.AirLink;
import it.unibo.esiot.parking.air.AirListener;
import it.unibo.esiot.parking.gate.CommChannel;
import it.unibo.esiot.parking.gate.GateLink;
import it.unibo.esiot.parking.gate.GateListener;
import it.unibo.esiot.parking.gate.SerialChannel;
import it.unibo.esiot.parking.model.api.AirMonitor;
import it.unibo.esiot.parking.model.api.History;
import it.unibo.esiot.parking.model.api.History.EventType;
import it.unibo.esiot.parking.model.api.ParkingState;
import it.unibo.esiot.parking.model.impl.AirMonitorImpl;
import it.unibo.esiot.parking.model.impl.HistoryImpl;
import it.unibo.esiot.parking.model.impl.ParkingStateImpl;
import it.unibo.esiot.parking.web.ControlUnitService;
import it.unibo.esiot.parking.web.HttpApi;

/**
 * Main verticle of the Control Unit.
 *
 * It creates the model (ParkingState, AirMonitor, History) and the three links
 * (GateLink, AirLink, HttpApi), starts them and connects them to each other.
 * The decisions are taken here: the links only translate messages, the model
 * only keeps the state and its rules.
 *
 * It plays three roles, one per interface:
 * - GateListener: GateLink tells it what happens at the Gate;
 * - AirListener: AirLink tells it what arrives from the ESP32;
 * - ControlUnitService: HttpApi reads the state and sends the operator's commands.
 *
 * All the links run on the event loop of this verticle, so the model is never
 * modified by two threads at the same time (Reactor pattern, module-2.4).
 */
public class ControlUnitVerticle extends AbstractVerticle implements GateListener, AirListener, ControlUnitService {

    private static final Logger LOG = LoggerFactory.getLogger(ControlUnitVerticle.class);

    /** Events and samples kept in memory: the most that GET /api/history can ask for. */
    private static final int HISTORY_SIZE = 1000;

    /** A sample is "recent" if it arrived within this many sampling periods (§4.3). */
    private static final int RECENT_PERIODS = 3;

    private ParkingState parking;
    private AirMonitor air;
    private History history;

    private GateLink gateLink;
    private AirLink airLink;
    private HttpApi httpApi;

    private String barrier = "UNKNOWN";      // OPEN, CLOSED or UNKNOWN, from the GATE messages
    private boolean espSaidOnline;           // last status published by the ESP32
    private long lastSeq = -1;               // seq of the last sample, -1 if unknown
    private long publishedPeriod = -1;       // last values published to the ESP32,
    private int publishedVentilation = -1;   // -1 = publish again at the next chance

    @Override
    public void start() {
        final JsonObject conf = config();

        this.parking = new ParkingStateImpl(section(conf, "parking").getInteger("capacity", 5));
        this.air = createAirMonitor(section(conf, "air"));
        this.history = new HistoryImpl(HISTORY_SIZE, ZoneId.systemDefault());

        this.gateLink = createGateLink(section(conf, "serial"), section(conf, "gate"));
        this.airLink = createAirLink(section(conf, "mqtt"));
        this.httpApi = createHttpApi(section(conf, "http"));

        final String portName = section(conf, "serial").getString("port", "");
        if (portName.isBlank()) {
            LOG.warn("No serial port in the configuration (serial.port): the Gate is not connected");
        } else {
            this.gateLink.start();
        }
        this.airLink.start();
        this.httpApi.start();
        LOG.info("Control Unit ready: capacity {}, {} free spots", this.parking.getSpots(), this.parking.getFreeSpots());
    }

    @Override
    public void stop() {
        this.gateLink.stop();
        this.airLink.stop();
        this.httpApi.stop();
    }

    /* ---------- creation of the parts, from the configuration ---------- */

    /** A section of the configuration, or an empty object if it is missing (so the defaults are used). */
    private static JsonObject section(final JsonObject conf, final String name) {
        return conf.getJsonObject(name, new JsonObject());
    }

    /** Thresholds and periods of the air quality state machine (doc/interfacce.md, §2). */
    private static AirMonitor createAirMonitor(final JsonObject airConf) {
        return new AirMonitorImpl(
                airConf.getDouble("c1Ppm", 25.0),
                airConf.getDouble("c2Ppm", 100.0),
                airConf.getDouble("t1C", 35.0),
                airConf.getDouble("t2C", 50.0),
                airConf.getLong("dtSeconds", 10L) * 1000,     // the configuration is in seconds, AirMonitor wants ms
                airConf.getLong("f1PeriodMs", 5000L),
                airConf.getLong("f2PeriodMs", 1000L));
    }

    private GateLink createGateLink(final JsonObject serialConf, final JsonObject gateConf) {
        final CommChannel channel = new SerialChannel(
                serialConf.getString("port", ""),
                serialConf.getInteger("baudRate", 115200));
        return new GateLink(this.vertx, channel, this,
                gateConf.getLong("pingPeriodMs", 2000L),
                gateConf.getLong("linkTimeoutMs", 6000L));
    }

    private AirLink createAirLink(final JsonObject mqttConf) {
        return new AirLink(this.vertx, this,
                mqttConf.getString("host", "localhost"),
                mqttConf.getInteger("port", 1883),
                mqttConf.getString("clientId", "control-unit"),
                mqttConf.getString("topicRoot", "parking"));
    }

    private HttpApi createHttpApi(final JsonObject httpConf) {
        return new HttpApi(this.vertx, this,
                httpConf.getInteger("port", 8080),
                httpConf.getString("dashboardDir", "../dashboard"));
    }

    /* ---------- GateListener: what happens at the Gate ---------- */

    @Override
    public void onHello(final int entered, final int exited) {
        LOG.info("Gate connected ({} entries and {} exits counted while offline)", entered, exited);
        // occupied += entered - exited, kept between 0 and the capacity by the guards of ParkingState (§3.2)
        final int delta = entered - exited;
        for (int i = 0; i < delta; i++) {
            this.parking.newAccess();
        }
        for (int i = 0; i < -delta; i++) {
            this.parking.exit();
        }
        sendFullState();
    }

    @Override
    public void onWake() {
        LOG.info("Gate awake");
        sendFullState();
    }

    @Override
    public void onEnter() {
        if (this.parking.newAccess()) {
            LOG.info("Car entered: {} free spots", this.parking.getFreeSpots());
        } else {
            LOG.warn("EV:ENTER received with the parking lot already full: not counted");
        }
        this.history.addEvent(EventType.ENTER, System.currentTimeMillis());
        this.gateLink.sendFree(this.parking.getFreeSpots());
    }

    @Override
    public void onExit() {
        if (this.parking.exit()) {
            LOG.info("Car exited: {} free spots", this.parking.getFreeSpots());
        } else {
            LOG.warn("EV:EXIT received with the parking lot already empty: not counted");
        }
        this.history.addEvent(EventType.EXIT, System.currentTimeMillis());
        this.gateLink.sendFree(this.parking.getFreeSpots());
    }

    @Override
    public void onAbort() {
        LOG.info("Transit aborted: the car did not pass within T1");
        this.history.addEvent(EventType.ABORT, System.currentTimeMillis());
    }

    @Override
    public void onGateOpen() {
        this.barrier = "OPEN";
    }

    @Override
    public void onGateClosed() {
        this.barrier = "CLOSED";
    }

    @Override
    public void onButtonOpen() {
        LOG.info("Manual opening button pressed");
        this.history.addEvent(EventType.MANUAL_OPEN, System.currentTimeMillis());
    }

    @Override
    public void onLinkLost() {
        LOG.warn("Gate not responding: waiting for it to reconnect");
        this.barrier = "UNKNOWN";
    }

    /** Full state for the Gate, sent after HELLO and WAKE (doc/interfacce.md, §3.4). */
    private void sendFullState() {
        this.gateLink.sendFree(this.parking.getFreeSpots());
        this.gateLink.sendAlarm(this.air.getLevel() == AirMonitor.Level.ALARM);
        this.gateLink.sendPark(this.parking.isClosed());
    }

    /* ---------- AirListener: what arrives from the ESP32 ---------- */

    @Override
    public void onBrokerConnected() {
        // retained values on the broker may be old: publish the current ones again
        this.publishedPeriod = -1;
        this.publishedVentilation = -1;
        publishAirOutputs();
    }

    @Override
    public void onSample(final double temperature, final double co, final long seq) {
        final long now = System.currentTimeMillis();
        if (seq >= 0 && this.lastSeq >= 0 && seq != this.lastSeq + 1) {
            LOG.info("Sample {} after {}: samples lost, or the ESP32 restarted", seq, this.lastSeq);
        }
        this.lastSeq = seq;
        this.history.addSample(temperature, co, now);

        final AirMonitor.Level before = this.air.getLevel();
        if (this.air.analyzeSample(co, temperature, now)) {
            final AirMonitor.Level after = this.air.getLevel();
            LOG.info("Air level {} -> {} (CO {} ppm, temperature {} C)", before, after, co, temperature);
            if (after == AirMonitor.Level.ALARM) {
                this.history.addEvent(EventType.ALARM_ON, now);
                this.gateLink.sendAlarm(true);
            }
        }
        publishAirOutputs();
    }

    @Override
    public void onEspStatus(final boolean online) {
        LOG.info("ESP32 {}", online ? "online" : "offline");
        this.espSaidOnline = online;
    }

    /**
     * Publishes the sampling period and the ventilation level, but only if they
     * changed since the last time: in WARNING the ventilation changes with every
     * sample, the period only when the level changes.
     */
    private void publishAirOutputs() {
        final long period = this.air.getSamplingPeriodMs();
        if (period != this.publishedPeriod) {
            this.airLink.publishSamplingPeriod(period);
            this.publishedPeriod = period;
        }
        final int ventilation = this.air.getVentilationLevel();
        if (ventilation != this.publishedVentilation) {
            this.airLink.publishVentilation(ventilation);
            this.publishedVentilation = ventilation;
        }
    }

    /* ---------- ControlUnitService: reading, for HttpApi ---------- */

    @Override
    public ParkingState parking() {
        return this.parking;
    }

    @Override
    public AirMonitor air() {
        return this.air;
    }

    @Override
    public History history() {
        return this.history;
    }

    @Override
    public String gateLinkState() {
        return switch (this.gateLink.getLinkState()) {
            case CONNECTED -> "CONNECTED";
            case SLEEPING -> "SLEEPING";
            case WAITING_HELLO -> "DISCONNECTED";
        };
    }

    @Override
    public String barrierState() {
        return this.barrier;
    }

    @Override
    public boolean isEspOnline() {
        if (!this.airLink.isConnected()) {
            return false;
        }
        final long recent = RECENT_PERIODS * this.air.getSamplingPeriodMs();
        final boolean recentSample = this.air.getLastSampleTime().isPresent()
                && System.currentTimeMillis() - this.air.getLastSampleTime().getAsLong() <= recent;
        return this.espSaidOnline || recentSample;
    }

    /* ---------- ControlUnitService: commands of the operator ---------- */

    @Override
    public boolean resetAlarm() {
        if (!this.air.reset()) {
            return false;
        }
        LOG.info("Air alarm reset by the operator");
        this.history.addEvent(EventType.ALARM_RESET, System.currentTimeMillis());
        this.gateLink.sendAlarm(false);
        publishAirOutputs();
        return true;
    }

    @Override
    public boolean openGate() {
        if (this.gateLink.getLinkState() != GateLink.LinkState.CONNECTED) {
            return false;
        }
        this.gateLink.sendOpenCommand();
        this.history.addEvent(EventType.REMOTE_OPEN, System.currentTimeMillis());
        return true;
    }

    @Override
    public void closeParking() {
        if (this.parking.close()) {
            LOG.info("Parking lot closed by the operator");
            this.history.addEvent(EventType.PARKING_CLOSED, System.currentTimeMillis());
            this.gateLink.sendPark(true);
        }
    }

    @Override
    public void openParking() {
        if (this.parking.open()) {
            LOG.info("Parking lot opened by the operator");
            this.history.addEvent(EventType.PARKING_OPENED, System.currentTimeMillis());
            this.gateLink.sendPark(false);
        }
    }

    @Override
    public void setManualVentilation(final int level) {
        this.air.setManualVentilation(level);
        publishAirOutputs();
    }

    @Override
    public void setAutoVentilation() {
        this.air.setAutoVentilation();
        publishAirOutputs();
    }

    @Override
    public void changeCapacity(final int capacity) {
        this.parking.changeSpots(capacity);
        LOG.info("Capacity changed to {}", capacity);
        this.gateLink.sendFree(this.parking.getFreeSpots());
    }
}
