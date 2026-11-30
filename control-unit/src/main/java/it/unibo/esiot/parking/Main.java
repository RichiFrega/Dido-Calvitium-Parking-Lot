package it.unibo.esiot.parking;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.vertx.core.DeploymentOptions;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;

/**
 * Entry point of the Control Unit.
 *
 * It reads the configuration from config.json (or, if missing, from
 * config.example.json), creates Vert.x and deploys ControlUnitVerticle,
 * passing it the configuration. The files are looked for in the folder the
 * program is started from: run it from the control-unit folder.
 *
 * The pom.xml uses it as the main class for "mvn exec:java" and for the jar.
 */
public final class Main {

    private static final Logger LOG = LoggerFactory.getLogger(Main.class);

    private Main() {
    }

    public static void main(final String[] args) throws IOException {
        final Path file = Files.exists(Path.of("config.json")) ? Path.of("config.json") : Path.of("config.example.json");
        LOG.info("Configuration from {}", file.toAbsolutePath());
        final JsonObject config = new JsonObject(Files.readString(file));

        final Vertx vertx = Vertx.vertx();
        vertx.deployVerticle(new ControlUnitVerticle(), new DeploymentOptions().setConfig(config))
                .onSuccess(id -> LOG.info("Control Unit started"))
                .onFailure(err -> {
                    LOG.error("Cannot start the Control Unit", err);
                    vertx.close();
                });
    }
}
