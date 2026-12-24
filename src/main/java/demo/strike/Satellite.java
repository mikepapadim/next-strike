package demo.strike;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import io.jhdf.HdfFile;

/**
 * What GOES-19 sees from 36,000 km above the Americas: a picture of the whole disk of the Earth every ten minutes,
 * and every flash of lightning, in files of 20 seconds.
 */
final class Satellite {

    static final int FINE = 5424; // dots of 2 km in a row of the infrared picture
    static final int BLOCK = 4;
    static final int SIDE = FINE / BLOCK; // squares of 8 km, about as fine as the lightning mapper sees
    static final int DOTS = SIDE * SIDE;
    static final double ANGLE = 5.6e-5 * BLOCK; // radians for one square
    static final double EDGE = 0.151872; // radians from the middle to the edge

    static final double HOME = Math.toRadians(-75); // the satellite stands above this longitude
    private static final double HEIGHT = 35786023.0 + 6378137.0; // metres from the middle of the Earth
    private static final double WIDE = 6378137.0;
    private static final double TALL = 6356752.31414;

    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("yyyy/DDD/HH");
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyyDDDHHmm");

    /** Temperatures of a picture, for squares of 8 km: the mean of 16 dots, and the coldest of them. In steps, see {@link #step}. */
    record Picture(byte[] mean, byte[] coldest) {
    }

    /** @param second since 1970 */
    record Flash(int second, float latitude, float longitude) {
    }

    private Satellite() {
    }

    /** From 180 K, the top of the highest storms, to 330 K, a desert at noon. 0 is not the Earth. */
    static int step(double kelvin) {
        return (int) Math.clamp(Math.round((kelvin - 180) / 0.6) + 1, 1, 255);
    }

    static double kelvin(int step) {
        return 180 + (step - 1) * 0.6;
    }

    /** @param band 13 sees the heat of clouds and ground, 9 the damp in the middle of the air @param minute one of the tens @return null if there is none */
    static Picture picture(int band, LocalDateTime minute) throws IOException, InterruptedException {
        var files = Bucket.list("ABI-L2-CMIPF/" + minute.format(HOUR) + "/OR_ABI-L2-CMIPF-M6C%02d_G19_s".formatted(band) + minute.format(MINUTE));
        return files.isEmpty() ? null : picture(Bucket.read(files.getLast()));
    }

    static Picture picture(byte[] file) {
        try (var hdf = HdfFile.fromBytes(file)) {
            var data = hdf.getDatasetByPath("CMI");
            double scale = number(data.getAttribute("scale_factor").getData());
            double offset = number(data.getAttribute("add_offset").getData());
            var dots = (short[][]) data.getData();
            var mean = new byte[DOTS];
            var coldest = new byte[DOTS];
            IntStream.range(0, SIDE).parallel().forEach(y -> {
                for (int x = 0; x < SIDE; x++) {
                    int sum = 0;
                    int count = 0;
                    int least = 65535;
                    for (int k = 0; k < BLOCK * BLOCK; k++) {
                        int value = dots[y * BLOCK + k / BLOCK][x * BLOCK + k % BLOCK] & 65535;
                        if (value != 65535 && value != 0) { // the corners of the file are empty
                            sum += value;
                            count++;
                            least = Math.min(least, value);
                        }
                    }
                    if (count > 0) {
                        mean[y * SIDE + x] = (byte) step(offset + scale * sum / count);
                        coldest[y * SIDE + x] = (byte) step(offset + scale * least);
                    }
                }
            });
            return new Picture(mean, coldest);
        }
    }

    /** The files of lightning that begin in this hour. */
    static List<Bucket.File> lightning(LocalDateTime hour) throws IOException, InterruptedException {
        return Bucket.list("GLM-L2-LCFA/" + hour.format(HOUR) + "/");
    }

    /** When a file of lightning begins; its name says so. */
    static Instant begin(Bucket.File file) {
        String time = file.name().substring(file.name().indexOf("_s") + 2);
        return LocalDateTime.parse(time.substring(0, 11), MINUTE).plusSeconds(Integer.parseInt(time.substring(11, 13))).toInstant(ZoneOffset.UTC);
    }

    /** Fetches only the places of the flashes: a tenth of the file. */
    static List<Flash> flashes(Bucket.File file) throws IOException {
        int second = (int) begin(file).getEpochSecond();
        var flashes = new ArrayList<Flash>();
        try (var pieces = new Bucket.Pieces(file); var hdf = new HdfFile(pieces, URI.create(file.name()))) {
            if (hdf.getDatasetByPath("flash_lat").getDimensions()[0] > 0) {
                var latitudes = (float[]) hdf.getDatasetByPath("flash_lat").getData();
                var longitudes = (float[]) hdf.getDatasetByPath("flash_lon").getData();
                for (int i = 0; i < latitudes.length; i++) {
                    flashes.add(new Flash(second, latitudes[i], longitudes[i]));
                }
            }
        }
        return flashes;
    }

    /** @return the square of a place on the Earth, or -1 if the satellite does not see it */
    static int square(double latitude, double longitude) {
        double[] spot = spot(latitude, longitude);
        return spot == null || spot[0] < 0 || spot[1] < 0 || spot[0] >= SIDE || spot[1] >= SIDE ? -1 : (int) spot[1] * SIDE + (int) spot[0];
    }

    /** @return column and row of a place on the Earth, with fractions, or null if the satellite does not see it */
    static double[] spot(double latitude, double longitude) {
        double around = Math.toRadians(longitude) - HOME;
        double up = Math.atan(TALL * TALL / (WIDE * WIDE) * Math.tan(Math.toRadians(latitude)));
        double flat = 1 - TALL * TALL / (WIDE * WIDE);
        double radius = TALL / Math.sqrt(1 - flat * Math.cos(up) * Math.cos(up));
        double sx = HEIGHT - radius * Math.cos(up) * Math.cos(around);
        double sy = -radius * Math.cos(up) * Math.sin(around);
        double sz = radius * Math.sin(up);
        if (HEIGHT * (HEIGHT - sx) < sy * sy + WIDE * WIDE / (TALL * TALL) * sz * sz) {
            return null;
        }
        double x = Math.asin(-sy / Math.sqrt(sx * sx + sy * sy + sz * sz));
        double y = Math.atan(sz / sx);
        return new double[] {(x + EDGE) / ANGLE, (EDGE - y) / ANGLE};
    }

    /** @return latitude and longitude of the middle of a square, or null if it is not on the Earth */
    static double[] place(int square) {
        double x = (square % SIDE + 0.5) * ANGLE - EDGE;
        double y = EDGE - (square / SIDE + 0.5) * ANGLE;
        double ratio = WIDE * WIDE / (TALL * TALL);
        double a = Math.sin(x) * Math.sin(x) + Math.cos(x) * Math.cos(x) * (Math.cos(y) * Math.cos(y) + ratio * Math.sin(y) * Math.sin(y));
        double b = -2 * HEIGHT * Math.cos(x) * Math.cos(y);
        double c = HEIGHT * HEIGHT - WIDE * WIDE;
        double under = b * b - 4 * a * c;
        if (under < 0) {
            return null;
        }
        double far = (-b - Math.sqrt(under)) / (2 * a);
        double sx = far * Math.cos(x) * Math.cos(y);
        double sy = -far * Math.sin(x);
        double sz = far * Math.cos(x) * Math.sin(y);
        return new double[] {Math.toDegrees(Math.atan(ratio * sz / Math.hypot(HEIGHT - sx, sy))), Math.toDegrees(HOME - Math.atan(sy / (HEIGHT - sx)))};
    }

    private static double number(Object value) {
        return value.getClass().isArray() ? ((Number) java.lang.reflect.Array.get(value, 0)).doubleValue() : ((Number) value).doubleValue();
    }
}
