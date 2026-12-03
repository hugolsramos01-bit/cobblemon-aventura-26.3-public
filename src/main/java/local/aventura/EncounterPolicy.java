package local.aventura;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;

/** Server policy; existing countdowns retain the duration originally assigned. */
public record EncounterPolicy(long cooldownOnlineSeconds, boolean allowAbandon,
                              boolean countAfkTime, long afkTimeoutSeconds, boolean protectOfferingVases) {
    public EncounterPolicy {
        if (cooldownOnlineSeconds < 0 || cooldownOnlineSeconds > 315360000L)
            throw new IllegalArgumentException("cooldownOnlineSeconds must be between 0 and 315360000");
        if (afkTimeoutSeconds < 1 || afkTimeoutSeconds > 86400)
            throw new IllegalArgumentException("afkTimeoutSeconds must be between 1 and 86400");
    }

    public static EncounterPolicy load(Path path) throws IOException {
        if (!Files.exists(path)) {
            Files.createDirectories(path.toAbsolutePath().getParent());
            Files.writeString(path, "{\n  \"cooldownOnlineSeconds\": 86400,\n  \"allowAbandon\": true,\n  \"countAfkTime\": true,\n  \"afkTimeoutSeconds\": 300,\n  \"protectOfferingVases\": true\n}\n",
                    StandardOpenOption.CREATE_NEW);
        }
        try {
            var value = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            if (!Set.of("cooldownOnlineSeconds", "allowAbandon", "countAfkTime", "afkTimeoutSeconds", "protectOfferingVases").containsAll(value.keySet()))
                throw new IllegalArgumentException("Unknown encounter policy option");
            long seconds = 86400;
            if (value.has("cooldownOnlineSeconds")) {
                var number = value.getAsJsonPrimitive("cooldownOnlineSeconds");
                if (!number.isNumber()) throw new IllegalArgumentException("Cooldown must be an integer number");
                seconds = number.getAsBigDecimal().longValueExact();
            }
            boolean abandon = true;
            if (value.has("allowAbandon")) {
                var flag = value.getAsJsonPrimitive("allowAbandon");
                if (!flag.isBoolean()) throw new IllegalArgumentException("allowAbandon must be boolean");
                abandon = flag.getAsBoolean();
            }
            boolean countAfk = true;
            if (value.has("countAfkTime")) {
                var flag = value.getAsJsonPrimitive("countAfkTime");
                if (!flag.isBoolean()) throw new IllegalArgumentException("countAfkTime must be boolean");
                countAfk = flag.getAsBoolean();
            }
            long timeout = 300;
            if (value.has("afkTimeoutSeconds")) {
                var number = value.getAsJsonPrimitive("afkTimeoutSeconds");
                if (!number.isNumber()) throw new IllegalArgumentException("afkTimeoutSeconds must be an integer number");
                timeout = number.getAsBigDecimal().longValueExact();
            }
            boolean protect = true;
            if (value.has("protectOfferingVases")) {
                var flag = value.getAsJsonPrimitive("protectOfferingVases");
                if (!flag.isBoolean()) throw new IllegalArgumentException("protectOfferingVases must be boolean");
                protect = flag.getAsBoolean();
            }
            return new EncounterPolicy(seconds, abandon, countAfk, timeout, protect);
        } catch (RuntimeException ex) {
            throw new IOException("Invalid encounter policy: " + path, ex);
        }
    }

    public long cooldownMillis() { return Math.multiplyExact(cooldownOnlineSeconds, 1000L); }
}
