package local.aventura;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Each stage is launched in a fresh JVM; no Minecraft server or static cache. */
public final class PersistenceProbe {
    private static final UUID ALTAR = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID POKEMON = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final UUID ENTITY = UUID.fromString("00000000-0000-0000-0000-000000000004");
    private static final UUID CAPTOR = UUID.fromString("00000000-0000-0000-0000-000000000005");

    public static void main(String[] args) throws IOException {
        Path file = Path.of(args[1]).resolve("encounters-v1.json");
        EncounterStore store = new EncounterStore(file);
        switch (args[0]) {
            case "write" -> {
                check(store.canBegin(ALTAR, OWNER), "Fresh ledger is blocked");
                check(store.begin(new EncounterStore.Encounter(ALTAR, OWNER, POKEMON, ENTITY,
                        "minecraft:the_nether", 123456, EncounterStore.State.ACTIVE, null)), "Begin failed");
                check(!store.canBegin(ALTAR, UUID.randomUUID()), "Another owner bypassed the active altar");
                check(!store.canBegin(UUID.randomUUID(), OWNER), "Owner bypassed their active encounter");
                check(!store.begin(new EncounterStore.Encounter(ALTAR, OWNER, UUID.randomUUID(), UUID.randomUUID(),
                        "minecraft:overworld", 123457, EncounterStore.State.ACTIVE, null)), "Duplicate begin succeeded");
            }
            case "reopen" -> {
                var e = store.get(ALTAR);
                check(e != null && e.state() == EncounterStore.State.ACTIVE && e.owner().equals(OWNER)
                        && e.pokemon().equals(POKEMON) && e.entity().equals(ENTITY)
                        && e.dimension().equals("minecraft:the_nether"), "New JVM lost active encounter identity");
                check(!store.canBegin(ALTAR, CAPTOR), "Restart unlocked an absent target");
                check(!store.resolve(UUID.randomUUID(), EncounterStore.State.CAPTURED, CAPTOR), "Unrelated capture resolved target");
                check(store.resolve(POKEMON, EncounterStore.State.CAPTURED, CAPTOR), "Capture did not resolve");
                check(!store.resolve(POKEMON, EncounterStore.State.DEFEATED, null), "Duplicate event rewrote terminal result");
            }
            case "closed" -> {
                var e = store.get(ALTAR);
                check(e != null && e.state() == EncounterStore.State.CAPTURED && e.resolvedBy().equals(CAPTOR),
                        "New JVM lost resolved outcome/captor");
                check(store.canBegin(ALTAR, OWNER), "Terminal encounter still blocks future rituals");
                Path bad = file.resolveSibling("invalid.json");
                String corrupt = "{\"schema\":99,\"encounters\":[]}";
                Files.writeString(bad, corrupt);
                boolean rejected = false;
                try { new EncounterStore(bad); } catch (IOException expected) { rejected = true; }
                check(rejected && Files.readString(bad).equals(corrupt), "Invalid ledger silently reset/changed");
                Path blockedParent = file.resolveSibling("not-a-directory");
                Files.writeString(blockedParent, "block writing");
                EncounterStore unwritable = new EncounterStore(blockedParent.resolve("encounters.json"));
                rejected = false;
                try { unwritable.begin(new EncounterStore.Encounter(ALTAR, OWNER, POKEMON, ENTITY,
                        "minecraft:overworld", 123456, EncounterStore.State.ACTIVE, null)); }
                catch (IOException expected) { rejected = true; }
                check(rejected && unwritable.canBegin(ALTAR, OWNER), "Failed write committed in memory");
            }
            default -> throw new IllegalArgumentException(args[0]);
        }
        EncounterLifecycleProbe.run(args[0], Path.of(args[1]).resolve("lifecycle.json"));
        System.out.println("[Aventura restart probe] " + args[0] + " passed in JVM " + ProcessHandle.current().pid());
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
