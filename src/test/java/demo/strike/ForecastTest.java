package demo.strike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;

import org.junit.jupiter.api.Test;

/** Needs a GPU. */
class ForecastTest {

    private static Archive.Scene scene(int number) throws Exception {
        return Archive.read(new ByteArrayInputStream(Replay.resource("scene-%02d".formatted(number))));
    }

    /** The recording has a scene every 15 minutes, and each knows the lightning of the hour before. So the scene of an hour later has the truth. */
    @Test
    void theNetworkKnowsTheNextHourOfTheRecording() throws Exception {
        var network = new Score("the network");
        var again = new Score("strikes again there");
        try (var winds = new Winds(); var forecast = Forecast.trained()) {
            for (int number = 0; number <= 8; number++) {
                var scene = scene(number);
                boolean[] struck = Sky.near(scene(number + 4), -3600, 1);
                boolean[] before = Sky.near(scene, -3600, 1);
                float[] said = forecast.look(new View(scene, winds.find(scene.before(), scene.heat())), Abroad.LEFT, Abroad.TOP, Abroad.PIECE);
                var where = new boolean[Sky.DOTS];
                var chance = new float[Sky.DOTS];
                var same = new float[Sky.DOTS];
                for (int k = 0; k < Abroad.PIECE * Abroad.PIECE; k++) {
                    int i = (Abroad.TOP + k / Abroad.PIECE) * Sky.SIDE + Abroad.LEFT + k % Abroad.PIECE;
                    where[i] = scene.heat()[i] != 0;
                    chance[i] = Abroad.chance(said[Sky.SLOTS * Abroad.PIECE * Abroad.PIECE + k]);
                    same[i] = before[i] ? 0.6f : 0;
                }
                network.add(chance, struck, where);
                again.add(same, struck, where);
            }
        }
        System.out.printf("skill %.3f, of the same place again %.3f%n", network.skill(), again.skill());
        assertTrue(network.skill() > 0.5, "skill " + network.skill());
        assertTrue(network.skill() > again.skill() + 0.1, "against " + again.skill());
    }

    @Test
    void placesAndSquaresFitTogether() {
        int athens = Satellite.square(Replay.ATHENS_NORTH, Replay.ATHENS_EAST - Abroad.TURN);
        double[] place = Satellite.place(athens);
        assertEquals(Replay.ATHENS_NORTH, place[0], 0.08);
        assertEquals(Replay.ATHENS_EAST, place[1] + Abroad.TURN, 0.08);
    }
}
