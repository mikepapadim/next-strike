package demo.strike;

import ai.beestream.jitnn.F;
import ai.beestream.jitnn.Tensor;
import ai.beestream.jitnn.nn.BatchNorm2d;
import ai.beestream.jitnn.nn.Conv2d;
import ai.beestream.jitnn.nn.Module;

/**
 * Sees the clouds of now and of half an hour ago, the lightning of the last hour, and where the sun stands. Says for every square how likely
 * lightning is in each ten minutes of the next hour, and in the whole hour. A U-Net in jitNN; it takes a piece of the Earth, or all of it.
 */
final class Network extends Module {

    static final int SEEN = 17; // maps that go in, see View
    static final int SAID = Sky.SLOTS + 1; // maps that come out: six times ten minutes, and the hour
    static final int STRIDE = 16; // both sides of a map have to be a multiple of it

    // tag::network[]
    private final Block in = child(new Block(SEEN, 32, 1, 10));
    private final Block to2 = child(new Block(32, 64, 2, 20));
    private final Block to4 = child(new Block(64, 128, 2, 30));
    private final Block to8 = child(new Block(128, 256, 2, 40));
    private final Block to16 = child(new Block(256, 256, 2, 50));
    private final Block from8 = child(new Block(512, 256, 1, 60));
    private final Block from4 = child(new Block(256 + 128, 128, 1, 70));
    private final Block from2 = child(new Block(128 + 64, 64, 1, 80));
    private final Block from1 = child(new Block(64 + 32, 32, 1, 90));
    private final Conv2d out = child(new Conv2d(32, SAID, 1, 1, 0, 100));

    /** @return not yet chances: a sigmoid makes them */
    @Override
    public Tensor forward(Tensor seen) {
        Tensor x1 = in.forward(seen); // squares of 8 km
        Tensor x2 = to2.forward(x1);
        Tensor x4 = to4.forward(x2);
        Tensor x8 = to8.forward(x4);
        Tensor y = to16.forward(x8); // squares of 130 km: the whole storm
        y = from8.forward(Tensor.cat(1, twice(y), x8));
        y = from4.forward(Tensor.cat(1, twice(y), x4));
        y = from2.forward(Tensor.cat(1, twice(y), x2));
        y = from1.forward(Tensor.cat(1, twice(y), x1));
        return out.forward(y);
    }
    // end::network[]

    private static Tensor twice(Tensor x) {
        return F.interpolate(x, 2 * x.dim(2), 2 * x.dim(3), false, false);
    }

    /** Two convolutions and a way around them. */
    private static final class Block extends Module {
        private final Conv2d one;
        private final BatchNorm2d first;
        private final Conv2d two;
        private final BatchNorm2d second;
        private final Conv2d around;

        Block(int in, int out, int stride, long seed) {
            one = child(new Conv2d(in, out, 3, stride, 1, seed));
            first = child(new BatchNorm2d(out));
            two = child(new Conv2d(out, out, 3, 1, 1, seed + 1));
            second = child(new BatchNorm2d(out));
            around = child(new Conv2d(in, out, 1, stride, 0, seed + 2));
        }

        @Override
        public Tensor forward(Tensor x) {
            Tensor y = second.forward(two.forward(first.forward(one.forward(x)).silu()));
            return y.add(around.forward(x)).silu();
        }
    }
}
