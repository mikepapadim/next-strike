package demo.strike;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

/**
 * Greece and the countries around it, for a network that has only ever seen the Americas. The satellite above Africa sees them from the same
 * height, so its pictures become a scene as if the Earth had turned by 75 degrees and the American satellite looked at it.
 * {@link #judge} finds out whether the network is any good there.
 */
final class Abroad {

    static final double TURN = 75; // degrees between the two satellites
    private static final double SOUTH = 28;
    private static final double WEST = 5;
    private static final double NORTH = 50;
    private static final double EAST = 42;
    private static final double KM = 111.2; // for one degree to the north
    private static final double LIT = 212; // square kilometres of light for each flash that the American satellite counts

    /** Where the pictures are among the squares; a side is a multiple of what the network needs. */
    static final int LEFT = 712;
    static final int TOP = 104;
    static final int PIECE = 416;

    /**
     * The public pictures are grey, and nobody says which grey is which temperature. But both satellites see the Atlantic at the same time. These
     * tables are from five such moments: for every eighth grey, the step of {@link Satellite#step} that the American satellite saw there.
     */
    private static final int[] HEAT = {212, 200, 193, 188, 182, 177, 173, 170, 166, 162, 159, 154, 149, 144, 139, 135, 130, 125, 120, 116, 112, 108, 104, 100, 95, 90, 84, 78, 72, 66, 57, 46, 23};
    private static final int[] DAMP = {134, 129, 127, 123, 119, 116, 113, 110, 107, 104, 101, 97, 92, 86, 81, 77, 72, 68, 65, 62, 59, 56, 52, 48, 43, 39, 36, 30, 25, 22, 22, 22, 22};

    /** The colours of the lightning picture, for 1 to 20 flashes in five minutes. */
    private static final int[] COLORS = {0xffffc9, 0xfff6b6, 0xffeda2, 0xffe692, 0xfedd81, 0xfed26f, 0xfec35e, 0xfeb24c, 0xfea546, 0xfd943f, 0xfd8339, 0xfc6631, 0xfc512a, 0xf23824, 0xe8261f, 0xdb141d, 0xca0922,
            0xbc0025, 0xa10026, 0x8b0026};

    /** In training the network sees more lightning than there is. This makes its chances honest, see {@link Score}; from the 60 scenes for tuning. */
    private static final double[] LINE = {-0.2307734, 0.8786545};

    /** @param lit for each square: did lightning light it in the first ten minutes of the next hour, in the second, and so on? One bit each. */
    record Look(Archive.Scene scene, byte[] lit) {
    }

    private Abroad() {
    }

    static float chance(float said) {
        return (float) (1 / (1 + Math.exp(-LINE[0] - LINE[1] * said)));
    }

    /** @param now 10, 25, 40 or 55 minutes past the hour, because the older satellite sends a picture every 15 minutes */
    static Look fetch(LocalDateTime now, ExecutorService pool) throws Exception {
        var heat = pool.submit(() -> clouds(Meteosat.HEAT, HEAT, now.minusMinutes(10)));
        var before = pool.submit(() -> clouds(Meteosat.HEAT, HEAT, now.minusMinutes(10 + Archive.BACK)));
        var damp = pool.submit(() -> clouds(Meteosat.DAMP, DAMP, now.minusMinutes(10)));
        var lights = new ArrayList<Future<BufferedImage>>();
        for (int slot = -12; slot < 12; slot++) {
            var time = now.plusMinutes(5L * slot);
            lights.add(pool.submit(() -> Meteosat.picture(Meteosat.LIGHTNING, SOUTH, WEST, NORTH, EAST, 1850, 1100, time)));
        }
        var random = new SplittableRandom(now.toEpochSecond(ZoneOffset.UTC));
        var flashes = new ArrayList<Satellite.Flash>();
        var lit = new byte[Sky.DOTS];
        for (int slot = -12; slot < 12; slot++) {
            flashes(lights.get(slot + 12).get(), slot, random, flashes, lit);
        }
        var seconds = new short[flashes.size()];
        var latitudes = new float[seconds.length];
        var longitudes = new float[seconds.length];
        for (int i = 0; i < seconds.length; i++) {
            seconds[i] = (short) flashes.get(i).second();
            latitudes[i] = flashes.get(i).latitude();
            longitudes[i] = flashes.get(i).longitude();
        }
        var sun = now.plusHours((long) TURN / 15); // the same place below the sun
        return new Look(new Archive.Scene(sun, heat.get().mean(), heat.get().coldest(), before.get().mean(), before.get().coldest(), damp.get().mean(), seconds, latitudes, longitudes), lit);
    }

    private static Satellite.Picture clouds(String what, int[] table, LocalDateTime time) throws IOException, InterruptedException {
        int width = 1232;
        int height = 733;
        var picture = Meteosat.picture(what, SOUTH, WEST, NORTH, EAST, width, height, time);
        var sum = new double[Sky.DOTS];
        var count = new int[Sky.DOTS];
        var least = new double[Sky.DOTS];
        for (int i = 0; i < width * height; i++) {
            int grey = picture.getRGB(i % width, i / width) & 255;
            int from = grey / 8;
            double step = table[from] + (table[from + 1] - table[from]) * (grey - 8 * from) / (from == 31 ? 7.0 : 8.0);
            int square = square(i % width, i / width, width, height);
            sum[square] += step;
            least[square] = count[square]++ == 0 ? step : Math.min(least[square], step);
        }
        var mean = new byte[Sky.DOTS];
        var coldest = new byte[Sky.DOTS];
        for (int i = 0; i < Sky.DOTS; i++) {
            if (count[i] > 0) {
                mean[i] = (byte) Math.round(sum[i] / count[i]);
                coldest[i] = (byte) Math.round(least[i]);
            }
        }
        return new Satellite.Picture(mean, coldest);
    }

    private static int square(double x, double y, int width, int height) {
        return Satellite.square(NORTH - (y + 0.5) * (NORTH - SOUTH) / height, WEST + (x + 0.5) * (EAST - WEST) / width - TURN);
    }

    /**
     * The European lightning mapper says which area lit up how often, the American one where the middle of each flash was. So flashes are drawn by
     * chance within what was lit, more of them where it lit up more often, and as many as the American one would count.
     */
    private static void flashes(BufferedImage lights, int slot, SplittableRandom random, List<Satellite.Flash> flashes, byte[] lit) {
        int width = lights.getWidth();
        int height = lights.getHeight();
        var dots = new ArrayList<Integer>();
        var weights = new ArrayList<Double>(); // added up
        double weight = 0;
        double area = 0;
        for (int i = 0; i < width * height; i++) {
            int color = lights.getRGB(i % width, i / width);
            if (color >>> 24 == 0) {
                continue;
            }
            int many = many(color);
            double narrow = Math.cos(Math.toRadians(NORTH - (i / width + 0.5) * (NORTH - SOUTH) / height));
            area += many * (NORTH - SOUTH) / height * KM * (EAST - WEST) / width * KM * narrow;
            weight += many * many;
            dots.add(i);
            weights.add(weight);
            if (slot >= 0) {
                lit[square(i % width, i / width, width, height)] |= (byte) (1 << slot / 2);
            }
        }
        int count = (int) (area / LIT + random.nextDouble());
        for (int k = 0; k < count; k++) {
            int found = java.util.Collections.binarySearch(weights, random.nextDouble() * weight);
            int dot = dots.get(Math.min(dots.size() - 1, found < 0 ? -found - 1 : found));
            flashes.add(new Satellite.Flash(slot * 300 + random.nextInt(300), (float) (NORTH - (dot / width + 0.5) * (NORTH - SOUTH) / height), (float) (WEST + (dot % width + 0.5) * (EAST - WEST) / width - TURN)));
        }
    }

    private static int many(int color) {
        int best = 0;
        int least = Integer.MAX_VALUE;
        for (int i = 0; i < COLORS.length; i++) {
            int red = (color >> 16 & 255) - (COLORS[i] >> 16 & 255);
            int green = (color >> 8 & 255) - (COLORS[i] >> 8 & 255);
            int blue = (color & 255) - (COLORS[i] & 255);
            int off = red * red + green * green + blue * blue;
            if (off < least) {
                least = off;
                best = i;
            }
        }
        return best + 1;
    }

    /** Fetches scenes from random half hours. */
    static void collect(Path folder, LocalDateTime first, LocalDateTime last, int count) throws Exception {
        Files.createDirectories(folder);
        var random = new SplittableRandom(7);
        long halves = java.time.Duration.between(first, last).toMinutes() / 30;
        try (var pool = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < count; i++) {
                save(folder, first.plusMinutes(30 * random.nextLong(halves) + 10), pool);
            }
        }
    }

    static void save(Path folder, LocalDateTime now, ExecutorService pool) throws IOException, InterruptedException {
        String name = now.toString().replace(':', '-');
        if (Files.exists(folder.resolve(name + ".scene"))) {
            return;
        }
        try {
            var look = fetch(now, pool);
            Files.write(folder.resolve(name + ".lit"), look.lit);
            Archive.write(look.scene, folder.resolve(name + ".scene"));
            System.out.printf("%s: %d flashes%n", now, look.scene.seconds().length);
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            System.out.println(now + ": " + e);
        }
    }

    private record Case(boolean test, short[][] bins, boolean[] struck, boolean[] quiet, boolean[] where, float[] chance) {
    }

    /**
     * The network against the simple rivals. The rivals learn from three quarters of the scenes here, and the network does not: only its chances are
     * corrected with them, see {@link #LINE}. The scenes for the test are from other weeks.
     */
    static void judge(Path folder) throws Exception {
        var cases = new ArrayList<Case>();
        var rivals = new Rivals(1.5f);
        try (var winds = new Winds(); var forecast = Forecast.trained(); var files = Files.list(folder)) {
            for (var file : files.filter(f -> f.toString().endsWith(".scene")).sorted().toList()) {
                var name = file.getFileName().toString().replace(".scene", "");
                var scene = Archive.read(file);
                byte[] lit = Files.readAllBytes(folder.resolve(name + ".lit"));
                float[] ways = winds.find(scene.before(), scene.heat());
                float[] said = forecast.look(new View(scene, ways), LEFT, TOP, PIECE);
                var struck = new boolean[Sky.DOTS];
                var where = new boolean[Sky.DOTS];
                boolean[] quiet = Sky.near(scene, -3600, 3);
                var chance = new float[Sky.DOTS];
                IntStream.range(0, PIECE * PIECE).parallel().forEach(k -> {
                    int i = (TOP + k / PIECE) * Sky.SIDE + LEFT + k % PIECE;
                    double[] place = Satellite.place(i);
                    where[i] = scene.heat()[i] != 0 && place != null && place[0] > 31 && place[0] < 46 && place[1] + TURN > 9 && place[1] + TURN < 38; // not at the edge of the pictures
                    struck[i] = lit[i] != 0;
                    quiet[i] = where[i] && !quiet[i];
                    chance[i] = chance(said[Sky.SLOTS * PIECE * PIECE + k]);
                });
                boolean test = Archive.use(LocalDateTime.parse(name.replaceAll("T(\\d\\d)-", "T$1:"))) == Archive.TEST;
                short[][] bins = rivals.look(scene, ways);
                if (!test) {
                    rivals.learn(bins, struck, where);
                }
                cases.add(new Case(test, bins, struck, quiet, where, chance));
            }
        }
        var tests = cases.stream().filter(Case::test).toList();
        System.out.printf("%d scenes for tuning, %d for the test%n", cases.size() - tests.size(), tests.size());
        for (int rival = 0; rival <= Rivals.NAMES.size(); rival++) {
            boolean network = rival == Rivals.NAMES.size();
            var all = new Score(network ? "the network" : Rivals.NAMES.get(rival));
            var fresh = new Score(all.name);
            for (var one : tests) {
                float[] chance = network ? one.chance : rivals.forecast(rival, one.bins);
                all.add(chance, one.struck, one.where);
                fresh.add(chance, one.struck, one.quiet);
            }
            System.out.printf("%-24s | all lightning: skill %.3f, precision %.3f | new lightning: skill %.3f, precision %.3f%n", all.name, all.skill(), all.precision(), fresh.skill(), fresh.precision());
        }
    }
}
