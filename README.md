# Next Strike

A thunderstorm over Athens, as Europe's weather satellite saw it from 36,000 km: the clouds of half the globe, and every place that lightning lit.

![From the whole disk of the Earth down to a thunderstorm over Athens](media/next-strike.gif)

[The same as a video](media/next-strike.mp4). It shows three hours of the night from 4 to 5 November 2025, 300 times as fast.

It is all Java, in one process. The satellite sends a picture every ten minutes; a [TornadoVM](https://github.com/beehive-lab/TornadoVM) kernel finds out on the GPU where the clouds went in between, and the page moves them that way. A [Quarkus](https://quarkus.io) server puts it on the page.

**Work in progress.** The goal is a forecast: a neural network, made and trained with [jitNN](https://github.com/beestream-ai/jitNN), that says where lightning will strike in the next hour. It is trained and beats simple forecasts [over the Americas](#the-forecast-so-far). It has not been tested over Athens yet, so neither the page nor the film shows a forecast.

## Run it

With [JBang](https://www.jbang.dev), without cloning anything:

```bash
jbang strike@mikepapadim/next-strike
```

Or from a clone, which builds the demo and starts faster from the second time on:

```bash
git clone https://github.com/mikepapadim/next-strike && cd next-strike
./run.sh
```

Then open http://localhost:8100. Drag to turn the Earth, scroll to come closer, space to pause.

You need Linux x86-64, an NVIDIA GPU and its driver, and the CUDA toolkit 12.6 or newer. JBang fetches the JDK; `./run.sh` needs JDK 25. TornadoVM comes from Maven Central; there is no SDK to install. The Metal driver for Apple silicon is included, but nobody has tried it on a Mac yet. The recording is part of the repository, so the page needs no internet.

The first `./run.sh` records a [Leyden AOT cache](https://openjdk.org/jeps/514); later runs start from it. `./run.sh --plain` starts without the cache.

## What is real, and what is not

- The clouds are the satellite's infrared pictures. What is cold is high, so the page lifts it up. The heights are exaggerated.
- Between two pictures the clouds are moved by what the kernel found. Clouds that grow or fade are blended.
- For lightning, the satellite's product says which area flashes lit in each five minutes. The number on the page is that area, within 100 km of Athens. **The single sparks are placed by chance** within the lit area, more of them where there were more flashes.

## How it works

- [`Winds`](src/main/java/demo/strike/Winds.java): the kernel. 64 GPU threads take a block of the map and try 625 ways to push the old clouds onto the new ones. It does that for 12,769 blocks at once. **Show the code** on the page shows it.
- [`Meteosat`](src/main/java/demo/strike/Meteosat.java) and [`Replay`](src/main/java/demo/strike/Replay.java) fetch a recording from EUMETSAT's public map service, without an account.
- [`app.js`](src/main/resources/META-INF/resources/app.js): the globe, in plain WebGL 2.

`./mvnw test` checks the kernel on made-up clouds that move by a known distance. It needs the GPU.

## The forecast, so far

The network learns from the American satellite GOES-19, because its archive has each single flash. GOES-19 does not see Greece, so whether what it learns there also works over Athens has to be tested on its own.

It has to beat four simple forecasts on weeks that it has never seen:

1. Lightning strikes again where it struck in the last hour.
2. The same, but the lightning moves with the clouds.
3. Lightning strikes where the clouds are coldest.
4. The second and the third together.

It beats them. It learned from 190 scenes, and this is how it did on 63 scenes from 47 days that it had not seen:

| | Skill, all lightning | Precision, all lightning | Precision, new lightning |
|---|---|---|---|
| Strikes again there | 0.368 | 0.515 | 0.038 |
| Moves with the clouds | 0.360 | 0.502 | 0.045 |
| Strikes where it is cold | 0.073 | 0.129 | 0.007 |
| Moves, and it is cold | 0.355 | 0.514 | 0.050 |
| **The network** | **0.507** | **0.696** | **0.198** |

Higher is better, and 1 is perfect. Skill is the Brier skill score against always saying the average; precision is the mean over all limits. A forecast counts as right if lightning strikes within about 12 km in the next hour. New lightning is lightning in places with none within about 28 km in the last hour; it is rare, 0.3% of all places, and hard for everybody. The simple forecasts have the setting that is best for them.

Scene by scene, against the fourth simple forecast, the network has the better skill in 62 of 63, and the better precision for new lightning in all of them. In the one that it loses, the satellite's file had only 3% of the picture. Some scenes are from the same day, and all are from the Americas. A test over Athens comes next.

The code sets every fifth week aside for this test, before any training. [`Network`](src/main/java/demo/strike/Network.java) is the network, [`Rivals`](src/main/java/demo/strike/Rivals.java) are the simple forecasts, and [`Score`](src/main/java/demo/strike/Score.java) compares them.

## Data and license

- Clouds and lightning over Europe and Africa: contains modified EUMETSAT Meteosat data 2026, from [EUMETView](https://view.eumetsat.int), under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) as Core Data in [EUMETSAT's data policy](https://www-cdn.eumetsat.int/files/2026-01/45173%20-%20Data_Policy.pdf). Changes: colours turned to numbers, cut to size, compressed.
- Training data: [NOAA GOES-19](https://registry.opendata.aws/noaa-goes/), open data, read from NOAA's public copy at Google Cloud.
- Coastlines and borders: [Natural Earth](https://www.naturalearthdata.com), public domain.
- The code: [Apache License 2.0](LICENSE).

Neither EUMETSAT nor NOAA endorses this project. **It is a demo, not a warning service.** When you hear thunder, go indoors.
