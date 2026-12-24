package demo.strike;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.stream.IntStream;

import ai.beestream.jitnn.F;
import ai.beestream.jitnn.Tensor;
import ai.beestream.jitnn.io.StateDict;
import ai.beestream.jitnn.nn.optim.Adam;
import ai.beestream.jitnn.nn.optim.LRScheduler;

/** Trains the network on the GPU, on scenes from NOAA's archive. Not needed to run the demo. */
final class Training {

    private static final int BATCH = 8;
    private static final int PIECE = 256; // squares: 2,000 km
    private static final int EVERY = 20; // steps between looks at the weights, for their average

    private record Batch(float[] seen, float[] truth, float[] counts) {
    }

    private Training() {
    }

    /** @param use one of {@link Archive#LEARN}, {@link Archive#TEST}, {@link Archive#TUNE} */
    static List<Path> files(Path folder, int use) throws IOException {
        try (var all = Files.list(folder)) {
            return all.filter(f -> f.toString().endsWith(".scene"))
                    .filter(f -> Archive.use(java.time.LocalDateTime.parse(f.getFileName().toString().substring(0, 16).replaceAll("T(\\d\\d)-", "T$1:"))) == use).sorted().toList();
        }
    }

    static void run(Path folder, Path before, int steps, float speed, Path result) throws Exception {
        var views = new ArrayList<View>();
        var struck = new ArrayList<int[]>(); // where lightning is, to look there more often
        try (var winds = new Winds()) {
            for (var file : files(folder, Archive.LEARN)) {
                var scene = Archive.read(file);
                var view = new View(scene, winds.find(scene.before(), scene.heat()));
                views.add(view);
                struck.add(IntStream.range(0, Sky.DOTS).filter(i -> view.came[i] != 0 && Sky.SEEN[i]).toArray());
            }
        }
        var network = new Network();
        if (before != null) {
            load(network, before);
        }
        network.train(true);
        var weights = all(network);
        var optimizer = Adam.adamW(network.parameters(), speed, 0.02f);
        var rate = LRScheduler.warmupCosine(optimizer, Math.min(300, steps / 10), steps, 0.02f);
        System.out.printf("%,d parameters, %d scenes, %,d steps%n", network.parameterCount(), views.size(), steps);
        var ready = new ArrayBlockingQueue<Batch>(16);
        for (int thread = 0; thread < 8; thread++) {
            var random = new SplittableRandom(before == null ? 42 + thread : 4242 + thread);
            Thread.ofPlatform().daemon().start(() -> {
                while (true) {
                    try {
                        ready.put(batch(views, struck, random));
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            });
        }
        float[][] average = null;
        double sum = 0;
        long start = System.nanoTime();
        int report = Math.max(1, Math.min(500, steps / 5));
        for (int step = 1; step <= steps; step++) {
            Batch batch = ready.take();
            Tensor guess = network.forward(Tensor.of(batch.seen, BATCH, Network.SEEN, PIECE, PIECE));
            Tensor loss = F.binaryCrossEntropyWithLogits(guess, maps(batch.truth), F.Reduction.NONE).mul(maps(batch.counts)).mean();
            loss.backward();
            optimizer.clipGradNorm(1f);
            optimizer.step();
            sum += loss.item();
            optimizer.zeroGrad();
            rate.step();
            if (step % EVERY == 0 && step >= steps / 4) {
                average = blend(average, weights, 0.98f);
            }
            if (step % report == 0) {
                System.out.printf("step %,d: loss %.5f, %.1f ms a step%n", step, sum / report, (System.nanoTime() - start) / 1e6 / report);
                sum = 0;
                if (step % 5000 == 0) {
                    save(average, weights, result);
                }
                start = System.nanoTime();
            }
        }
        save(average, weights, result);
        System.out.println("saved " + result.toAbsolutePath());
    }

    private static Tensor maps(float[] dots) {
        return Tensor.of(dots, BATCH, Network.SAID, PIECE, PIECE);
    }

    private static Batch batch(List<View> views, List<int[]> struck, SplittableRandom random) {
        int dots = PIECE * PIECE;
        var batch = new Batch(new float[BATCH * Network.SEEN * dots], new float[BATCH * Network.SAID * dots], new float[BATCH * Network.SAID * dots]);
        for (int i = 0; i < BATCH; i++) {
            int number = random.nextInt(views.size());
            int[] places = struck.get(number);
            int middle;
            if (places.length > 0 && random.nextInt(4) > 0) {
                middle = places[random.nextInt(places.length)];
            } else {
                do {
                    middle = random.nextInt(Sky.DOTS);
                } while (!Sky.SEEN[middle]);
            }
            int left = middle % Sky.SIDE - random.nextInt(PIECE);
            int top = middle / Sky.SIDE - random.nextInt(PIECE);
            int turn = random.nextInt(4);
            views.get(number).see(left, top, PIECE, turn, batch.seen, i * Network.SEEN * dots);
            views.get(number).came(left, top, PIECE, turn, batch.truth, batch.counts, i * Network.SAID * dots);
        }
        return batch;
    }

    /** The weights, and what the normalisation has seen. */
    private static List<Tensor> all(Network network) {
        var all = new ArrayList<>(network.parameters());
        all.addAll(network.buffers());
        return all;
    }

    private static float[][] blend(float[][] average, List<Tensor> weights, float keep) {
        var now = weights.stream().map(Tensor::toFloatArray).toArray(float[][]::new);
        if (average == null) {
            return now;
        }
        IntStream.range(0, now.length).parallel().forEach(i -> {
            for (int k = 0; k < now[i].length; k++) {
                average[i][k] = keep * average[i][k] + (1 - keep) * now[i][k];
            }
        });
        return average;
    }

    /** In half precision: half the size, and no visible difference. */
    private static void save(float[][] average, List<Tensor> weights, Path file) throws IOException {
        var values = average == null ? blend(null, weights, 0) : average; // all of them before the first new tensor, which may take over a buffer
        var state = new StateDict();
        for (int i = 0; i < weights.size(); i++) {
            state.put("weights." + i, Tensor.of(values[i].clone(), weights.get(i).shape().dims()).half());
        }
        state.save(file);
    }

    static void load(Network network, Path file) throws IOException {
        var state = StateDict.load(file);
        var weights = all(network);
        for (int i = 0; i < weights.size(); i++) {
            weights.get(i).copyFrom(state.tensor("weights." + i).toFloatArray());
        }
    }
}
