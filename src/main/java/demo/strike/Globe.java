package demo.strike;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.stream.IntStream;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.jboss.logging.Logger;

/** Follows the clouds of the recording, so that the page can move them between two pictures. */
@ApplicationScoped
public class Globe {

    public record Status(boolean ready, String problem, double gpuMillis) {
    }

    private static final Logger LOG = Logger.getLogger("Strike");

    private volatile Status status = new Status(false, "", 0);
    private volatile byte[] ways;

    void start(@Observes StartupEvent event) {
        Thread.ofPlatform().name("globe").daemon().start(() -> {
            try {
                follow();
            } catch (Throwable e) {
                LOG.error("The clouds cannot be followed", e);
                status = new Status(false, String.valueOf(e), 0);
            }
        });
    }

    private void follow() throws Exception {
        int pictures = new tools.jackson.databind.ObjectMapper().readTree(Replay.resource("about.json")).get("pictures").asInt();
        var all = ByteBuffer.allocate(2 * (pictures - 1) * Winds.ACROSS * Winds.ACROSS * 8).order(ByteOrder.LITTLE_ENDIAN);
        try (var winds = new Winds()) {
            for (var place : new Place[] {new Place("whole", 3), new Place("greece", 1)}) {
                var heat = IntStream.range(0, pictures).parallel().mapToObj(i -> {
                    try {
                        return Replay.heat("%s-%02d.jpg".formatted(place.name, i));
                    } catch (java.io.IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                }).toList();
                var pairs = new float[pictures - place.apart][];
                for (int i = 0; i < pairs.length; i++) {
                    pairs[i] = winds.find(heat.get(i), heat.get(i + place.apart));
                }
                for (int i = 0; i < pictures - 1; i++) {
                    for (float way : pairs[Math.clamp(i - place.apart / 2, 0, pairs.length - 1)]) {
                        all.putFloat(way / place.apart);
                    }
                }
            }
            ways = all.array();
            status = new Status(true, "", winds.gpuMillis());
            LOG.infof("the clouds are followed, %.1f ms on the GPU for two pictures", winds.gpuMillis());
        }
    }

    /** @param apart pictures between the two that are compared: where the squares are large, clouds need longer to cross one */
    private record Place(String name, int apart) {
    }

    Status status() {
        return status;
    }

    /** The whole disk, then Greece. For each ten minutes, for each block: squares to the right and down. */
    byte[] ways() {
        return ways;
    }
}
