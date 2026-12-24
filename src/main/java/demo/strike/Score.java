package demo.strike;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/** How good is a forecast that says a chance for every square? {@link #run} compares all of them. Not needed to run the demo. */
final class Score {

    private static final int STEPS = 200;

    final String name;
    private final long[] strikes = new long[STEPS + 1]; // squares with this chance where lightning came
    private final long[] all = new long[STEPS + 1];
    private double wrong;
    private long squares;

    Score(String name) {
        this.name = name;
    }

    /** @param where only these squares count, or null for all that the lightning mapper sees */
    void add(float[] chance, boolean[] struck, boolean[] where) {
        for (int i = 0; i < chance.length; i++) {
            if (Sky.SEEN[i] && (where == null || where[i])) {
                int step = Math.clamp(Math.round(chance[i] * STEPS), 0, STEPS);
                all[step]++;
                strikes[step] += struck[i] ? 1 : 0;
                double off = chance[i] - (struck[i] ? 1 : 0);
                wrong += off * off;
                squares++;
            }
        }
    }

    /** The Brier score, as a share of what a forecast gets that always says the average. 1 is perfect, 0 is useless. */
    double skill() {
        double came = java.util.Arrays.stream(strikes).sum();
        double average = came / squares;
        return 1 - wrong / squares / (average * (1 - average));
    }

    /** Hits, as a share of all squares that were forecast or struck, if a chance from this step on counts as yes. */
    double overlap(int step) {
        long hits = 0;
        long said = 0;
        long came = 0;
        for (int i = 0; i <= STEPS; i++) {
            hits += i >= step ? strikes[i] : 0;
            said += i >= step ? all[i] : 0;
            came += strikes[i];
        }
        return (double) hits / Math.max(1, said + came - hits);
    }

    int bestStep() {
        int best = 1;
        for (int step = 1; step <= STEPS; step++) {
            best = overlap(step) > overlap(best) ? step : best;
        }
        return best;
    }

    /** The mean share of hits among the squares that were forecast, over all limits. */
    double precision() {
        long hits = 0;
        long said = 0;
        double sum = 0;
        for (int i = STEPS; i >= 0; i--) {
            hits += strikes[i];
            said += all[i];
            sum += said == 0 ? 0 : (double) strikes[i] * hits / said;
        }
        return sum / Math.max(1, hits);
    }

    double share() {
        return (double) java.util.Arrays.stream(strikes).sum() / squares;
    }

    /**
     * The network against the simple rivals, on weeks that none of them has seen. The rivals learn from the days for training and for tuning.
     * The network's chances are corrected on the days for tuning, and all limits for yes and no are chosen there.
     */
    static void run(Path folder, Path weights) throws Exception {
        var rivals = new Rivals(1.5f); // of 0.5, 1, 1.5, 2.5 and 4 squares, this is the best for them
        var names = new ArrayList<>(Rivals.NAMES);
        try (var winds = new Winds(); var forecast = weights == null ? null : new Forecast(weights)) {
            for (int use : new int[] {Archive.LEARN, Archive.TUNE}) {
                for (var file : Training.files(folder, use)) {
                    var scene = Archive.read(file);
                    rivals.learn(rivals.look(scene, winds.find(scene.before(), scene.heat())), Sky.struck(scene));
                }
            }
            if (forecast != null) {
                names.add("the network");
            }
            var tune = Training.files(folder, Archive.TUNE);
            double[] line = forecast == null ? null : correct(tune, winds, forecast);
            var tuned = scores(names, tune, winds, rivals, forecast, line);
            var tests = Training.files(folder, Archive.TEST);
            var tested = scores(names, tests, winds, rivals, forecast, line);
            System.out.printf("%d scenes for tuning, %d for the test; chances corrected by %s%n", tune.size(), tests.size(), java.util.Arrays.toString(line));
            System.out.printf("%-24s | all lightning, %.2f%% of squares: skill, precision, overlap | new lightning, %.2f%%: skill, precision, overlap%n", "", 100 * tested[0][0].share(), 100 * tested[0][1].share());
            for (int i = 0; i < names.size(); i++) {
                System.out.printf("%-24s | %.3f %.3f %.3f | %.3f %.3f %.3f%n", names.get(i), tested[i][0].skill(), tested[i][0].precision(), tested[i][0].overlap(tuned[i][0].bestStep()),
                        tested[i][1].skill(), tested[i][1].precision(), tested[i][1].overlap(tuned[i][1].bestStep()));
            }
        }
    }

    /** For each forecast: one score for all squares, and one for those with no lightning within 28 km in the last hour. */
    private static Score[][] scores(List<String> names, List<Path> files, Winds winds, Rivals rivals, Forecast forecast, double[] line) throws Exception {
        var scores = new Score[names.size()][];
        for (int i = 0; i < scores.length; i++) {
            scores[i] = new Score[] {new Score(names.get(i)), new Score(names.get(i))};
        }
        for (var file : files) {
            var scene = Archive.read(file);
            float[] ways = winds.find(scene.before(), scene.heat());
            short[][] bins = rivals.look(scene, ways);
            boolean[] struck = Sky.struck(scene);
            boolean[] quiet = Sky.near(scene, -3600, 3);
            for (int i = 0; i < quiet.length; i++) {
                quiet[i] = !quiet[i];
            }
            IntStream.range(0, Rivals.NAMES.size()).parallel().forEach(i -> {
                float[] chance = rivals.forecast(i, bins);
                scores[i][0].add(chance, struck, null);
                scores[i][1].add(chance, struck, quiet);
            });
            if (forecast != null) {
                float[] said = forecast.look(new View(scene, ways));
                var chance = new float[Sky.DOTS];
                for (int i = 0; i < Sky.DOTS; i++) {
                    chance[i] = (float) (1 / (1 + Math.exp(-line[0] - line[1] * said[Sky.SLOTS * Sky.DOTS + i])));
                }
                scores[names.size() - 1][0].add(chance, struck, null);
                scores[names.size() - 1][1].add(chance, struck, quiet);
            }
        }
        return scores;
    }

    /** In training the network sees more lightning than there is. This finds the line that makes its chances honest again. */
    static double[] correct(List<Path> files, Winds winds, Forecast forecast) throws Exception {
        var all = new double[400]; // squares by what the network said, from -20 to 20
        var came = new double[400];
        for (var file : files) {
            var scene = Archive.read(file);
            float[] said = forecast.look(new View(scene, winds.find(scene.before(), scene.heat())));
            boolean[] struck = Sky.struck(scene);
            for (int i = 0; i < Sky.DOTS; i++) {
                if (Sky.SEEN[i]) {
                    int bin = Math.clamp((int) ((said[Sky.SLOTS * Sky.DOTS + i] + 20) * 10), 0, 399);
                    all[bin]++;
                    came[bin] += struck[i] ? 1 : 0;
                }
            }
        }
        double a = 0;
        double b = 1;
        for (int turn = 0; turn < 50; turn++) { // Newton's method, for two numbers
            double ga = 0;
            double gb = 0;
            double aa = 1e-6;
            double ab = 0;
            double bb = 1e-6;
            for (int bin = 0; bin < all.length; bin++) {
                double x = (bin + 0.5) / 10 - 20;
                double p = 1 / (1 + Math.exp(-a - b * x));
                double off = came[bin] - all[bin] * p;
                double weight = all[bin] * p * (1 - p);
                ga += off;
                gb += off * x;
                aa += weight;
                ab += weight * x;
                bb += weight * x * x;
            }
            double under = aa * bb - ab * ab;
            a += (bb * ga - ab * gb) / under;
            b += (aa * gb - ab * ga) / under;
        }
        return new double[] {a, b};
    }
}
