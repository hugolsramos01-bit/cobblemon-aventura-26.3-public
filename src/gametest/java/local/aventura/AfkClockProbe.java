package local.aventura;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/** Deterministic activity windows: no sleeps or client AFK claims. */
final class AfkClockProbe {
    private static final long DAY = 86_400_000L;
    private static final UUID ALTAR = new UUID(7, 1), OWNER = new UUID(7, 2), OTHER = new UUID(7, 3);

    static void run(Path directory) throws IOException {
        EncounterStore excluded = coolingStore(directory.resolve("excluded.json"));
        OnlineEncounterClock clock = new OnlineEncounterClock(excluded, false, 5);
        clock.join(OWNER, 0);
        clock.sample(List.of(OWNER), nanos(2), id -> 2000);
        remaining(excluded, DAY - 2000, "Normal activity was not counted");
        clock.sample(List.of(OWNER), nanos(10), id -> 10000);
        remaining(excluded, DAY - 5000, "Crossing the AFK boundary counted too much or too little");
        clock.leave(OWNER, nanos(20), 20000);
        remaining(excluded, DAY - 5000, "AFK disconnect credited idle time");
        clock.sample(List.of(), nanos(90), id -> 0);
        clock.join(OWNER, nanos(100));
        clock.sample(List.of(OWNER), nanos(103), id -> 3000);
        remaining(excluded, DAY - 8000, "Reconnect did not count only the new session");
        clock.sample(List.of(OWNER), nanos(200), id -> 0);
        remaining(excluded, DAY - 10000, "New activity retroactively credited a long AFK gap");
        clock.sample(List.of(OWNER), nanos(201), id -> 1000);
        remaining(excluded, DAY - 11000, "Clock did not resume after activity");
        clock.sample(List.of(OWNER), nanos(201), id -> 1000);
        remaining(excluded, DAY - 11000, "Duplicate sample counted the same interval twice");
        clock.sample(List.of(OWNER), nanos(206), id -> 6000);
        remaining(excluded, DAY - 15000, "Second AFK boundary was inaccurate");
        check(excluded.remainingMillis(ALTAR, OTHER) == DAY, "One player's activity credited another player");
        excluded.checkpoint();
        remaining(new EncounterStore(directory.resolve("excluded.json"), DAY), DAY - 15000,
                "AFK-filtered progress did not survive reload");

        EncounterStore resumed = coolingStore(directory.resolve("resumed.json"));
        OnlineEncounterClock resumedClock = new OnlineEncounterClock(resumed, false, 5);
        resumedClock.join(OWNER, 0);
        resumedClock.sample(List.of(OWNER), nanos(10), id -> 10000);
        resumedClock.sample(List.of(OWNER), nanos(20), id -> 2000);
        remaining(resumed, DAY - 7000, "Activity within a sampled gap was not clipped to its actual window");

        EncounterStore included = coolingStore(directory.resolve("included.json"));
        OnlineEncounterClock allTime = new OnlineEncounterClock(included, true, 5);
        allTime.join(OWNER, 0);
        allTime.sample(List.of(OWNER), nanos(3600), id -> 3_600_000L);
        remaining(included, DAY - 3_600_000L, "Include-AFK policy no longer counts all connected time");

        EncounterStore disconnect = coolingStore(directory.resolve("disconnect.json"));
        OnlineEncounterClock disconnectClock = new OnlineEncounterClock(disconnect, false, 5);
        disconnectClock.join(OWNER, 0);
        disconnectClock.leave(OWNER, nanos(20), 20000);
        remaining(disconnect, DAY - 5000, "Disconnect without a prior sample bypassed the AFK boundary");

        EncounterStore fractions = coolingStore(directory.resolve("fractions.json"));
        OnlineEncounterClock fractionalClock = new OnlineEncounterClock(fractions, false, 5);
        fractionalClock.join(OWNER, 0);
        fractionalClock.sample(List.of(OWNER), 500_000, id -> 0);
        fractionalClock.sample(List.of(OWNER), 1_000_000, id -> 0);
        remaining(fractions, DAY - 1, "Sub-millisecond active fractions were lost");

        Path config = directory.resolve("afk-policy.json");
        Files.writeString(config, "{\"cooldownOnlineSeconds\":86400,\"allowAbandon\":true}");
        EncounterPolicy legacy = EncounterPolicy.load(config);
        check(legacy.countAfkTime() && legacy.afkTimeoutSeconds() == 300 && legacy.protectOfferingVases(), "Old config changed defaults");
        Files.writeString(config, "{\"countAfkTime\":false,\"afkTimeoutSeconds\":120}");
        EncounterPolicy custom = EncounterPolicy.load(config);
        check(!custom.countAfkTime() && custom.afkTimeoutSeconds() == 120, "Custom AFK policy was not loaded");
        Files.writeString(config, "{\"protectOfferingVases\":false}");
        check(!EncounterPolicy.load(config).protectOfferingVases(), "Vase protection cannot be disabled by server policy");
        for (String invalid : List.of("{\"countAfkTime\":\"false\"}", "{\"afkTimeoutSeconds\":0}",
                "{\"afkTimeoutSeconds\":1.5}", "{\"afkTimeoutSeconds\":86401}", "{\"protectOfferingVases\":\"false\"}")) {
            Files.writeString(config, invalid);
            boolean rejected = false;
            try { EncounterPolicy.load(config); } catch (IOException expected) { rejected = true; }
            check(rejected, "Invalid AFK configuration was silently accepted: " + invalid);
        }
        System.out.println("[AFK clock probe] include/exclude, threshold, resume, disconnect, restart and config passed");
    }

    private static EncounterStore coolingStore(Path path) throws IOException {
        EncounterStore store = new EncounterStore(path, DAY);
        for (UUID owner : List.of(OWNER, OTHER)) {
            check(store.begin(new EncounterStore.Encounter(ALTAR, owner, UUID.randomUUID(), UUID.randomUUID(),
                    "minecraft:overworld", 1, EncounterStore.State.ACTIVE, null)), "Fixture encounter failed");
            check(store.abandon(owner) != null, "Fixture abandonment failed");
        }
        return store;
    }

    private static long nanos(long seconds) { return seconds * 1_000_000_000L; }
    private static void remaining(EncounterStore store, long expected, String message) {
        check(store.remainingMillis(ALTAR, OWNER) == expected, message);
    }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
