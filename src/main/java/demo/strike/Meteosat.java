package demo.strike;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.imageio.ImageIO;

/**
 * What Europe's satellite Meteosat sees from 36,000 km above Africa: the clouds every ten minutes, and where lightning lit them in every five.
 * The pictures come from EUMETSAT's public map service. Nobody needs an account or a key.
 */
final class Meteosat {

    static final String CLOUDS = "mtg_fd:ir105_hrfi"; // heat, at 10.5 micrometres; what is cold is bright
    static final String LIGHTNING = "mtg_fd:li_afa"; // the area that flashes lit

    static final String HEAT = "msg_fes:ir108"; // from an older Meteosat, at 10.8 micrometres; its greys always mean the same temperature
    static final String DAMP = "msg_fes:wv062"; // the damp in the middle of the air

    /** A piece of the Earth, in degrees. All pictures have {@link Winds#SIDE} squares in a row. */
    record Box(double south, double west, double degrees) {
    }

    static final Box WHOLE = new Box(-65, -65, 130); // squares of 11 km
    static final Box GREECE = new Box(31.2, 17, 13.56); // squares of 1 km

    private static final String HOME = "https://view.eumetsat.int/geoserver/wms?service=WMS&version=1.3.0&request=GetMap&styles=&crs=EPSG:4326";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private Meteosat() {
    }

    static BufferedImage picture(String what, Box box, LocalDateTime time) throws IOException, InterruptedException {
        return picture(what, box.south, box.west, box.south + box.degrees, box.west + box.degrees, Winds.SIDE, Winds.SIDE, time);
    }

    static BufferedImage picture(String what, double south, double west, double north, double east, int width, int height, LocalDateTime time) throws IOException, InterruptedException {
        var address = String.format(Locale.ROOT, "%s&layers=%s&format=image/png&width=%d&height=%d&bbox=%f,%f,%f,%f&time=%s", HOME, what, width, height, south, west, north, east, time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:00'Z'")));
        var request = HttpRequest.newBuilder(URI.create(address)).build();
        for (int attempt = 0;; attempt++) {
            var answer = HTTP.sendAsync(request, BodyHandlers.ofByteArray());
            try {
                var body = answer.get(90, TimeUnit.SECONDS); // for the whole answer
                var picture = body.statusCode() == 200 ? ImageIO.read(new ByteArrayInputStream(body.body())) : null;
                if (picture != null) {
                    return picture;
                }
            } catch (ExecutionException | TimeoutException e) {
                answer.cancel(true);
            }
            if (attempt == 3) {
                throw new IOException("no picture: " + address);
            }
            Thread.sleep(1000L << attempt);
        }
    }
}
