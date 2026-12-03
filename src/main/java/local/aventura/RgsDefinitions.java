package local.aventura;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/** Versioned server contract generated from the reviewed RGS source manifest. */
public final class RgsDefinitions {
    public record Challenge(BlockPos trigger, Identifier block, String trainer, BlockPos spawn,
                            Identifier gem, boolean hideParticles) {}
    public record Lift(BlockPos trigger, Identifier block, Vec3 destination) {}
    public record Arena(String key, String template, BlockPos origin, Challenge initial,
                        Challenge rematch, Lift lift) {}

    public static Map<String, Arena> load() {
        try (var input = RgsDefinitions.class.getResourceAsStream("/data/aventura/rgs/arenas-v1.json")) {
            if (input == null) throw new IllegalStateException("RGS arena contract is missing");
            var root = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            if (root.get("schema").getAsInt() != 1) throw new IllegalArgumentException("Unsupported RGS contract");
            Map<String, Arena> arenas = new LinkedHashMap<>();
            for (var item : root.getAsJsonArray("arenas")) {
                var a = item.getAsJsonObject();
                String key = a.get("key").getAsString();
                if (!key.matches("(?:league\\.)?[a-z_]+")) throw new IllegalArgumentException("Invalid arena key");
                Lift lift = null;
                if (!a.get("elevator").isJsonNull()) {
                    var v = a.getAsJsonObject("elevator");
                    var p = v.getAsJsonArray("destination");
                    lift = new Lift(pos(v.getAsJsonArray("trigger")), Identifier.parse(v.get("block").getAsString()),
                            new Vec3(p.get(0).getAsDouble(), p.get(1).getAsDouble(), p.get(2).getAsDouble()));
                }
                var arena = new Arena(key, a.get("template").getAsString(), pos(a.getAsJsonArray("origin")),
                        challenge(a.getAsJsonObject("initial")), challenge(a.getAsJsonObject("rematch")), lift);
                if (arenas.putIfAbsent(key, arena) != null) throw new IllegalArgumentException("Duplicate arena " + key);
            }
            if (arenas.size() != 13) throw new IllegalArgumentException("Expected thirteen RGS arenas");
            return Map.copyOf(arenas);
        } catch (Exception ex) { throw new IllegalStateException("Could not load RGS arena contract", ex); }
    }

    private static Challenge challenge(JsonObject c) {
        String trainer = c.get("trainer").getAsString();
        if (!trainer.matches("[a-z0-9_]+")) throw new IllegalArgumentException("Invalid RCT trainer ID");
        return new Challenge(pos(c.getAsJsonArray("trigger")), Identifier.parse(c.get("block").getAsString()),
                trainer, pos(c.getAsJsonArray("spawn")), c.get("gem").isJsonNull() ? null :
                Identifier.parse(c.get("gem").getAsString()), c.get("hideParticles").getAsBoolean());
    }

    private static BlockPos pos(JsonArray p) {
        if (p.size() != 3) throw new IllegalArgumentException("Invalid RGS coordinate");
        return new BlockPos(p.get(0).getAsInt(), p.get(1).getAsInt(), p.get(2).getAsInt());
    }

    private RgsDefinitions() {}
}
