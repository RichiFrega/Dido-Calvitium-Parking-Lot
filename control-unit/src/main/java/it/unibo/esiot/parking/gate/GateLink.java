package it.unibo.esiot.parking.gate;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.vertx.core.Context;
import io.vertx.core.Vertx;

/**
 * Protocol with the Gate Controller (doc/interfacce.md, §3), on top of a CommChannel.
 *
 * It translates lines into calls and calls into lines: what the Arduino says
 * becomes a call to the GateListener, and the send methods become lines for the
 * Arduino. It takes no decision: counting cars is the job of the listener.
 *
 * The connection is a small state machine (module-2.2):
 * - WAITING_HELLO: the port is open, nothing is sent (the Arduino has just restarted);
 * - CONNECTED: HELLO has arrived, PING is sent every pingPeriodMs;
 * - SLEEPING: the Gate sent SLEEP, no PING until WAKE.
 * If no line arrives for linkTimeoutMs while CONNECTED, it goes back to WAITING_HELLO:
 * the Gate in degraded mode sends HELLO every second (§3.6).
 *
 * If the port does not open, or disappears because the cable is unplugged, it
 * tries again every RETRY_MS.
 */
public class GateLink {

    private static final Logger LOG = LoggerFactory.getLogger(GateLink.class);

    /** Time between two attempts to open the serial port, in milliseconds. */
    private static final long RETRY_MS = 5000;

    /** State of the connection with the Gate. */
    public enum LinkState { WAITING_HELLO, CONNECTED, SLEEPING }

    private final Vertx vertx;
    private final CommChannel channel;
    private final GateListener listener;
    private final long pingPeriodMs;
    private final long linkTimeoutMs;

    private Context context;            // event loop of the verticle that started this link
    private LinkState state = LinkState.WAITING_HELLO;
    private boolean channelOpen;        // false while the port is closed and being retried
    private boolean stopped;
    private long lastContact;           // time of the last line received, in ms
    private long timerId = -1;          // id of the Vert.x periodic timer

    public GateLink(final Vertx vertx, final CommChannel channel, final GateListener listener,
            final long pingPeriodMs, final long linkTimeoutMs) {
        this.vertx = vertx;
        this.channel = channel;
        this.listener = listener;
        this.pingPeriodMs = pingPeriodMs;
        this.linkTimeoutMs = linkTimeoutMs;
    }

    /**
     * Opens the port and starts the PING timer. Must be called from the verticle:
     * the lines received are then handled on its event loop.
     */
    public void start() {
        this.context = this.vertx.getOrCreateContext();
        openChannel();
        this.timerId = this.vertx.setPeriodic(this.pingPeriodMs, id -> onTimer());
    }

    public void stop() {
        this.stopped = true;
        this.vertx.cancelTimer(this.timerId);
        this.channel.close();
    }

    public void sendFree(final int freeSpots) {
        sendIfConnected("FREE:" + freeSpots);
    }

    public void sendAlarm(final boolean on) {
        sendIfConnected(on ? "ALARM:ON" : "ALARM:OFF");
    }

    public void sendPark(final boolean closed) {
        sendIfConnected(closed ? "PARK:CLOSED" : "PARK:OPEN");
    }

    public void sendOpenCommand() {
        sendIfConnected("CMD:OPEN");
    }

    public LinkState getLinkState() {
        return this.state;
    }

    /* ---------- port ---------- */

    /** Opens the serial port; if it fails, tries again after RETRY_MS. */
    private void openChannel() {
        if (this.stopped) {
            return;
        }
        try {
            // JSSC calls the lambda on its own thread: the line is moved to the event loop
            this.channel.open(line -> this.context.runOnContext(v -> onLine(line)));
            this.channelOpen = true;
            this.state = LinkState.WAITING_HELLO;
            this.lastContact = System.currentTimeMillis();
            LOG.info("Serial port open: waiting for HELLO from the Gate");
        } catch (IOException e) {
            LOG.warn("{}. Trying again in {} s", e.getMessage(), RETRY_MS / 1000);
            this.vertx.setTimer(RETRY_MS, id -> openChannel());
        }
    }

    /** Closes the port after a problem and tries to open it again. */
    private void closeAndRetry() {
        this.channelOpen = false;
        this.channel.close();
        if (this.state != LinkState.WAITING_HELLO) {
            this.state = LinkState.WAITING_HELLO;
            this.listener.onLinkLost();
        }
        this.vertx.setTimer(RETRY_MS, id -> openChannel());
    }

    /* ---------- received lines ---------- */

    private void onLine(final String line) {
        this.lastContact = System.currentTimeMillis();
        if (line.startsWith("#")) {
            LOG.info("Gate: {}", line);
            return;
        }
        if (this.state == LinkState.SLEEPING && !line.equals("SLEEP")) {
            // the Gate sent SLEEP but then did not go to sleep (a car arrived): it is awake
            this.state = LinkState.CONNECTED;
        }
        final String[] parts = line.split(":");   // "HELLO:0:0" -> ["HELLO", "0", "0"]
        switch (parts[0]) {
            case "HELLO" -> onHello(parts);
            case "EV"    -> onEvent(parts);
            case "GATE"  -> onGate(parts);
            case "BTN"   -> this.listener.onButtonOpen();
            case "SLEEP" -> this.state = LinkState.SLEEPING;
            case "WAKE"  -> { this.state = LinkState.CONNECTED; this.listener.onWake(); }
            case "PONG"  -> { }                   // lastContact is already updated
            default      -> LOG.warn("Unknown message from the Gate: {}", line);
        }
    }

    private void onHello(final String[] parts) {
        if (parts.length != 3) {
            LOG.warn("Malformed HELLO");
            return;
        }
        try {
            final int entered = Integer.parseInt(parts[1]);
            final int exited = Integer.parseInt(parts[2]);
            this.state = LinkState.CONNECTED;     // first: the listener will send the full state
            this.listener.onHello(entered, exited);
        } catch (NumberFormatException e) {
            LOG.warn("Malformed HELLO: {}", String.join(":", parts));
        }
    }

    private void onEvent(final String[] parts) {
        if (parts.length != 2) {
            LOG.warn("Malformed EV");
            return;
        }
        switch (parts[1]) {
            case "ENTER" -> this.listener.onEnter();
            case "EXIT"  -> this.listener.onExit();
            case "ABORT" -> this.listener.onAbort();
            default      -> LOG.warn("Unknown event: {}", parts[1]);
        }
    }

    private void onGate(final String[] parts) {
        if (parts.length != 2) {
            LOG.warn("Malformed GATE");
            return;
        }
        switch (parts[1]) {
            case "OPEN"   -> this.listener.onGateOpen();
            case "CLOSED" -> this.listener.onGateClosed();
            default       -> LOG.warn("Unknown gate state: {}", parts[1]);
        }
    }

    /* ---------- timer ---------- */

    private void onTimer() {
        if (this.stopped || !this.channelOpen) {
            return;                               // the port is closed: openChannel() is retrying
        }
        if (!this.channel.isOpen()) {
            LOG.warn("The serial port is gone: is the cable unplugged?");
            closeAndRetry();
            return;
        }
        if (this.state != LinkState.CONNECTED) {
            return;                               // waiting for HELLO, or the Gate is asleep
        }
        if (System.currentTimeMillis() - this.lastContact > this.linkTimeoutMs) {
            this.state = LinkState.WAITING_HELLO;
            LOG.warn("The Gate is not responding");
            this.listener.onLinkLost();
        } else {
            send("PING");
        }
    }

    /* ---------- sending ---------- */

    private void sendIfConnected(final String message) {
        if (this.state == LinkState.CONNECTED) {
            send(message);
        }
    }

    private void send(final String message) {
        try {
            this.channel.sendLine(message);
        } catch (IOException e) {
            LOG.warn("Cannot send {} to the Gate: {}", message, e.getMessage());
            closeAndRetry();
        }
    }
}
