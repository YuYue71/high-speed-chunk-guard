package tw.yuyue.chunkguard;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.fabricmc.loader.api.FabricLoader;

/**
 * The settings, read from config/high-speed-chunk-guard.yml; the defaults with their explanations are written there
 * when the file is missing. Only flat "key: value" lines are read (comments with #, quotes allowed), which is all
 * this file needs, so no YAML library has to be bundled: a nested or list value is reported as a problem.
 * A key that is missing or does not parse keeps its default, so a typo never turns the guard into something else.
 * Depends on: Fabric Loader (the config folder). Read and written on the server thread only.
 */
public final class GuardConfig {
    public static final String FILE = "high-speed-chunk-guard.yml";

    private static final boolean ENABLED = true;
    // 200, not 300 (user decision 2026-12-30): parks before the climb to 300 b/s generates terrain at full speed.
    private static final double START_SPEED = 200.0;
    private static final double RESUME_SPEED = 67.0;
    private static final boolean CEILING_DIMENSIONS = false;
    private static final boolean EXEMPT_OPS = false;
    private static final boolean LOG = true;
    // 0 by default (user decision 2026-12-31): a server opens faster flight to clients only when its admin says so.
    private static final double CLIENT_SPEED_LIMIT = 0.0;

    public static boolean enabled = ENABLED;
    /** Blocks per second above which a gliding player is parked. */
    public static double startSpeed = START_SPEED;
    /** Blocks per second below which a parked player is resumed; always below startSpeed. */
    public static double resumeSpeed = RESUME_SPEED;
    public static boolean ceilingDimensions = CEILING_DIMENSIONS;
    public static boolean exemptOps = EXEMPT_OPS;
    public static boolean log = LOG;
    /** Blocks per second SpeedGrant tells listening clients they may glide at: 0 tells nothing, below 0 no limit. */
    public static double clientSpeedLimit = CLIENT_SPEED_LIMIT;

    private static final String DEFAULT_FILE = """
            # High Speed Chunk Guard
            # While a player glides faster than start-speed, the server stops moving them along with their client:
            # their body waits where it was, so no chunks load or generate along their path, while they keep flying on
            # their own screen (they see no new terrain meanwhile). Other players see them where they fly, and a
            # spectator looking through their eyes or a player riding them flies along.
            # When they slow below resume-speed, land, run out of elytra or leave the game, the body moves to where the
            # client is, onto the surface if that spot is inside terrain, and chunks load there again.
            # The server takes the client's word for where it ended up, so use this only on a server that already
            # trusts players' movement (for example Carpet's antiCheatDisabled).
            # Speeds are in blocks per second; one block is one meter. Reload with /chunkguard reload.

            # Turn the guard on or off.
            enabled: true

            # Speed in blocks per second above which a gliding player is parked.
            start-speed: 200

            # Speed in blocks per second below which a parked player is moved to where they are.
            # Must be lower than start-speed.
            resume-speed: 67

            # Also park players in dimensions with a ceiling (the Nether). Off by default: under the roof a player
            # flies through terrain they cannot see, and the free spot found at the end may be a closed cave.
            ceiling-dimensions: false

            # Never park operators (permission level 2 and up).
            exempt-ops: false

            # Write each park and resume to the server log.
            log: true

            # Tell players' client mods how fast they may glide here, in blocks per second, so they can pass their
            # own multiplayer limit (Origo 4.2.0 and later keeps under Mach 1, 314 b/s, unless the server says more).
            # It only holds where players are parked (not for exempt operators, not under ceilings unless
            # ceiling-dimensions is on). Keep start-speed under about 340, where vanilla pulls fast players back.
            # 0 tells nothing (the default), -1 means no limit. Only for servers that trust players' movement.
            client-speed-limit: 0
            """;

    private GuardConfig() {}

    /**
     * Reads the file, writing the defaults first when it is missing, and applies every value that parses; the
     * rest keep their defaults. Returns the problems found, one line each, empty when all is well.
     */
    public static List<String> load() {
        List<String> problems = new ArrayList<>();
        Path path = FabricLoader.getInstance().getConfigDir().resolve(FILE);
        List<String> lines;
        try {
            if (Files.notExists(path)) {
                Files.createDirectories(path.getParent());
                Files.writeString(path, DEFAULT_FILE, StandardCharsets.UTF_8);
            }
            lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            problems.add("cannot read " + path + " (" + e.getMessage() + "), using the defaults");
            lines = List.of();
        }
        boolean on = ENABLED, ceiling = CEILING_DIMENSIONS, ops = EXEMPT_OPS, logging = LOG;
        double start = START_SPEED, resume = RESUME_SPEED, grant = CLIENT_SPEED_LIMIT;
        int number = 0;
        for (String raw : lines) {
            number++;
            String line = stripComment(raw).strip();
            if (line.isEmpty()) continue;
            int colon = line.indexOf(':');
            if (colon <= 0 || Character.isWhitespace(raw.charAt(0))) {
                problems.add("line " + number + " is not a flat \"key: value\" line: " + raw.strip());
                continue;
            }
            String key = line.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            String value = unquote(line.substring(colon + 1).strip());
            try {
                switch (key) {
                    case "enabled" -> on = bool(value);
                    case "start-speed" -> start = speed(value);
                    case "resume-speed" -> resume = speed(value);
                    case "ceiling-dimensions" -> ceiling = bool(value);
                    case "exempt-ops" -> ops = bool(value);
                    case "log" -> logging = bool(value);
                    case "client-speed-limit" -> grant = grant(value);
                    default -> problems.add("line " + number + ": unknown key " + key);
                }
            } catch (IllegalArgumentException e) {
                problems.add("line " + number + ": " + key + " " + e.getMessage() + ", keeping the default");
            }
        }
        if (resume >= start) {
            problems.add("resume-speed " + fmt(resume) + " is not below start-speed " + fmt(start)
                    + ", using " + fmt(start * 0.8));
            resume = start * 0.8;
        }
        enabled = on;
        startSpeed = start;
        resumeSpeed = resume;
        ceilingDimensions = ceiling;
        exemptOps = ops;
        log = logging;
        clientSpeedLimit = grant;
        return problems;
    }

    /** One line with the values in use, for /chunkguard. */
    public static String summary() {
        return (enabled ? "on" : "off") + ", park above " + fmt(startSpeed) + " b/s, resume below "
                + fmt(resumeSpeed) + " b/s" + (ceilingDimensions ? ", also under ceilings" : "")
                + (exemptOps ? ", operators exempt" : "")
                + (clientSpeedLimit == 0 ? "" : clientSpeedLimit < 0 ? ", clients may glide at any speed"
                        : ", clients may glide at " + fmt(clientSpeedLimit) + " b/s");
    }

    static String fmt(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : String.format(Locale.ROOT, "%.1f", value);
    }

    /** The line without a # comment; a # inside quotes stays. */
    private static String stripComment(String line) {
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '#') {
                return line.substring(0, i);
            }
        }
        return line;
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && (value.charAt(0) == '"' || value.charAt(0) == '\'')
                && value.charAt(value.length() - 1) == value.charAt(0)) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    private static boolean bool(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "true", "yes", "on" -> true;
            case "false", "no", "off" -> false;
            default -> throw new IllegalArgumentException("must be true or false, not \"" + value + "\"");
        };
    }

    /** client-speed-limit: -1 for no limit, 0 for none, or a speed above 0 in blocks per second. */
    private static double grant(String value) {
        double v;
        try {
            v = Double.parseDouble(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("must be a number, not \"" + value + "\"");
        }
        if (v == -1 || v == 0) return v;
        if (!(v > 0) || Double.isInfinite(v)) throw new IllegalArgumentException("must be -1, 0 or above 0, not " + value);
        return v;
    }

    private static double speed(String value) {
        double v;
        try {
            v = Double.parseDouble(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("must be a number, not \"" + value + "\"");
        }
        if (!(v > 0) || Double.isInfinite(v)) throw new IllegalArgumentException("must be above 0, not " + value);
        return v;
    }
}
