package demo.strike;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.stream.IntStream;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.jboss.logging.Logger;

/** Follows the clouds of the recording, so that the page can move them between two pictures, and says every 15 minutes where lightning will strike. */
@ApplicationScoped
public class Globe {

    /** @param athens the chance of lightning in Athens within an hour, for each forecast */
    public record Status(boolean ready, String problem, double gpuMillis, double networkMillis, float[] athens) {
    }

    private static final Logger LOG = Logger.getLogger("Strike");

    private volatile Status status = new Status(false, "", 0, 0, null);
    private static final int SIDE = 340; // dots in a row of a forecast on the page

    private volatile byte[] ways;
    private volatile byte[] forecasts;

    void start(@Observes StartupEvent event) {
        Thread.ofPlatform().name("globe").daemon().start(() -> {
            try {
                follow();
            } catch (Throwable e) {
                LOG.error("The clouds cannot be followed", e);
                status = new Status(false, String.valueOf(e), 0, 0, null);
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
            LOG.infof("the clouds are followed, %.1f ms on the GPU for two pictures", winds.gpuMillis());
            forecast(winds, 10 * (pictures - 1) / Replay.BETWEEN + 1);
        }
    }

    private void forecast(Winds winds, int count) throws Exception {
        var maps = new byte[count * SIDE * SIDE];
        var athens = new float[count];
        var millis = new double[count];
        double clouds = winds.gpuMillis();
        try (var network = Forecast.trained()) {
            for (int i = 0; i < count; i++) {
                var scene = Archive.read(new ByteArrayInputStream(Replay.resource("scene-%02d".formatted(i))));
                var view = new View(scene, winds.find(scene.before(), scene.heat()));
                long start = System.nanoTime();
                float[] said = network.look(view, Abroad.LEFT, Abroad.TOP, Abroad.PIECE);
                millis[i] = (System.nanoTime() - start) / 1e6;
                var box = Meteosat.GREECE;
                int from = i * SIDE * SIDE;
                IntStream.range(0, SIDE * SIDE).parallel().forEach(k -> maps[from + k] = (byte) Math.round(255
                        * chance(said, box.south() + box.degrees() * (1 - (k / SIDE + 0.5) / SIDE), box.west() + box.degrees() * (k % SIDE + 0.5) / SIDE)));
                athens[i] = chance(said, Replay.ATHENS_NORTH, Replay.ATHENS_EAST);
            }
        }
        java.util.Arrays.sort(millis);
        forecasts = maps;
        status = new Status(true, "", clouds, millis[count / 2], athens);
        LOG.infof("the network has made %d forecasts, %.0f ms each", count, millis[count / 2]);
    }

    /** The chance of lightning in the next hour at a place, between the four squares around it. */
    private static float chance(float[] said, double latitude, double longitude) {
        double[] spot = Satellite.spot(latitude, longitude - Abroad.TURN);
        double x = spot[0] - 0.5 - Abroad.LEFT;
        double y = spot[1] - 0.5 - Abroad.TOP;
        int left = (int) x;
        int top = (int) y;
        double chance = 0;
        for (int k = 0; k < 4; k++) {
            double share = (k % 2 == 0 ? 1 - x + left : x - left) * (k / 2 == 0 ? 1 - y + top : y - top);
            chance += share * Abroad.chance(said[(Sky.SLOTS * Abroad.PIECE + top + k / 2) * Abroad.PIECE + left + k % 2]);
        }
        return (float) chance;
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

    /** Greece, every 15 minutes: the chance of lightning in the next hour, 255 is certain. */
    byte[] forecasts() {
        return forecasts;
    }
}
