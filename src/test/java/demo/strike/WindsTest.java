package demo.strike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.SplittableRandom;

import org.junit.jupiter.api.Test;

/** Needs a GPU. */
class WindsTest {

    /** Round clouds everywhere, moved by whole squares. */
    private static byte[] clouds(int right, int down) {
        var heat = new byte[Winds.SIDE * Winds.SIDE];
        Arrays.fill(heat, (byte) 200);
        var random = new SplittableRandom(3);
        for (int cloud = 0; cloud < 6000; cloud++) {
            int x = random.nextInt(Winds.SIDE) + right;
            int y = random.nextInt(Winds.SIDE) + down;
            int size = random.nextInt(4, 14);
            for (int v = Math.max(0, y - size); v < Math.min(Winds.SIDE, y + size); v++) {
                for (int u = Math.max(0, x - size); u < Math.min(Winds.SIDE, x + size); u++) {
                    int warm = (int) (30 + 170 * Math.hypot(u - x, v - y) / size);
                    int i = v * Winds.SIDE + u;
                    heat[i] = (byte) Math.min(heat[i] & 255, warm);
                }
            }
        }
        return heat;
    }

    @Test
    void theKernelSeesWhereTheCloudsGo() throws Exception {
        try (var winds = new Winds()) {
            float[] ways = winds.find(clouds(0, 0), clouds(7, -4));
            for (int y = 8; y < Winds.ACROSS - 8; y++) { // at the edge nobody knows what comes in
                for (int x = 8; x < Winds.ACROSS - 8; x++) {
                    assertEquals(7, ways[2 * (y * Winds.ACROSS + x)], 0.2f);
                    assertEquals(-4, ways[2 * (y * Winds.ACROSS + x) + 1], 0.2f);
                }
            }
        }
    }

    @Test
    void aClearSkyStandsStill() throws Exception {
        var clear = new byte[Winds.SIDE * Winds.SIDE];
        Arrays.fill(clear, (byte) 200);
        try (var winds = new Winds()) {
            for (float way : winds.find(clear, clear)) {
                assertTrue(Math.abs(way) < 1e-3f);
            }
        }
    }
}
