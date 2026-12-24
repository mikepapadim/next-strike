package demo.strike;

import java.util.stream.IntStream;

import uk.ac.manchester.tornado.api.GridScheduler;
import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.TaskGraph;
import uk.ac.manchester.tornado.api.TornadoExecutionPlan;
import uk.ac.manchester.tornado.api.WorkerGrid1D;
import uk.ac.manchester.tornado.api.enums.DataTransferMode;
import uk.ac.manchester.tornado.api.math.TornadoMath;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/** Where are the clouds going? Compares two pictures of the whole disk, half an hour apart, block by block. */
final class Winds implements AutoCloseable {

    static final int SIDE = Satellite.SIDE;
    static final int BLOCK = 12; // squares between two answers, about 100 km
    static final int ACROSS = SIDE / BLOCK;
    private static final int BLOCKS = ACROSS * ACROSS;
    private static final int FAR = 12; // squares in half an hour, which is a cloud at 190 km an hour
    private static final int WAYS = (2 * FAR + 1) * (2 * FAR + 1);
    private static final int TEAM = 64; // GPU threads for each block

    // tag::winds[]
    /** A TornadoVM kernel in plain Java. 64 GPU threads take a block of the Earth and try 625 ways to push the old clouds onto the new. */
    static void search(KernelContext gpu, FloatArray clouds, FloatArray ways, int side) {
        float[] least = gpu.allocateFloatLocalArray(TEAM);
        int[] best = gpu.allocateIntLocalArray(TEAM);
        int me = gpu.localIdx;
        int block = gpu.groupIdx;
        int x = block % ACROSS * BLOCK + BLOCK / 2;
        int y = block / ACROSS * BLOCK + BLOCK / 2;
        float smallest = 1e30f;
        int found = 0;
        float cloudy = 0f;
        for (int way = me; way < WAYS; way += TEAM) {
            int dx = way % (2 * FAR + 1) - FAR;
            int dy = way / (2 * FAR + 1) - FAR;
            float wrong = 0f;
            float cloud = 0f;
            for (int k = 0; k < 24 * 24; k++) {
                int toX = x - 12 + k % 24;
                int toY = y - 12 + k / 24;
                float now = look(clouds, 1, toX, toY, side);
                float before = look(clouds, 0, toX - dx, toY - dy, side);
                wrong += TornadoMath.abs(now - before);
                cloud += now;
            }
            wrong += (0.002f * cloud + 0.05f) * TornadoMath.sqrt((float) (dx * dx + dy * dy)); // if in doubt, not so fast
            if (wrong < smallest) {
                smallest = wrong;
                found = way;
            }
            cloudy = cloud;
        }
        least[me] = smallest;
        best[me] = found;
        for (int half = TEAM / 2; half > 0; half /= 2) { // a knockout tournament
            gpu.localBarrier();
            if (me < half && least[me + half] < least[me]) {
                least[me] = least[me + half];
                best[me] = best[me + half];
            }
        }
        if (me == 0) {
            int winner = best[0];
            ways.set(3 * block, (float) (winner % (2 * FAR + 1) - FAR));
            ways.set(3 * block + 1, (float) (winner / (2 * FAR + 1) - FAR));
            ways.set(3 * block + 2, cloudy);
        }
    }

    private static float look(FloatArray clouds, int picture, int x, int y, int side) {
        int inX = TornadoMath.min(TornadoMath.max(x, 0), side - 1);
        int inY = TornadoMath.min(TornadoMath.max(y, 0), side - 1);
        return clouds.get((picture * side + inY) * side + inX);
    }
    // end::winds[]

    private final FloatArray clouds = new FloatArray(2 * SIDE * SIDE);
    private final FloatArray ways = new FloatArray(3 * BLOCKS);
    private final TornadoExecutionPlan plan;
    private double gpuMillis = Double.MAX_VALUE;

    Winds() {
        var gpu = new KernelContext();
        var graph = new TaskGraph("winds").transferToDevice(DataTransferMode.EVERY_EXECUTION, clouds)
                .task("search", Winds::search, gpu, clouds, ways, SIDE).transferToHost(DataTransferMode.EVERY_EXECUTION, ways);
        var grid = new WorkerGrid1D(BLOCKS * TEAM);
        grid.setLocalWork(TEAM, 1, 1);
        plan = new TornadoExecutionPlan(graph.snapshot()).withGridScheduler(new GridScheduler("winds.search", grid));
    }

    /** @return for each block: squares to the right and down in half an hour */
    synchronized float[] find(byte[] before, byte[] now) {
        for (int i = 0; i < now.length; i++) {
            clouds.set(i, cloud(before[i]));
            clouds.set(now.length + i, cloud(now[i]));
        }
        long start = System.nanoTime();
        plan.execute();
        gpuMillis = Math.min(gpuMillis, (System.nanoTime() - start) / 1e6); // with the way to the GPU and back
        return calm(ways.toHeapArray());
    }

    /** The fastest so far, for two pictures. */
    double gpuMillis() {
        return gpuMillis;
    }

    /** 0 for warm ground, 1 for a cloud at 210 K. */
    private static float cloud(byte step) {
        return step == 0 ? 0 : (float) Math.clamp((275 - Satellite.kelvin(step & 255)) / 65, 0, 1.5);
    }

    /** Neighbours agree on a direction; those with more clouds have more to say. */
    private static float[] calm(float[] ways) {
        var result = new float[2 * BLOCKS];
        IntStream.range(0, BLOCKS).parallel().forEach(i -> {
            int x = i % ACROSS;
            int y = i / ACROSS;
            float right = 0;
            float down = 0;
            float all = 1e-3f;
            for (int v = Math.max(0, y - 5); v <= Math.min(ACROSS - 1, y + 5); v++) {
                for (int u = Math.max(0, x - 5); u <= Math.min(ACROSS - 1, x + 5); u++) {
                    int k = 3 * (v * ACROSS + u);
                    float weight = Math.min(ways[k + 2], 200) * (float) Math.exp(-((u - x) * (u - x) + (v - y) * (v - y)) / 4.0);
                    right += weight * ways[k];
                    down += weight * ways[k + 1];
                    all += weight;
                }
            }
            result[2 * i] = right / all;
            result[2 * i + 1] = down / all;
        });
        return result;
    }

    /** @param part 0 for right, 1 for down */
    static float at(float[] ways, int part, float x, float y) {
        float u = Math.clamp(x / BLOCK - 0.5f, 0, ACROSS - 1.001f);
        float v = Math.clamp(y / BLOCK - 0.5f, 0, ACROSS - 1.001f);
        int i = (int) v * ACROSS + (int) u;
        float a = u - (int) u;
        float b = v - (int) v;
        return (1 - b) * ((1 - a) * ways[2 * i + part] + a * ways[2 * i + 2 + part]) + b * ((1 - a) * ways[2 * (i + ACROSS) + part] + a * ways[2 * (i + ACROSS) + 2 + part]);
    }

    @Override
    public void close() throws Exception {
        plan.freeDeviceMemory();
        plan.close();
    }
}
