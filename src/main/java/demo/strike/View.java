package demo.strike;

import java.time.LocalDateTime;

/** A scene as the network sees it: 17 maps, and what came. Kept in bytes, because hundreds of them have to fit in memory. */
final class View {

    private static final int SIDE = Sky.SIDE;
    private static final int DOTS = Sky.DOTS;
    /** Squares; nobody knows exactly where. */
    static final float REACH = 2.5f;

    final LocalDateTime now;
    private final byte[][] pictures;
    private final byte[][] flashes; // in the last hour, ten minutes each
    private final byte[] there; // all of them, the fresh ones count more
    private final byte[] moved; // carried on with the clouds
    /** Bit by bit: did lightning strike within 12 km in the first ten minutes of the next hour, in the second, and so on? */
    final byte[] came;
    private final float hour;

    private static final float[] EAST = new float[DOTS];
    private static final float[] NORTH = new float[DOTS];
    private static final float[] STEEP = new float[DOTS];

    static {
        for (int i = 0; i < DOTS; i++) {
            double[] place = Satellite.place(i);
            if (place != null) {
                NORTH[i] = (float) place[0];
                EAST[i] = (float) place[1];
                STEEP[i] = (float) (Math.cos(Math.toRadians(place[0])) * Math.cos(Math.toRadians(place[1]) - Satellite.HOME));
            }
        }
    }

    View(Archive.Scene scene, float[] ways) {
        now = scene.now();
        pictures = new byte[][] {scene.heat(), scene.coldest(), scene.before(), scene.coldestBefore(), scene.damp()};
        flashes = new byte[Sky.SLOTS][];
        float[][] counts = Sky.flashes(scene, -3600);
        for (int slot = 0; slot < Sky.SLOTS; slot++) {
            flashes[slot] = packed(counts[slot], 1);
        }
        float[][] near = lightning(scene, ways, REACH);
        there = packed(near[0], 100);
        moved = packed(near[1], 100);
        came = new byte[DOTS];
        float[][] next = Sky.flashes(scene, 0);
        for (int slot = 0; slot < Sky.SLOTS; slot++) {
            for (int i = 0; i < DOTS; i++) {
                if (next[slot][i] > 0) {
                    for (int y = Math.max(0, i / SIDE - 1); y <= Math.min(SIDE - 1, i / SIDE + 1); y++) {
                        for (int x = Math.max(0, i % SIDE - 1); x <= Math.min(SIDE - 1, i % SIDE + 1); x++) {
                            came[y * SIDE + x] |= (byte) (1 << slot);
                        }
                    }
                }
            }
        }
        hour = now.getHour() + now.getMinute() / 60f;
    }

    /** The lightning of the last hour, blurred: where it was, and where the clouds have carried it by the middle of the next hour. */
    static float[][] lightning(Archive.Scene scene, float[] ways, float reach) {
        var there = new float[DOTS];
        var moved = new float[DOTS];
        for (int i = 0; i < scene.seconds().length; i++) {
            int second = scene.seconds()[i];
            int square = second >= 0 ? -1 : Satellite.square(scene.latitudes()[i], scene.longitudes()[i]);
            if (square < 0) {
                continue;
            }
            float fresh = (float) Math.exp(second / 1500.0); // a flash of a minute ago says more than one of an hour ago
            there[square] += fresh;
            float x = square % SIDE;
            float y = square / SIDE;
            float halves = (1800 - second) / 1800f; // to the middle of the next hour
            int u = Math.round(x + halves * Winds.at(ways, 0, x, y));
            int v = Math.round(y + halves * Winds.at(ways, 1, x, y));
            if (u >= 0 && v >= 0 && u < SIDE && v < SIDE) {
                moved[v * SIDE + u] += fresh;
            }
        }
        return new float[][] {Sky.blur(there, reach), Sky.blur(moved, reach)};
    }

    private static byte[] packed(float[] counts, float times) {
        var bytes = new byte[DOTS];
        for (int i = 0; i < DOTS; i++) {
            bytes[i] = (byte) Math.min(255, Math.round(32 * Math.log1p(times * counts[i])));
        }
        return bytes;
    }

    /** Writes the 17 maps of a piece of the Earth, one behind the other. @param turn mirrors it: 1 left and right, 2 top and bottom */
    void see(int left, int top, int side, int turn, float[] to, int at) {
        int dots = side * side;
        double noon = Math.PI / 12;
        for (int k = 0; k < dots; k++) {
            int x = left + ((turn & 1) == 0 ? k % side : side - 1 - k % side);
            int y = top + ((turn & 2) == 0 ? k / side : side - 1 - k / side);
            if (x < 0 || y < 0 || x >= SIDE || y >= SIDE) {
                continue;
            }
            int i = y * SIDE + x;
            if (pictures[0][i] == 0) {
                continue;
            }
            int o = at + k;
            int heat = pictures[0][i] & 255;
            int coldest = pictures[1][i] & 255;
            to[o] = (heat - 150) / 40f;
            to[o + dots] = (coldest - 150) / 40f;
            to[o + 2 * dots] = pictures[2][i] == 0 ? 0 : (heat - (pictures[2][i] & 255)) / 15f;
            to[o + 3 * dots] = pictures[3][i] == 0 ? 0 : (coldest - (pictures[3][i] & 255)) / 15f;
            to[o + 4 * dots] = ((pictures[4][i] & 255) - 90) / 20f;
            for (int slot = 0; slot < Sky.SLOTS; slot++) {
                to[o + (5 + slot) * dots] = (flashes[slot][i] & 255) / 32f;
            }
            to[o + 11 * dots] = (there[i] & 255) / 64f;
            to[o + 12 * dots] = (moved[i] & 255) / 64f;
            double sun = noon * (hour + EAST[i] / 15);
            to[o + 13 * dots] = (float) Math.sin(sun);
            to[o + 14 * dots] = (float) Math.cos(sun);
            to[o + 15 * dots] = NORTH[i] / 40;
            to[o + 16 * dots] = 2 * STEEP[i] - 1.4f;
        }
    }

    /** What came, for a piece of the Earth: seven maps of 0 and 1, and seven that say where the lightning mapper looks. */
    void came(int left, int top, int side, int turn, float[] truth, float[] counts, int at) {
        int dots = side * side;
        for (int k = 0; k < dots; k++) {
            int x = left + ((turn & 1) == 0 ? k % side : side - 1 - k % side);
            int y = top + ((turn & 2) == 0 ? k / side : side - 1 - k / side);
            boolean inside = x >= 0 && y >= 0 && x < SIDE && y < SIDE && Sky.SEEN[y * SIDE + x];
            int what = inside ? came[y * SIDE + x] : 0;
            for (int slot = 0; slot < Sky.SLOTS; slot++) {
                truth[at + slot * dots + k] = what >> slot & 1;
                counts[at + slot * dots + k] = inside ? 1 : 0;
            }
            truth[at + Sky.SLOTS * dots + k] = what != 0 ? 1 : 0;
            counts[at + Sky.SLOTS * dots + k] = inside ? 1 : 0;
        }
    }

    boolean[] struck() {
        var struck = new boolean[DOTS];
        for (int i = 0; i < DOTS; i++) {
            struck[i] = came[i] != 0;
        }
        return struck;
    }
}
