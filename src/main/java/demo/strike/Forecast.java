package demo.strike;

import java.io.IOException;
import java.nio.file.Path;
import java.util.stream.IntStream;

import ai.beestream.jitnn.Grad;
import ai.beestream.jitnn.Tensor;

/** All squares of a map go through the network at once, and each gets its chance of lightning. */
final class Forecast implements AutoCloseable {

    private static final int SIDE = (Sky.SIDE + Network.STRIDE - 1) / Network.STRIDE * Network.STRIDE;

    private final Network network = new Network();

    Forecast(Path weights) throws IOException {
        Training.load(network, weights);
        network.train(false);
    }

    /** The whole disk of the Earth: 1.8 million squares. */
    float[] look(View view) {
        float[] said = look(view, 0, 0, SIDE);
        var maps = new float[Network.SAID * Sky.DOTS];
        IntStream.range(0, Network.SAID * Sky.SIDE).parallel().forEach(row -> {
            int map = row / Sky.SIDE;
            int y = row % Sky.SIDE;
            System.arraycopy(said, (map * SIDE + y) * SIDE, maps, (map * Sky.SIDE + y) * Sky.SIDE, Sky.SIDE);
        });
        return maps;
    }

    /**
     * A piece of the Earth. @param side a multiple of {@link Network#STRIDE}
     * @return seven maps, one behind the other: six times ten minutes, and the hour; not yet chances, a sigmoid makes them
     */
    float[] look(View view, int left, int top, int side) {
        // tag::forecast[]
        var seen = new float[Network.SEEN * side * side];
        view.see(left, top, side, 0, seen, 0);
        return Grad.inference(() -> network.forward(Tensor.of(seen, 1, Network.SEEN, side, side))).toFloatArray();
        // end::forecast[]
    }

    /** The network that is part of the program. */
    static Forecast trained() throws IOException {
        var file = java.nio.file.Files.createTempFile("strike", ".safetensors");
        try (var in = Forecast.class.getResourceAsStream("/strike.safetensors")) {
            java.nio.file.Files.copy(in, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return new Forecast(file);
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
    }

    @Override
    public void close() {
        network.close();
    }
}
