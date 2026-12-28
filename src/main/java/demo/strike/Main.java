package demo.strike;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.annotations.QuarkusMain;

@QuarkusMain
public class Main {

    public static void main(String[] args) {
        // with the drivers for CUDA and Metal side by side, TornadoVM would ask for CUDA, also on a Mac
        if (System.getProperty("os.name").startsWith("Mac") && System.getProperty("tornado.metal.priority") == null) {
            System.setProperty("tornado.metal.priority", "100");
        }
        System.setProperty("tornado.device.memory", System.getenv().getOrDefault("GPU_MEMORY", "3GB"));
        Quarkus.run(args);
    }
}
