# Next Strike

Where will lightning strike in the next hour? A neural network says it for a thunderstorm over Athens, on a globe with the clouds and the lightning that Europe's weather satellite saw from 36,000 km.

![A thunderstorm moves over Athens. Violet areas show where the network expects lightning, and sparks where it came](media/next-strike.gif)

[The same as a video](media/next-strike.mp4). It shows the evening of 4 November 2025, 300 times as fast. Violet is where the network expects lightning within the hour; the line is at 50%. The sparks are the lightning that came.

It is all Java, in one process:

- [jitNN](https://github.com/beestream-ai/jitNN) runs the network on the GPU, and trained it there too. One forecast for Greece and the countries around it takes 15 to 37 ms on an RTX 4090.
- The satellite sends a picture every ten minutes. A [TornadoVM](https://github.com/beehive-lab/TornadoVM) kernel finds out where the clouds went in between, in 5.6 ms. The network gets that as an input, and the page moves the clouds that way.
- A [Quarkus](https://quarkus.io) server puts it on the page.

The network learned from another satellite, over the Americas. Over Greece it still [beats the simple forecasts](#how-good-is-the-forecast).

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

You need Linux x86-64, an NVIDIA GPU and its driver, and the CUDA toolkit 12.6 or newer. JBang fetches the JDK; `./run.sh` needs JDK 25. TornadoVM comes from Maven Central; there is no SDK to install. The Metal driver for Apple silicon is included. Tested on a Mac with an M4 Pro, with JBang. The recording is part of the repository, so the page needs no internet.

The first `./run.sh` records a [Leyden AOT cache](https://openjdk.org/jeps/514); later runs start from it. `./run.sh --plain` starts without the cache.

## What is real, and what is not

- The clouds are the satellite's infrared pictures. What is cold is high, so the page lifts it up. The heights are exaggerated.
- Between two pictures the clouds are moved by what the kernel found. Clouds that grow or fade are blended.
- For lightning, the satellite's product says which area flashes lit in each five minutes. The yellow bars on the page are that area, within 15 km of Athens. **The single sparks are placed by chance** within the lit area, more of them where there were more flashes.
- The forecasts are computed when the program starts, one for every 15 minutes of the recording. The page always shows the newest one and never one from later. The network gets clouds that are ten minutes old, but lightning up to the minute; a live service would get both later.
- For Athens itself the network was not early that night. At 21:10 it said 9%, and ten minutes later lightning lit the first places within 15 km. It reached 69% at 21:55 and 96% at 22:10.

## How it works

- [`Network`](src/main/java/demo/strike/Network.java): a U-Net with 17 input maps, among them the clouds of now and of half an hour ago, the way they move, the lightning of the last hour, and the height of the sun. [`Forecast`](src/main/java/demo/strike/Forecast.java) runs it.
- [`Winds`](src/main/java/demo/strike/Winds.java): the kernel. 64 GPU threads take a block of the map and try 625 ways to push the old clouds onto the new ones. It does that for 12,769 blocks at once. **Show the code** on the page shows it and the network.
- [`Meteosat`](src/main/java/demo/strike/Meteosat.java) and [`Replay`](src/main/java/demo/strike/Replay.java) fetch a recording from EUMETSAT's public map service, without an account.
- [`app.js`](src/main/resources/META-INF/resources/app.js): the globe, in plain WebGL 2.

`./mvnw test` checks the kernel on made-up clouds that move by a known distance, and the network on the recording: its forecasts have to be better than "lightning strikes again there". The tests need the GPU.

## How good is the forecast?

It has to beat four simple forecasts:

1. Lightning strikes again where it struck in the last hour.
2. The same, but the lightning moves with the clouds.
3. Lightning strikes where the clouds are coldest.
4. The second and the third together.

Higher is better in both tables, and 1 is perfect. Skill is the Brier skill score against always saying the average; precision is the mean over all limits. New lightning is lightning in places with none within about 28 km in the last hour. It is rare and hard for everybody.

### Around Greece

The network has never learned from a European picture. This is how it did on 20 moments between July 2025 and November 2026, from Italy to Cyprus:

| | Skill, all lightning | Precision, all lightning | Precision, new lightning |
|---|---|---|---|
| Strikes again there | 0.468 | 0.636 | 0.038 |
| Moves with the clouds | 0.481 | 0.648 | 0.097 |
| Strikes where it is cold | 0.039 | 0.087 | 0.010 |
| Moves, and it is cold | 0.465 | 0.640 | 0.097 |
| **The network** | **0.568** | **0.765** | **0.200** |

There was lightning in 18 of the 20. Against the best simple forecast, which moves the lightning with the clouds, the network has the better skill in 17 of these 18, two of them by less than 0.01.

What to know about this test:

- It is small, and some of the moments are from the same day.
- The simple forecasts learned from 60 other European moments. The network did not; only its percentages were corrected with them, which hardly changes the skill.
- The public pictures of the European satellite are grey, without temperatures. [`Abroad`](src/main/java/demo/strike/Abroad.java) translates them with moments in which both satellites saw the same part of the Atlantic; half of the values are within 2 to 3 degrees.
- The European lightning product has no single flashes. For the network they are placed by chance within the lit area, as many as the American satellite would count. A square of about 8 km counts as struck if lightning lit any of it.

### Over the Americas

The network learned from 190 scenes of the American satellite GOES-19, because its archive has each single flash. This is how it did on 63 scenes from 47 days that it had not seen:

| | Skill, all lightning | Precision, all lightning | Precision, new lightning |
|---|---|---|---|
| Strikes again there | 0.368 | 0.515 | 0.038 |
| Moves with the clouds | 0.360 | 0.502 | 0.045 |
| Strikes where it is cold | 0.073 | 0.129 | 0.007 |
| Moves, and it is cold | 0.355 | 0.514 | 0.050 |
| **The network** | **0.507** | **0.696** | **0.198** |

Here a forecast counts as right if lightning strikes within about 12 km in the next hour. Scene by scene, against the fourth simple forecast, the network has the better skill in 62 of 63, and the better precision for new lightning in all of them. In the one that it loses, the satellite's file had only 3% of the picture. Some scenes are from the same day.

The code sets every fifth week aside for these tests, before any training. [`Network`](src/main/java/demo/strike/Network.java) is the network, [`Rivals`](src/main/java/demo/strike/Rivals.java) are the simple forecasts, and [`Score`](src/main/java/demo/strike/Score.java) compares them.

## Data and license

- Clouds and lightning over Europe and Africa: contains modified EUMETSAT Meteosat data 2026, from [EUMETView](https://view.eumetsat.int), under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) as Core Data in [EUMETSAT's data policy](https://www-cdn.eumetsat.int/files/2026-01/45173%20-%20Data_Policy.pdf). Changes: colours turned to numbers, greys to temperatures, cut to size, compressed.
- Training data: [NOAA GOES-19](https://registry.opendata.aws/noaa-goes/), open data, read from NOAA's public copy at Google Cloud.
- Coastlines and borders: [Natural Earth](https://www.naturalearthdata.com), public domain.
- The code: [Apache License 2.0](LICENSE).

Neither EUMETSAT nor NOAA endorses this project. **It is a demo, not a warning service.** When you hear thunder, go indoors.
