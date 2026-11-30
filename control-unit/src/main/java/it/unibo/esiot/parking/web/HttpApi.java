package it.unibo.esiot.parking.web;

import java.nio.file.Path;
import java.util.List;
import java.util.OptionalDouble;
import java.util.OptionalLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.vertx.core.Vertx;
import io.vertx.core.http.HttpServer;
import io.vertx.core.json.DecodeException;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;
import io.vertx.ext.web.handler.BodyHandler;
import io.vertx.ext.web.handler.FileSystemAccess;
import io.vertx.ext.web.handler.StaticHandler;
import it.unibo.esiot.parking.model.api.AirMonitor;
import it.unibo.esiot.parking.model.api.History;
import it.unibo.esiot.parking.model.api.ParkingState;

/**
 * REST API and pages of the dashboard (doc/interfacce.md, §5), built on Vert.x Web.
 *
 * Every endpoint is a method that reads the request, calls the
 * ControlUnitService and answers with JSON. The pages are files of the
 * dashboard folder, served as they are: "/" is index.html (operator view),
 * "/public" is public.html (public view).
 */
public class HttpApi {

    private static final Logger LOG = LoggerFactory.getLogger(HttpApi.class);

    private static final int DEFAULT_HISTORY = 100;
    private static final int MAX_HISTORY = 1000;

    private final Vertx vertx;
    private final ControlUnitService service;
    private final int port;
    private final String dashboardDir;

    private HttpServer server;

    public HttpApi(final Vertx vertx, final ControlUnitService service, final int port, final String dashboardDir) {
        this.vertx = vertx;
        this.service = service;
        this.port = port;
        this.dashboardDir = dashboardDir;
    }

    /** Builds the routes and starts the HTTP server. Must be called from the verticle. */
    public void start() {
        final Router router = Router.router(this.vertx);

        // reads the body of POST and PUT requests (false: no file uploads)
        router.route("/api/*").handler(BodyHandler.create(false));

        router.get("/api/status").handler(this::getStatus);
        router.get("/api/history").handler(this::getHistory);
        router.get("/api/public").handler(this::getPublic);
        router.post("/api/alarm/reset").handler(this::resetAlarm);
        router.post("/api/parking/close").handler(this::closeParking);
        router.post("/api/parking/open").handler(this::openParking);
        router.post("/api/gate/open").handler(this::openGate);
        router.post("/api/ventilation").handler(this::setVentilation);
        router.put("/api/config/capacity").handler(this::setCapacity);

        // pages: "/public" shows public.html, everything else is a file of the dashboard folder
        router.get("/public").handler(ctx -> ctx.reroute("/public.html"));
        final String root = Path.of(this.dashboardDir).toAbsolutePath().normalize().toString();
        router.route("/*").handler(StaticHandler.create(FileSystemAccess.ROOT, root).setCachingEnabled(false));

        this.vertx.createHttpServer()
                .requestHandler(router)
                .listen(this.port)
                .onSuccess(s -> {
                    this.server = s;
                    LOG.info("Dashboard on http://localhost:{}/ (pages from {})", this.port, root);
                })
                .onFailure(err -> LOG.error("Cannot start the HTTP server on port {}: {}", this.port, err.getMessage()));
    }

    public void stop() {
        if (this.server != null) {
            this.server.close();
        }
    }

    /* ---------- GET ---------- */

    private void getStatus(final RoutingContext ctx) {
        final ParkingState parking = this.service.parking();
        final AirMonitor air = this.service.air();
        final JsonObject airJson = new JsonObject()
                .put("level", air.getLevel().name())
                .put("temp", valueOrNull(air.getLastTemperature()))
                .put("co", valueOrNull(air.getLastCO()))
                .put("updated", valueOrNull(air.getLastSampleTime()))
                .put("period_ms", air.getSamplingPeriodMs());
        ctx.json(new JsonObject()
                .put("capacity", parking.getSpots())
                .put("occupied", parking.getTakenSpots())
                .put("free", parking.getFreeSpots())
                .put("parking", parking.getStatus().name())
                .put("air", airJson)
                .put("ventilation", ventilationJson())
                .put("gate", new JsonObject()
                        .put("link", this.service.gateLinkState())
                        .put("barrier", this.service.barrierState()))
                .put("esp", new JsonObject()
                        .put("link", this.service.isEspOnline() ? "ONLINE" : "OFFLINE")));
    }

    private void getHistory(final RoutingContext ctx) {
        final List<String> param = ctx.queryParam("n");
        int n = DEFAULT_HISTORY;
        if (!param.isEmpty()) {
            try {
                n = Integer.parseInt(param.get(0));
            } catch (NumberFormatException e) {
                error(ctx, 400, "n must be a number");
                return;
            }
        }
        if (n < 1 || n > MAX_HISTORY) {
            error(ctx, 400, "n must be between 1 and " + MAX_HISTORY);
            return;
        }

        final History history = this.service.history();
        final JsonArray air = new JsonArray();
        for (final History.Sample s : history.lastSamples(n)) {
            air.add(new JsonObject()
                    .put("ts", s.timestamp())
                    .put("temp", s.temperature())
                    .put("co", s.co()));
        }
        final JsonArray events = new JsonArray();
        for (final History.Event e : history.lastEvents(n)) {
            events.add(new JsonObject()
                    .put("ts", e.timestamp())
                    .put("type", e.type().name()));
        }
        final JsonObject stats = new JsonObject()
                .put("since", history.statsSince())
                .put("temp", statsJson(history.temperatureStats()))
                .put("co", statsJson(history.coStats()));
        ctx.json(new JsonObject().put("air", air).put("events", events).put("stats", stats));
    }

    /** The public view: no data reserved to the operators (§5.3). */
    private void getPublic(final RoutingContext ctx) {
        final ParkingState parking = this.service.parking();
        ctx.json(new JsonObject()
                .put("free", parking.getFreeSpots())
                .put("capacity", parking.getSpots())
                .put("parking", parking.getStatus().name())
                .put("alarm", this.service.air().getLevel() == AirMonitor.Level.ALARM));
    }

    /* ---------- POST and PUT ---------- */

    private void resetAlarm(final RoutingContext ctx) {
        if (this.service.resetAlarm()) {
            ctx.json(new JsonObject().put("level", this.service.air().getLevel().name()));
        } else {
            error(ctx, 409, "The air level is not ALARM");
        }
    }

    private void closeParking(final RoutingContext ctx) {
        this.service.closeParking();
        ctx.json(new JsonObject().put("parking", this.service.parking().getStatus().name()));
    }

    private void openParking(final RoutingContext ctx) {
        this.service.openParking();
        ctx.json(new JsonObject().put("parking", this.service.parking().getStatus().name()));
    }

    private void openGate(final RoutingContext ctx) {
        if (this.service.openGate()) {
            ctx.json(new JsonObject().put("sent", true));
        } else {
            error(ctx, 503, "The Gate is not connected");
        }
    }

    /** Body {"mode": "MANUAL", "level": 70} or {"mode": "AUTO"}. */
    private void setVentilation(final RoutingContext ctx) {
        try {
            final JsonObject body = ctx.body().asJsonObject();
            final String mode = body == null ? null : body.getString("mode");
            if ("AUTO".equals(mode)) {
                this.service.setAutoVentilation();
            } else if ("MANUAL".equals(mode)) {
                final Integer level = body.getInteger("level");
                if (level == null || level < 0 || level > 100) {
                    error(ctx, 400, "level must be between 0 and 100");
                    return;
                }
                this.service.setManualVentilation(level);
            } else {
                error(ctx, 400, "mode must be AUTO or MANUAL");
                return;
            }
            ctx.json(ventilationJson());
        } catch (DecodeException | ClassCastException e) {
            error(ctx, 400, "The body must be a JSON object like {\"mode\": \"MANUAL\", \"level\": 70}");
        }
    }

    /** Body {"capacity": 6}. */
    private void setCapacity(final RoutingContext ctx) {
        try {
            final JsonObject body = ctx.body().asJsonObject();
            final Integer capacity = body == null ? null : body.getInteger("capacity");
            if (capacity == null) {
                error(ctx, 400, "capacity is missing");
                return;
            }
            this.service.changeCapacity(capacity);
            final ParkingState parking = this.service.parking();
            ctx.json(new JsonObject().put("capacity", parking.getSpots()).put("free", parking.getFreeSpots()));
        } catch (DecodeException | ClassCastException e) {
            error(ctx, 400, "The body must be a JSON object like {\"capacity\": 6}");
        } catch (IllegalArgumentException e) {
            error(ctx, 400, e.getMessage());
        }
    }

    /* ---------- helpers ---------- */

    private JsonObject ventilationJson() {
        final AirMonitor air = this.service.air();
        return new JsonObject()
                .put("mode", air.isManualVentilation() ? "MANUAL" : "AUTO")
                .put("level", air.getVentilationLevel());
    }

    /** {"min": …, "max": …, "avg": …}, with null values if there are no samples yet. */
    private static JsonObject statsJson(final History.Stats stats) {
        if (stats.count() == 0) {
            return new JsonObject().putNull("min").putNull("max").putNull("avg");
        }
        return new JsonObject()
                .put("min", round1(stats.min()))
                .put("max", round1(stats.max()))
                .put("avg", round1(stats.avg()));
    }

    /** Answers with an error status and {"error": message} (§5.1). */
    private static void error(final RoutingContext ctx, final int status, final String message) {
        ctx.response()
                .setStatusCode(status)
                .putHeader("Content-Type", "application/json")
                .end(new JsonObject().put("error", message).encode());
    }

    private static Double valueOrNull(final OptionalDouble value) {
        return value.isPresent() ? value.getAsDouble() : null;
    }

    private static Long valueOrNull(final OptionalLong value) {
        return value.isPresent() ? value.getAsLong() : null;
    }

    /** Rounds to one decimal digit: 22.04 becomes 22.0. */
    private static double round1(final double value) {
        return Math.round(value * 10) / 10.0;
    }
}
