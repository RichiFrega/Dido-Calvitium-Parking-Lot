package it.unibo.esiot.parking.air;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.netty.handler.codec.mqtt.MqttQoS;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.json.DecodeException;
import io.vertx.core.json.JsonObject;
import io.vertx.mqtt.MqttClient;
import io.vertx.mqtt.MqttClientOptions;
import io.vertx.mqtt.messages.MqttPublishMessage;

/**
 * MQTT client towards the ESP32 (doc/interfacce.md, §4), built on the Vert.x MQTT client.
 *
 * Topics, all under topicRoot (for example "parking"):
 * - topicRoot/air/data: samples from the ESP32, QoS 0;
 * - topicRoot/air/status: "online" or "offline" (Last Will of the ESP32), QoS 1;
 * - topicRoot/air/config: sampling period for the ESP32, retained, QoS 1;
 * - topicRoot/air/ventilation: ventilation level for the ESP32, retained, QoS 1.
 *
 * Like GateLink it takes no decision: what arrives goes to the AirListener, and
 * the publish methods are called by the verticle. If the broker cannot be
 * reached, or the connection drops, it tries again every RETRY_MS.
 */
public class AirLink {

    private static final Logger LOG = LoggerFactory.getLogger(AirLink.class);

    /** Time between two attempts to connect to the broker, in milliseconds. */
    private static final long RETRY_MS = 5000;

    /** Keep alive of the MQTT connection, in seconds (§4.1). */
    private static final int KEEP_ALIVE_S = 15;

    private final Vertx vertx;
    private final AirListener listener;
    private final String host;
    private final int port;
    private final String clientId;

    private final String dataTopic;
    private final String statusTopic;
    private final String configTopic;
    private final String ventilationTopic;

    private MqttClient client;     // the connected client, or null
    private boolean stopped;

    public AirLink(final Vertx vertx, final AirListener listener, final String host, final int port,
            final String clientId, final String topicRoot) {
        this.vertx = vertx;
        this.listener = listener;
        this.host = host;
        this.port = port;
        this.clientId = clientId;
        this.dataTopic = topicRoot + "/air/data";
        this.statusTopic = topicRoot + "/air/status";
        this.configTopic = topicRoot + "/air/config";
        this.ventilationTopic = topicRoot + "/air/ventilation";
    }

    /** Connects to the broker. Must be called from the verticle, like GateLink.start(). */
    public void start() {
        connect();
    }

    public void stop() {
        this.stopped = true;
        if (isConnected()) {
            this.client.disconnect();
        }
    }

    public boolean isConnected() {
        return this.client != null && this.client.isConnected();
    }

    /** Publishes the sampling period for the ESP32: {"period_ms": 5000}. */
    public void publishSamplingPeriod(final long periodMs) {
        publishCommand(this.configTopic, new JsonObject().put("period_ms", periodMs));
    }

    /** Publishes the ventilation level for the ESP32: {"level": 60}. */
    public void publishVentilation(final int level) {
        publishCommand(this.ventilationTopic, new JsonObject().put("level", level));
    }

    /* ---------- connection ---------- */

    /**
     * Creates a new client and connects it; once connected, subscribes to data
     * and status. Any failure schedules a new attempt.
     */
    private void connect() {
        if (this.stopped) {
            return;
        }
        final MqttClientOptions options = new MqttClientOptions()
                .setClientId(this.clientId)
                .setKeepAliveInterval(KEEP_ALIVE_S);
        final MqttClient attempt = MqttClient.create(this.vertx, options);
        attempt.publishHandler(this::onMessage);
        attempt.closeHandler(v -> onConnectionClosed(attempt));

        attempt.connect(this.port, this.host)
                .compose(ack -> attempt.subscribe(Map.of(this.dataTopic, 0, this.statusTopic, 1)))
                .onSuccess(granted -> {
                    this.client = attempt;
                    LOG.info("Connected to the MQTT broker {}:{}", this.host, this.port);
                    this.listener.onBrokerConnected();
                })
                .onFailure(err -> {
                    LOG.warn("Cannot connect to the MQTT broker {}:{} ({}). Trying again in {} s",
                            this.host, this.port, err.getMessage(), RETRY_MS / 1000);
                    if (attempt.isConnected()) {
                        attempt.disconnect();
                    }
                    retryLater();
                });
    }

    /** Called when a connection closes, whether it was ever ready or not. */
    private void onConnectionClosed(final MqttClient closed) {
        if (closed != this.client) {
            return;                               // a failed attempt: onFailure is already retrying
        }
        this.client = null;
        if (!this.stopped) {
            LOG.warn("Connection to the MQTT broker lost. Trying again in {} s", RETRY_MS / 1000);
            retryLater();
        }
    }

    private void retryLater() {
        if (!this.stopped) {
            this.vertx.setTimer(RETRY_MS, id -> connect());
        }
    }

    /* ---------- received messages ---------- */

    private void onMessage(final MqttPublishMessage message) {
        final String topic = message.topicName();
        final String text = message.payload().toString();
        if (topic.equals(this.dataTopic)) {
            onData(text);
        } else if (topic.equals(this.statusTopic)) {
            onStatus(text.trim());
        }
    }

    /** {"temp": 23.4, "co": 12.0, "seq": 812}: temp and co are required, seq is optional. */
    private void onData(final String text) {
        try {
            final JsonObject json = new JsonObject(text);
            final Double temperature = json.getDouble("temp");
            final Double co = json.getDouble("co");
            if (temperature == null || co == null) {
                LOG.warn("Sample without temp or co: {}", text);
                return;
            }
            this.listener.onSample(temperature, co, json.getLong("seq", -1L));
        } catch (DecodeException | ClassCastException e) {
            LOG.warn("Malformed sample: {}", text);
        }
    }

    private void onStatus(final String text) {
        switch (text) {
            case "online"  -> this.listener.onEspStatus(true);
            case "offline" -> this.listener.onEspStatus(false);
            default        -> LOG.warn("Unknown ESP32 status: {}", text);
        }
    }

    /* ---------- sending ---------- */

    /**
     * Commands are retained with QoS 1 (§4.2): an ESP32 that reconnects gets the
     * last value at once. If the broker is not connected, nothing is sent: the
     * verticle publishes everything again in onBrokerConnected().
     */
    private void publishCommand(final String topic, final JsonObject payload) {
        if (!isConnected()) {
            return;
        }
        this.client.publish(topic, Buffer.buffer(payload.encode()), MqttQoS.AT_LEAST_ONCE, false, true)
                .onFailure(err -> LOG.warn("Cannot publish on {}: {}", topic, err.getMessage()));
    }
}
