package demo.strike;

import java.io.IOException;
import java.nio.file.Path;
import java.util.stream.IntStream;

import ai.beestream.jitnn.Grad;
import ai.beestream.jitnn.Tensor;

/** The whole disk of the Earth at once: 1.8 million squares go through the network, and each gets its chance of lightning. */
final class Forecast implements AutoCloseable {

    private static final int SIDE = (Sky.SIDE + Network.STRIDE - 1) / Network.STRIDE * Network.STRIDE;

    private final Network network = new Network();

    Forecast(Path weights) throws IOException {
        Training.load(network, weights);
        network.train(false);
    }

    /** @return seven maps, one behind the other: six times ten minutes, and the hour; not yet chances, a sigmoid makes them */
    float[] look(View view) {
        // tag::forecast[]
        var seen = new float[Network.SEEN * SIDE * SIDE];
        view.see(0, 0, SIDE, 0, seen, 0);
        float[] said = Grad.inference(() -> network.forward(Tensor.of(seen, 1, Network.SEEN, SIDE, SIDE))).toFloatArray();
        // end::forecast[]
        var maps = new float[Network.SAID * Sky.DOTS];
        IntStream.range(0, Network.SAID * Sky.SIDE).parallel().forEach(row -> {
            int map = row / Sky.SIDE;
            int y = row % Sky.SIDE;
            System.arraycopy(said, (map * SIDE + y) * SIDE, maps, (map * Sky.SIDE + y) * Sky.SIDE, Sky.SIDE);
        });
        return maps;
    }

    @Override
    public void close() {
        network.close();
    }
}
