package demo.strike;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Scenes to learn from: what the satellite saw at one time, and the lightning of the hour before and the hour after. */
final class Archive {

    static final int BACK = 30; // minutes between the two heat pictures
    private static final int PICTURES = 5;

    /**
     * @param heat the clouds and the ground now @param coldest in each square @param before half an hour earlier @param damp the middle of the air
     * @param seconds of each flash, from {@code -3600} to {@code 3599}, where 0 is now
     */
    record Scene(LocalDateTime now, byte[] heat, byte[] coldest, byte[] before, byte[] coldestBefore, byte[] damp, short[] seconds, float[] latitudes, float[] longitudes) {
    }

    private Archive() {
    }

    /** @param now one of the tens of minutes; the picture that begins then is ready ten minutes later @return null if something is missing */
    static Scene fetch(LocalDateTime now, int threads) throws Exception {
        try (var pool = Executors.newFixedThreadPool(threads)) {
            var heat = pool.submit(() -> Satellite.picture(13, now.minusMinutes(10)));
            var before = pool.submit(() -> Satellite.picture(13, now.minusMinutes(10 + BACK)));
            var damp = pool.submit(() -> Satellite.picture(9, now.minusMinutes(10)));
            long zero = now.toEpochSecond(ZoneOffset.UTC);
            var files = new java.util.ArrayList<Bucket.File>();
            for (int hour = -1; hour <= 1; hour++) {
                for (var file : Satellite.lightning(now.plusHours(hour))) {
                    long second = Satellite.begin(file).getEpochSecond() - zero;
                    if (second >= -3600 && second < 3600) {
                        files.add(file);
                    }
                }
            }
            if (files.size() < 350) { // of 360
                return null;
            }
            List<Future<List<Satellite.Flash>>> parts = files.stream().map(f -> pool.submit(() -> Satellite.flashes(f))).toList();
            var flashes = new java.util.ArrayList<Satellite.Flash>();
            for (var part : parts) {
                flashes.addAll(part.get());
            }
            if (heat.get() == null || before.get() == null || damp.get() == null) {
                return null;
            }
            var seconds = new short[flashes.size()];
            var latitudes = new float[seconds.length];
            var longitudes = new float[seconds.length];
            IntStream.range(0, seconds.length).forEach(i -> {
                seconds[i] = (short) (flashes.get(i).second() - zero);
                latitudes[i] = flashes.get(i).latitude();
                longitudes[i] = flashes.get(i).longitude();
            });
            return new Scene(now, heat.get().mean(), heat.get().coldest(), before.get().mean(), before.get().coldest(), damp.get().mean(), seconds, latitudes, longitudes);
        }
    }

    static final int LEARN = 0;
    static final int TEST = 1;
    static final int TUNE = 2;

    /** One week of five is kept away from the training, to test on. Three days are for tuning. The days next to the week are not used. */
    static int use(LocalDateTime now) {
        int day = (int) (now.toLocalDate().toEpochDay() - 20000) % 35;
        return day < 7 ? TEST : day == 7 || day == 34 ? -1 : day >= 18 && day <= 20 ? TUNE : LEARN;
    }

    /** Fetches scenes from random hours of the archive until stopped. The order is always the same. */
    static void collect(Path folder, java.time.LocalDate first, java.time.LocalDate last, int count) throws Exception {
        var random = new java.util.SplittableRandom(1);
        for (int i = 0; i < count; i++) {
            var now = first.atStartOfDay().plusDays(random.nextLong(last.toEpochDay() - first.toEpochDay())).plusMinutes(10L * random.nextInt(144));
            if (use(now) < 0) {
                continue;
            }
            var file = folder.resolve(now.toString().replace(':', '-') + ".scene");
            if (Files.exists(file)) {
                continue;
            }
            long start = System.nanoTime();
            try {
                var scene = fetch(now, 24);
                if (scene != null) {
                    write(scene, file);
                }
                System.out.printf("%d %s use %d: %s, %.0f s%n", i, now, use(now), scene == null ? "incomplete" : scene.seconds.length + " flashes", (System.nanoTime() - start) / 1e9);
            } catch (Exception e) {
                System.out.println(i + " " + now + ": " + e);
            }
        }
    }

    static void write(Scene scene, Path file) throws IOException {
        var part = file.resolveSibling(file.getFileName() + ".part");
        try (var out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(part), 1 << 16)))) {
            out.writeLong(scene.now.toEpochSecond(ZoneOffset.UTC));
            for (byte[] picture : List.of(scene.heat, scene.coldest, scene.before, scene.coldestBefore, scene.damp)) {
                out.write(picture);
            }
            out.writeInt(scene.seconds.length);
            for (int i = 0; i < scene.seconds.length; i++) {
                out.writeShort(scene.seconds[i]);
                out.writeFloat(scene.latitudes[i]);
                out.writeFloat(scene.longitudes[i]);
            }
        }
        Files.move(part, file);
    }

    static Scene read(Path file) throws IOException {
        return read(Files.newInputStream(file));
    }

    static Scene read(InputStream file) throws IOException {
        try (var in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(file, 1 << 16), 1 << 16))) {
            var now = LocalDateTime.ofEpochSecond(in.readLong(), 0, ZoneOffset.UTC);
            var pictures = new byte[PICTURES][];
            for (int i = 0; i < PICTURES; i++) {
                pictures[i] = in.readNBytes(Satellite.DOTS);
            }
            int count = in.readInt();
            var seconds = new short[count];
            var latitudes = new float[count];
            var longitudes = new float[count];
            for (int i = 0; i < count; i++) {
                seconds[i] = in.readShort();
                latitudes[i] = in.readFloat();
                longitudes[i] = in.readFloat();
            }
            return new Scene(now, pictures[0], pictures[1], pictures[2], pictures[3], pictures[4], seconds, latitudes, longitudes);
        }
    }
}
