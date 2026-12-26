package llmnpc.brain;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

/** The brain's log lines ("[LLMNPC brain] exec: step start: ..."), to the game's console by default. */
public final class Log {
    private Log() {}

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    public static volatile Consumer<String> sink = System.out::println;
    public static volatile boolean quiet = false;

    public static void info(String area, String text) {
        if (!quiet) sink.accept("[LLMNPC brain] " + LocalTime.now().format(TIME) + " " + area + ": " + text);
    }

    public static void warn(String area, String text) {
        sink.accept("[LLMNPC brain] " + LocalTime.now().format(TIME) + " " + area + " WARNING: " + text);
    }

    public static void error(String area, String text) {
        sink.accept("[LLMNPC brain] " + LocalTime.now().format(TIME) + " " + area + " ERROR: " + text);
    }
}
