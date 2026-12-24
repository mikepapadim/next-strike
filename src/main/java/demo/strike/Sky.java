package demo.strike;

import java.util.stream.IntStream;

/** A scene as maps with a square for every 8 km: the lightning that was, and the lightning that came. */
final class Sky {

    static final int SIDE = Satellite.SIDE;
    static final int DOTS = Satellite.DOTS;
    static final int SLOTS = 6; // of ten minutes in an hour

    /** Where the lightning mapper looks. Nobody can say what happened elsewhere. */
    static final boolean[] SEEN = new boolean[DOTS];

    static {
        for (int i = 0; i < DOTS; i++) { // in parallel, this would wait for itself: other threads may not enter before it is done
            double[] place = Satellite.place(i);
            if (place != null && Math.abs(place[0]) < 52) {
                double up = Math.toRadians(place[0]);
                double around = Math.toRadians(place[1]) - Satellite.HOME;
                SEEN[i] = Math.cos(up) * Math.cos(around) > 0.42; // at most 65 degrees around the globe
            }
        }
    }

    private Sky() {
    }

    /** @return six maps of the flashes in ten minutes each, the oldest first, starting at this second */
    static float[][] flashes(Archive.Scene scene, int from) {
        var maps = new float[SLOTS][DOTS];
        for (int i = 0; i < scene.seconds().length; i++) {
            int slot = Math.floorDiv(scene.seconds()[i] - from, 600);
            int square = slot < 0 || slot >= SLOTS ? -1 : Satellite.square(scene.latitudes()[i], scene.longitudes()[i]);
            if (square >= 0) {
                maps[slot][square]++;
            }
        }
        return maps;
    }

    /** @return true where lightning struck in the hour after now, in the square or in one that touches it: within about 12 km */
    static boolean[] struck(Archive.Scene scene) {
        return near(scene, 0, 1);
    }

    /** @return true where lightning struck in the hour that starts at this second, at most so many squares away */
    static boolean[] near(Archive.Scene scene, int from, int reach) {
        var struck = new boolean[DOTS];
        for (int i = 0; i < scene.seconds().length; i++) {
            int second = scene.seconds()[i];
            int square = second < from || second >= from + 3600 ? -1 : Satellite.square(scene.latitudes()[i], scene.longitudes()[i]);
            if (square >= 0) {
                for (int y = Math.max(0, square / SIDE - reach); y <= Math.min(SIDE - 1, square / SIDE + reach); y++) {
                    for (int x = Math.max(0, square % SIDE - reach); x <= Math.min(SIDE - 1, square % SIDE + reach); x++) {
                        struck[y * SIDE + x] = true;
                    }
                }
            }
        }
        return struck;
    }

    static float[] blur(float[] map, float reach) {
        int far = (int) Math.ceil(3 * reach);
        var weights = new float[2 * far + 1];
        float all = 0;
        for (int k = -far; k <= far; k++) {
            weights[k + far] = (float) Math.exp(-0.5 * k * k / (reach * reach));
            all += weights[k + far];
        }
        float sum = all;
        var along = new float[DOTS];
        var result = new float[DOTS];
        IntStream.range(0, SIDE).parallel().forEach(y -> {
            for (int x = 0; x < SIDE; x++) {
                float value = 0;
                for (int k = Math.max(-far, -x); k <= Math.min(far, SIDE - 1 - x); k++) {
                    value += weights[k + far] * map[y * SIDE + x + k];
                }
                along[y * SIDE + x] = value / sum;
            }
        });
        IntStream.range(0, SIDE).parallel().forEach(y -> {
            for (int k = Math.max(-far, -y); k <= Math.min(far, SIDE - 1 - y); k++) {
                for (int x = 0; x < SIDE; x++) {
                    result[y * SIDE + x] += weights[k + far] / sum * along[(y + k) * SIDE + x];
                }
            }
        });
        return result;
    }
}
