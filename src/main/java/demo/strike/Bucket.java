package demo.strike;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.ByteBuffer;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/** NOAA's public files of the satellite GOES-19. Nobody needs an account or a key to read them. */
final class Bucket {

    record File(String name, long size) {
    }

    private static final String HOME = "https://storage.googleapis.com/";
    private static final String NAME = "gcp-public-data-goes-19";
    private static final Pattern ITEM = Pattern.compile("\"name\": \"([^\"]+)\"[^}]*?\"size\": \"(\\d+)\"");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private Bucket() {
    }

    /** @return the files whose names start like this, oldest first */
    static List<File> list(String start) throws IOException, InterruptedException {
        var files = new ArrayList<File>();
        var items = ITEM.matcher(new String(get(HOME + "storage/v1/b/" + NAME + "/o?fields=items(name,size)&prefix=" + start, null, 30)));
        while (items.find()) {
            files.add(new File(items.group(1), Long.parseLong(items.group(2))));
        }
        return files;
    }

    static byte[] read(File file) throws IOException, InterruptedException {
        return get(HOME + NAME + "/" + file.name, null, 120);
    }

    /** Tries again after a hiccup of the network. The time limit is for the whole answer. */
    private static byte[] get(String address, String range, int seconds) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(address));
        if (range != null) {
            request.header("Range", range);
        }
        for (int attempt = 0;; attempt++) {
            var answer = HTTP.sendAsync(request.build(), BodyHandlers.ofByteArray());
            try {
                var body = answer.get(seconds, TimeUnit.SECONDS);
                if (body.statusCode() == 200 || body.statusCode() == 206) {
                    return body.body();
                }
                if (body.statusCode() == 404 || attempt == 4) {
                    throw new java.io.FileNotFoundException(address + ": " + body.statusCode());
                }
            } catch (ExecutionException | TimeoutException e) {
                answer.cancel(true);
                if (attempt == 4) {
                    throw new IOException(address, e);
                }
            }
            Thread.sleep(500L << attempt);
        }
    }

    /** A file that is fetched in pieces, and only where somebody looks. */
    static final class Pieces implements SeekableByteChannel {
        private static final int PIECE = 16384;
        private final File file;
        private final Map<Long, byte[]> pieces = new HashMap<>();
        private long at;

        Pieces(File file) {
            this.file = file;
        }

        @Override
        public int read(ByteBuffer to) throws IOException {
            if (at >= file.size) {
                return -1;
            }
            int before = to.remaining();
            while (to.hasRemaining() && at < file.size) {
                byte[] piece = piece(at / PIECE);
                int from = (int) (at % PIECE);
                int count = Math.min(to.remaining(), piece.length - from);
                to.put(piece, from, count);
                at += count;
            }
            return before - to.remaining();
        }

        private byte[] piece(long number) throws IOException {
            byte[] piece = pieces.get(number);
            if (piece == null) {
                long from = number * PIECE;
                try {
                    piece = get(HOME + NAME + "/" + file.name, "bytes=" + from + "-" + (Math.min(from + PIECE, file.size) - 1), 30);
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
                pieces.put(number, piece);
            }
            return piece;
        }

        long fetched() {
            return pieces.values().stream().mapToLong(p -> p.length).sum();
        }

        @Override
        public long position() {
            return at;
        }

        @Override
        public SeekableByteChannel position(long to) {
            at = to;
            return this;
        }

        @Override
        public long size() {
            return file.size;
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public void close() {
        }

        @Override
        public int write(ByteBuffer from) {
            throw new NonWritableChannelException();
        }

        @Override
        public SeekableByteChannel truncate(long size) {
            throw new NonWritableChannelException();
        }
    }
}
