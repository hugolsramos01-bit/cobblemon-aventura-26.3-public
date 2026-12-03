package local.aventura;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Three-JVM regression checks with a deterministic online-session clock. */
final class EncounterLifecycleProbe {
    private static final long DAY = 86_400_000L;
    private static final UUID ALTAR = new UUID(1, 1), OWNER = new UUID(1, 2), OTHER = new UUID(1, 3);
    private static final UUID OLD_POKEMON = new UUID(1, 4), OLD_ENTITY = new UUID(1, 5);
    private static final UUID NEW_POKEMON = new UUID(1, 6), NEW_ENTITY = new UUID(1, 7);

    static void run(String stage, Path file) throws IOException {
        EncounterStore store = new EncounterStore(file, DAY);
        switch (stage) {
            case "write" -> {
                AfkClockProbe.run(file.resolveSibling("afk-clock"));
                check(store.begin(encounter(OWNER, OLD_POKEMON, OLD_ENTITY)), "Initial begin failed");
                check(store.abandon(OTHER) == null, "Another player abandoned the encounter");
                check(store.abandon(OWNER) != null, "Owner could not abandon");
                check(store.canBegin(new UUID(2, 1), OWNER), "Abandonment left player globally locked");
                check(!store.canBegin(ALTAR, OWNER), "Abandonment bypassed altar cooldown");
                check(store.canBegin(ALTAR, OTHER), "Offline owner globally blocked the shared altar");
                check(store.isRetired(OLD_POKEMON, OLD_ENTITY), "Unloaded target lost its tombstone");
                OnlineEncounterClock clock = new OnlineEncounterClock(store);
                clock.join(OWNER, 0);
                clock.sample(List.of(OWNER), DAY / 2 * 1_000_000L);
                clock.leave(OWNER, DAY / 2 * 1_000_000L);
                clock.sample(List.of(), DAY * 100 * 1_000_000L);
                clock.sample(List.of(OWNER), DAY * 101 * 1_000_000L);
                check(store.remainingMillis(ALTAR, OWNER) == DAY / 2, "Offline time reduced cooldown");
                store.checkpoint();
            }
            case "reopen" -> {
                check(store.remainingMillis(ALTAR, OWNER) == DAY / 2, "Restart changed online countdown");
                check(store.isRetired(OLD_POKEMON, OLD_ENTITY), "Restart lost unloaded target cleanup");
                check(store.begin(encounter(OTHER, UUID.randomUUID(), UUID.randomUUID())), "Other player cannot use released altar");
                var other = store.activeFor(OTHER);
                store.resolve(other.pokemon(), EncounterStore.State.CAPTURED, OTHER);
                OnlineEncounterClock clock = new OnlineEncounterClock(store);
                clock.join(OWNER, 0);
                clock.sample(List.of(OWNER), DAY / 2 * 1_000_000L);
                check(store.canBegin(ALTAR, OWNER), "Exact online duration did not unlock altar");
                check(store.remainingMillis(ALTAR, OTHER) == DAY, "One player's session advanced another player's clock");
                check(store.begin(encounter(OWNER, NEW_POKEMON, NEW_ENTITY)), "Could not retry after cooldown");
                check(store.isRetired(OLD_POKEMON, OLD_ENTITY), "Replacing latest encounter erased tombstone");
                Path backup = file.resolveSibling("lifecycle-backup.json");
                Files.move(file, backup);
                Files.createDirectory(file);
                Files.writeString(file.resolve("prevent-replacement"), "test fixture");
                boolean failed = false;
                try { store.abandon(OWNER); } catch (IOException expected) { failed = true; }
                check(failed && store.activeFor(OWNER) != null && !store.isRetired(NEW_POKEMON, NEW_ENTITY),
                        "Failed write unlocked/discarded the active encounter");
                Files.delete(file.resolve("prevent-replacement"));
                Files.delete(file);
                Files.move(backup, file);
            }
            case "closed" -> {
                check(store.activeFor(OWNER) != null, "Failed abandonment changed persisted active entry");
                check(store.abandon(OWNER) != null && store.isRetired(NEW_POKEMON, NEW_ENTITY), "Retry abandonment failed");
                check(store.isRetired(OLD_POKEMON, OLD_ENTITY), "Older abandoned target resurrected");
                var captured = new EncounterStore.Encounter(ALTAR, OWNER, OLD_POKEMON, OLD_ENTITY,
                        "minecraft:overworld", 1, EncounterStore.State.CAPTURED, OTHER);
                Path legacy = file.resolveSibling("legacy-lifecycle.json");
                Files.writeString(legacy, new Gson().toJson(Map.of("schema", 1, "encounters", List.of(captured))));
                EncounterStore migrated = new EncounterStore(legacy, DAY);
                check(Files.exists(legacy.resolveSibling(legacy.getFileName() + ".schema1.bak")),
                        "Schema migration lost its rollback backup");
                check(migrated.remainingMillis(ALTAR, OWNER) == DAY && migrated.remainingMillis(ALTAR, OTHER) == DAY,
                        "Legacy invoker/captor cooldown migration failed");
                migrated.advanceOnline(OWNER, 1234);
                migrated.checkpoint();
                check(new EncounterStore(legacy, DAY).remainingMillis(ALTAR, OWNER) == DAY - 1234,
                        "Migration restarted an already-persisted countdown");
                Path config = file.resolveSibling("policy.json");
                check(EncounterPolicy.load(config).cooldownOnlineSeconds() == 86400, "Default policy differs from 24 hours");
                Files.writeString(config, "{\"misspelledCooldown\":1}");
                boolean invalid = false;
                try { EncounterPolicy.load(config); } catch (IOException expected) { invalid = true; }
                check(invalid, "Invalid policy silently disabled cooldown");
                Path corrupt = file.resolveSibling("missing-retirement.json");
                var abandoned = new EncounterStore.Encounter(ALTAR, OWNER, NEW_POKEMON, NEW_ENTITY,
                        "minecraft:overworld", 1, EncounterStore.State.ABANDONED, null);
                Files.writeString(corrupt, new Gson().toJson(Map.of("schema", 2, "encounters", List.of(abandoned),
                        "cooldowns", List.of(), "retiredTargets", List.of())));
                boolean rejected = false;
                try { new EncounterStore(corrupt, DAY); } catch (IOException expected) { rejected = true; }
                check(rejected, "Corrupt ledger resurrected an abandoned target without its tombstone");
            }
            default -> throw new IllegalArgumentException(stage);
        }
        System.out.println("[Encounter lifecycle probe] " + stage + " passed");
    }

    private static EncounterStore.Encounter encounter(UUID owner, UUID pokemon, UUID entity) {
        return new EncounterStore.Encounter(ALTAR, owner, pokemon, entity, "minecraft:overworld", 1, EncounterStore.State.ACTIVE, null);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
