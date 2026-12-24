package demo.strike;

import java.util.List;

/**
 * Simple forecasts that the network has to beat. Each looks at one or two numbers for a square, and says how often lightning followed when
 * these numbers were the same in the scenes that it learned from. So they are as good as such a simple rule can be.
 */
final class Rivals {

    static final List<String> NAMES = List.of("strikes again there", "moves with the clouds", "strikes where it is cold", "moves, and it is cold");
    private static final int STEPS = 40;
    private static final int BINS = STEPS * STEPS;

    private final float reach; // squares; nobody knows exactly where
    private final double[][] strikes = new double[NAMES.size()][BINS];
    private final double[][] all = new double[NAMES.size()][BINS];

    Rivals(float reach) {
        this.reach = reach;
    }

    /** What the simple rules see in a scene: for each of them, the bin of every square. */
    short[][] look(Archive.Scene scene, float[] ways) {
        float[][] lightning = View.lightning(scene, ways, reach);
        float[] there = lightning[0];
        float[] moved = lightning[1];
        var bins = new short[NAMES.size()][Sky.DOTS];
        for (int i = 0; i < Sky.DOTS; i++) {
            int cold = Math.clamp((scene.coldest()[i] & 255) / 4, 0, STEPS - 1);
            bins[0][i] = (short) many(there[i]);
            bins[1][i] = (short) many(moved[i]);
            bins[2][i] = (short) cold;
            bins[3][i] = (short) (many(moved[i]) * STEPS + cold);
        }
        return bins;
    }

    private static int many(float flashes) {
        return flashes < 1e-4f ? 0 : Math.clamp((int) (1 + 2.6 * Math.log(flashes / 1e-4)), 1, STEPS - 1);
    }

    void learn(short[][] bins, boolean[] struck) {
        learn(bins, struck, Sky.SEEN);
    }

    /** @param where only these squares teach */
    void learn(short[][] bins, boolean[] struck, boolean[] where) {
        for (int rival = 0; rival < bins.length; rival++) {
            for (int i = 0; i < Sky.DOTS; i++) {
                if (where[i]) {
                    all[rival][bins[rival][i]]++;
                    strikes[rival][bins[rival][i]] += struck[i] ? 1 : 0;
                }
            }
        }
    }

    /** @return the chance of lightning in the next hour, for every square */
    float[] forecast(int rival, short[][] bins) {
        var chance = new float[BINS];
        for (int bin = 0; bin < BINS; bin++) {
            chance[bin] = (float) ((strikes[rival][bin] + 0.01) / (all[rival][bin] + 1));
        }
        var map = new float[Sky.DOTS];
        for (int i = 0; i < Sky.DOTS; i++) {
            map[i] = chance[bins[rival][i]];
        }
        return map;
    }
}
