package demo.strike;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

@Path("/api")
public class GlobeApi {

    public record Server(String version, int java, long startMillis, boolean aotCache) {
    }

    private static volatile long startMillis;

    @Inject
    Globe globe;

    @ConfigProperty(name = "quarkus.http.port")
    int port;

    void started(@Observes StartupEvent event) {
        startMillis = Start.millis();
        var log = Logger.getLogger("Quarkus");
        log.infof("Quarkus %s is running on Java %d, started in %d ms", server().version(), server().java(), startMillis);
        log.infof("open http://localhost:%d", port);
    }

    @GET
    @Path("/server")
    public Server server() {
        return new Server(Quarkus.class.getPackage().getImplementationVersion(), Runtime.version().feature(), startMillis, Start.AOT_CACHE);
    }

    @GET
    @Path("/status")
    public Globe.Status status() {
        return globe.status();
    }

    @GET
    @Path("/winds")
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    public Response winds() {
        return globe.ways() == null ? Response.status(503).build() : Response.ok(globe.ways()).build();
    }

    @GET
    @Path("/forecasts")
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    public Response forecasts() {
        return globe.forecasts() == null ? Response.status(503).build() : Response.ok(globe.forecasts()).build();
    }

    /** A picture of the clouds, or the sparks: three numbers of 16 bits each, which are the second, and 400 times the degrees north and east. */
    @GET
    @Path("/replay/{name}")
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    public byte[] replay(@PathParam("name") String name) throws IOException {
        if (!name.matches("(whole|greece)-\\d\\d\\.jpg|sparks\\.bin|about\\.json")) {
            throw new NotFoundException();
        }
        return Replay.resource(name);
    }

    /** The code that the page shows. */
    @GET
    @Path("/code")
    public Map<String, String> code() throws IOException {
        return Map.of("winds", source("Winds", "winds"), "network", source("Network", "network"), "forecast", source("Forecast", "forecast"));
    }

    /** The part of a source file between two marks. */
    private static String source(String file, String part) throws IOException {
        try (var in = GlobeApi.class.getResourceAsStream("/code/" + file + ".java")) {
            String source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            source = source.substring(source.indexOf('\n', source.indexOf("// tag::" + part)) + 1, source.indexOf("// end::" + part));
            return source.stripTrailing().stripIndent();
        }
    }
}
