package demo.strike;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.SplittableRandom;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;

/** Hours of clouds and lightning, recorded from {@link Meteosat}, and every 15 minutes what the network needs for a forecast. */
final class Replay {

    private static final int SIDE = Winds.SIDE;
    static final double ATHENS_NORTH = 37.98;
    static final double ATHENS_EAST = 23.73;
    static final int BETWEEN = 15; // minutes between two forecasts
    private static final double KM = 111.2; // for one degree to the north
    private static final int NEAR = 15; // km

    private Replay() {
    }

    static byte[] resource(String name) throws IOException {
        try (var in = Replay.class.getResourceAsStream("/replay/" + name)) {
            if (in == null) {
                throw new java.io.FileNotFoundException(name);
            }
            return in.readAllBytes();
        }
    }

    /** How warm it is, as the kernel wants it. */
    static byte[] heat(String name) throws IOException {
        return ((DataBufferByte) ImageIO.read(new ByteArrayInputStream(resource(name))).getRaster().getDataBuffer()).getData();
    }

    /** Fetches a recording. Not needed to run the demo. @param begin 10 or 40 minutes past the hour @param pictures of the clouds, ten minutes apart */
    static void record(LocalDateTime begin, int pictures, Path folder) throws Exception {
        Files.createDirectories(folder);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var clouds = new ArrayList<Future<?>>();
            for (int i = 0; i < pictures; i++) {
                var time = begin.plusMinutes(10L * i);
                var number = "%02d.jpg".formatted(i);
                clouds.add(pool.submit(() -> save(warm(Meteosat.picture(Meteosat.CLOUDS, Meteosat.WHOLE, time)), folder.resolve("whole-" + number))));
                clouds.add(pool.submit(() -> save(warm(Meteosat.picture(Meteosat.CLOUDS, Meteosat.GREECE, time)), folder.resolve("greece-" + number))));
            }
            int slots = 2 * (pictures - 1); // of five minutes
            var whole = new ArrayList<Future<BufferedImage>>();
            var greece = new ArrayList<Future<BufferedImage>>();
            for (int i = 0; i < slots; i++) {
                var time = begin.plusMinutes(5L * i);
                whole.add(pool.submit(() -> Meteosat.picture(Meteosat.LIGHTNING, Meteosat.WHOLE, time)));
                greece.add(pool.submit(() -> Meteosat.picture(Meteosat.LIGHTNING, Meteosat.GREECE, time)));
            }
            for (int i = 0; i <= 10 * (pictures - 1) / BETWEEN; i++) { // what the network sees
                Archive.write(Abroad.fetch(begin.plusMinutes(BETWEEN * i), pool).scene(), folder.resolve("scene-%02d".formatted(i)));
            }
            for (var cloud : clouds) {
                cloud.get();
            }
            var random = new SplittableRandom(7);
            var lit = new ArrayList<String>();
            int count = 0;
            try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(folder.resolve("sparks.bin"))))) {
                for (int slot = 0; slot < slots; slot++) {
                    count += sparks(whole.get(slot).get(), Meteosat.WHOLE, slot, 0.8, random, out);
                    count += sparks(greece.get(slot).get(), Meteosat.GREECE, slot, 0.02, random, out);
                    lit.add(String.valueOf(Math.round(litNearAthens(greece.get(slot).get()))));
                }
            }
            Files.writeString(folder.resolve("about.json"), "{\"begin\":\"%sZ\",\"pictures\":%d,\"lit\":[%s]}\n".formatted(begin.toString().length() == 16 ? begin + ":00" : begin, pictures, String.join(",", lit)));
            System.out.println(count + " sparks, near Athens lit km2: " + lit);
        }
    }

    /** The satellite's picture shows cold as bright. Here a high number is warm. */
    private static byte[] warm(BufferedImage picture) {
        var heat = new byte[SIDE * SIDE];
        for (int i = 0; i < heat.length; i++) {
            heat[i] = (byte) (255 - (picture.getRGB(i % SIDE, i / SIDE) & 255));
        }
        return heat;
    }

    /**
     * The satellite says which area lightning lit, not where each flash was. So the page gets sparks at random places and times within what was
     * lit in these five minutes; the more flashes, the more sparks.
     */
    private static int sparks(BufferedImage lightning, Meteosat.Box box, int slot, double each, SplittableRandom random, DataOutputStream out) throws IOException {
        double step = box.degrees() / SIDE;
        int count = 0;
        for (int i = 0; i < SIDE * SIDE; i++) {
            int color = lightning.getRGB(i % SIDE, i / SIDE);
            if (color >>> 24 < 128) {
                continue;
            }
            double north = box.south() + box.degrees() - (i / SIDE + random.nextDouble()) * step;
            double east = box.west() + (i % SIDE + random.nextDouble()) * step;
            var greece = Meteosat.GREECE;
            boolean inGreece = north > greece.south() && north < greece.south() + greece.degrees() && east > greece.west() && east < greece.west() + greece.degrees();
            double many = 1 + 5 * (1 - (color >> 8 & 255) / 255.0); // from yellow to dark red
            if (inGreece == (box == greece) && random.nextDouble() < each * many) {
                out.writeShort(slot * 300 + random.nextInt(300));
                out.writeShort((int) Math.round(north * 400));
                out.writeShort((int) Math.round(east * 400));
                count++;
            }
        }
        return count;
    }

    /** @return the square kilometres that lightning lit within 15 km of Athens */
    private static double litNearAthens(BufferedImage lightning) {
        var box = Meteosat.GREECE;
        double step = box.degrees() / SIDE;
        double area = 0;
        for (int i = 0; i < SIDE * SIDE; i++) {
            if (lightning.getRGB(i % SIDE, i / SIDE) >>> 24 >= 128) {
                double north = box.south() + box.degrees() - (i / SIDE + 0.5) * step;
                double narrow = Math.cos(Math.toRadians(north));
                double east = box.west() + (i % SIDE + 0.5) * step;
                if (Math.hypot((north - ATHENS_NORTH) * KM, (east - ATHENS_EAST) * KM * narrow) < NEAR) {
                    area += step * KM * step * KM * narrow;
                }
            }
        }
        return area;
    }

    private static Void save(byte[] heat, Path file) throws IOException {
        var image = new BufferedImage(SIDE, SIDE, BufferedImage.TYPE_BYTE_GRAY);
        image.getRaster().setDataElements(0, 0, SIDE, SIDE, heat);
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        var how = writer.getDefaultWriteParam();
        how.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        how.setCompressionQuality(0.82f);
        Files.deleteIfExists(file);
        try (var out = ImageIO.createImageOutputStream(file.toFile())) {
            writer.setOutput(out);
            writer.write(null, new IIOImage(image, null, null), how);
        } finally {
            writer.dispose();
        }
        return null;
    }
}
