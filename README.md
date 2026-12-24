# Next Strike

**Work in progress.** So far this repository reads the data, and has a network and the rivals that it must beat. Whether it beats them is not known yet: the training data is still being downloaded. The page and the way to run it come after that.

The plan: the whole Earth as a satellite sees it right now. A neural network says where lightning will strike in the next hour. Real strikes land on top, and the page keeps score.

It is all Java, in one process: [TornadoVM](https://github.com/beehive-lab/TornadoVM) compiles Java for the GPU, the network is made and trained with [jitNN](https://github.com/beestream-ai/jitNN), and a [Quarkus](https://quarkus.io) server puts it on a page.

## The rule

The network has to beat four simple forecasts on weeks that it has never seen:

1. Lightning strikes again where it struck in the last hour.
2. The same, but the lightning moves with the clouds.
3. Lightning strikes where the clouds are coldest.
4. The second and the third together.

If it does not, this page will say so. The code sets every fifth week aside for this test, before any training.

## What works

- [`Satellite`](src/main/java/demo/strike/Satellite.java) reads the infrared picture of the whole disk from GOES-19, 5,424 x 5,424 dots every ten minutes, and knows which place on the Earth each dot is.
- [`Bucket`](src/main/java/demo/strike/Bucket.java) fetches only the pieces of a lightning file that say where the flashes are. The files cover 20 seconds each. In a summer hour they add up to about 165 MB, most of which is not needed here.
- [`Archive`](src/main/java/demo/strike/Archive.java) puts together scenes to learn from: the clouds at one time, the lightning of the hour before, and the lightning of the hour after.

- [`Winds`](src/main/java/demo/strike/Winds.java) is a TornadoVM kernel that sees where the clouds are going.
- [`Network`](src/main/java/demo/strike/Network.java) is a U-Net in jitNN with 5.2 million weights. On an RTX 4090 it looks at the whole disk, 1.8 million squares, in 0.2 to 0.4 seconds.
- [`Score`](src/main/java/demo/strike/Score.java) compares it with the [`Rivals`](src/main/java/demo/strike/Rivals.java), also for new lightning alone: places where nothing struck in the last hour.

A first check, on 19 June 2026 at 21:00 UTC: the satellite saw 273,115 flashes in two hours, about 38 a second. Of those within five minutes of the picture, 92% were on clouds colder than 250 K.

## Data and license

- The satellite: [NOAA GOES-19](https://registry.opendata.aws/noaa-goes/), open data, read without an account from NOAA's public copy at Google Cloud. NOAA does not endorse this project. **It is a demo, not a warning service.** When you hear thunder, go indoors.
- The code: [Apache License 2.0](LICENSE).
