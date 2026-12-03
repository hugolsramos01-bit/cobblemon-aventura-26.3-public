package local.aventura;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** World-local ledger. Commit to disk before exposing any state transition. */
public final class EncounterStore {
    public enum State { ACTIVE, CAPTURED, DEFEATED, ABANDONED }
    public record Encounter(UUID altar, UUID owner, UUID pokemon, UUID entity,
                            String dimension, long startedAt, State state, UUID resolvedBy) {
        public Encounter {
            Objects.requireNonNull(altar);
            Objects.requireNonNull(owner);
            Objects.requireNonNull(pokemon);
            Objects.requireNonNull(entity);
            if (dimension == null || !dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))
                throw new IllegalArgumentException("Invalid encounter dimension");
            if (startedAt < 0) throw new IllegalArgumentException("Invalid encounter timestamp");
            Objects.requireNonNull(state);
            if (state == State.CAPTURED && resolvedBy == null)
                throw new IllegalArgumentException("Captured encounter requires its captor");
            if (state == State.ACTIVE && resolvedBy != null)
                throw new IllegalArgumentException("Active encounter cannot have a resolution");
        }
    }
    public record Cooldown(UUID altar, UUID owner, long remainingMillis) {
        public Cooldown {
            Objects.requireNonNull(altar); Objects.requireNonNull(owner);
            if (remainingMillis <= 0) throw new IllegalArgumentException("Invalid cooldown");
        }
    }
    public record RetiredTarget(UUID pokemon, UUID entity) {
        public RetiredTarget { Objects.requireNonNull(pokemon); Objects.requireNonNull(entity); }
    }
    private record Key(UUID altar, UUID owner) {}
    private record Document(int schema, List<Encounter> encounters, List<Cooldown> cooldowns,
                            List<RetiredTarget> retiredTargets) {}
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;
    private final long cooldownMillis;
    private Map<UUID, Encounter> entries = new LinkedHashMap<>();
    private Map<Key, Cooldown> cooldowns = new LinkedHashMap<>();
    private Map<UUID, RetiredTarget> retiredTargets = new LinkedHashMap<>();
    private boolean dirty;

    public EncounterStore(Path file) throws IOException {
        this(file, 0);
    }

    public EncounterStore(Path file, long cooldownMillis) throws IOException {
        this.file = file;
        if (cooldownMillis < 0) throw new IllegalArgumentException("Negative cooldown policy");
        this.cooldownMillis = cooldownMillis;
        if (!Files.exists(file)) return;
        try {
            Document document = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Document.class);
            if (document == null || (document.schema != 1 && document.schema != 2) || document.encounters == null)
                throw new IllegalArgumentException("Unsupported or incomplete encounter ledger");
            for (Encounter encounter : document.encounters) {
                if (encounter == null || entries.putIfAbsent(encounter.altar, encounter) != null)
                    throw new IllegalArgumentException("Null or duplicate encounter");
            }
            // A malformed file must not silently unlock previously active encounters.
            var activePokemon = new java.util.HashSet<UUID>();
            var activeOwners = new java.util.HashSet<UUID>();
            for (Encounter e : entries.values()) if (e.state == State.ACTIVE &&
                    (!activePokemon.add(e.pokemon) || !activeOwners.add(e.owner)))
                throw new IllegalArgumentException("Duplicate active Pokemon/owner");
            if (document.schema == 2) {
                if (document.cooldowns == null || document.retiredTargets == null)
                    throw new IllegalArgumentException("Incomplete encounter lifecycle data");
                for (Cooldown c : document.cooldowns)
                    if (c == null || cooldowns.putIfAbsent(new Key(c.altar, c.owner), c) != null)
                        throw new IllegalArgumentException("Null or duplicate cooldown");
                for (RetiredTarget r : document.retiredTargets)
                    if (r == null || retiredTargets.putIfAbsent(r.pokemon, r) != null)
                        throw new IllegalArgumentException("Null or duplicate retired target");
                for (Encounter e : entries.values()) if (e.state == State.ACTIVE && retiredTargets.containsKey(e.pokemon))
                    throw new IllegalArgumentException("Retired target marked active");
                for (Encounter e : entries.values()) if (e.state == State.ABANDONED && !isRetired(e.pokemon, e.entity))
                    throw new IllegalArgumentException("Abandoned target is missing its retirement identity");
            } else {
                if (entries.values().stream().anyMatch(e -> e.state == State.ABANDONED))
                    throw new IllegalArgumentException("Legacy schema cannot contain abandoned targets");
                // Old terminal entries have no elapsed-online-time information. Start
                // the configured cooldown once, then persist the migrated schema.
                for (Encounter e : entries.values()) if (e.state != State.ACTIVE) addCooldowns(cooldowns, e, e.resolvedBy);
                Path backup = file.resolveSibling(file.getFileName() + ".schema1.bak");
                if (!Files.exists(backup)) Files.copy(file, backup);
                commit(new LinkedHashMap<>(entries), new LinkedHashMap<>(cooldowns), new LinkedHashMap<>(retiredTargets));
            }
        } catch (JsonParseException | IllegalArgumentException | NullPointerException ex) {
            throw new IOException("Refusing invalid encounter ledger: " + file, ex);
        }
    }

    public synchronized Encounter get(UUID altar) { return entries.get(altar); }

    /** True only after this altar's encounter was captured or defeated. */
    public synchronized boolean isResolved(UUID altar) {
        Encounter encounter = entries.get(altar);
        return encounter != null && (encounter.state == State.CAPTURED || encounter.state == State.DEFEATED);
    }

    public synchronized boolean canBegin(UUID altar, UUID owner) {
        return remainingMillis(altar, owner) == 0 && entries.values().stream().noneMatch(e -> e.state == State.ACTIVE &&
                (e.altar.equals(altar) || e.owner.equals(owner)));
    }

    public synchronized boolean begin(Encounter encounter) throws IOException {
        if (encounter.state != State.ACTIVE || !canBegin(encounter.altar, encounter.owner) ||
                retiredTargets.containsKey(encounter.pokemon)
                || entries.values().stream().anyMatch(e -> e.pokemon.equals(encounter.pokemon))) return false;
        Map<UUID, Encounter> next = new LinkedHashMap<>(entries);
        next.put(encounter.altar, encounter);
        commit(next, new LinkedHashMap<>(cooldowns), new LinkedHashMap<>(retiredTargets));
        return true;
    }

    public synchronized boolean resolve(UUID pokemon, State outcome, UUID resolvedBy) throws IOException {
        if (outcome != State.CAPTURED && outcome != State.DEFEATED)
            throw new IllegalArgumentException("Use abandon for encounter withdrawal");
        Encounter active = entries.values().stream()
                .filter(e -> e.state == State.ACTIVE && e.pokemon.equals(pokemon)).findFirst().orElse(null);
        if (active == null) return false;
        Map<UUID, Encounter> next = new LinkedHashMap<>(entries);
        next.put(active.altar, new Encounter(active.altar, active.owner, active.pokemon, active.entity,
                active.dimension, active.startedAt, outcome, resolvedBy));
        Map<Key, Cooldown> nextCooldowns = new LinkedHashMap<>(cooldowns);
        addCooldowns(nextCooldowns, active, resolvedBy);
        commit(next, nextCooldowns, new LinkedHashMap<>(retiredTargets));
        return true;
    }

    public synchronized Encounter activeFor(UUID owner) {
        return entries.values().stream().filter(e -> e.state == State.ACTIVE && e.owner.equals(owner)).findFirst().orElse(null);
    }

    public synchronized Encounter abandon(UUID owner) throws IOException {
        Encounter active = activeFor(owner);
        if (active == null) return null;
        Map<UUID, Encounter> next = new LinkedHashMap<>(entries);
        next.put(active.altar, new Encounter(active.altar, active.owner, active.pokemon, active.entity,
                active.dimension, active.startedAt, State.ABANDONED, null));
        Map<Key, Cooldown> nextCooldowns = new LinkedHashMap<>(cooldowns);
        addCooldowns(nextCooldowns, active, null);
        Map<UUID, RetiredTarget> retired = new LinkedHashMap<>(retiredTargets);
        retired.put(active.pokemon, new RetiredTarget(active.pokemon, active.entity));
        // Tombstones survive replacement of the altar's latest entry. An old,
        // unloaded wild target is retired before it can become capturable again.
        commit(next, nextCooldowns, retired);
        return active;
    }

    public synchronized boolean isRetired(UUID pokemon, UUID entity) {
        RetiredTarget retired = retiredTargets.get(pokemon);
        return retired != null && retired.entity.equals(entity);
    }

    public synchronized long remainingMillis(UUID altar, UUID owner) {
        Cooldown cooldown = cooldowns.get(new Key(altar, owner));
        return cooldown == null ? 0 : cooldown.remainingMillis;
    }

    /** Called only for measured time in an online session, never from wall-clock dates. */
    public synchronized void advanceOnline(UUID owner, long elapsedMillis) {
        if (elapsedMillis < 0) throw new IllegalArgumentException("Negative online duration");
        if (elapsedMillis == 0) return;
        var iterator = cooldowns.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            Cooldown c = entry.getValue();
            if (!c.owner.equals(owner)) continue;
            long remaining = Math.max(0, c.remainingMillis - elapsedMillis);
            if (remaining == 0) iterator.remove();
            else entry.setValue(new Cooldown(c.altar, c.owner, remaining));
            dirty = true;
        }
    }

    public synchronized void checkpoint() throws IOException {
        if (dirty) commit(new LinkedHashMap<>(entries), new LinkedHashMap<>(cooldowns), new LinkedHashMap<>(retiredTargets));
    }

    private void addCooldowns(Map<Key, Cooldown> target, Encounter encounter, UUID captor) {
        if (cooldownMillis == 0) return;
        addCooldown(target, encounter.altar, encounter.owner);
        if (captor != null) addCooldown(target, encounter.altar, captor);
    }

    private void addCooldown(Map<Key, Cooldown> target, UUID altar, UUID owner) {
        var key = new Key(altar, owner);
        Cooldown old = target.get(key);
        target.put(key, new Cooldown(altar, owner, Math.max(cooldownMillis, old == null ? 0 : old.remainingMillis)));
    }

    private void commit(Map<UUID, Encounter> next, Map<Key, Cooldown> nextCooldowns,
                        Map<UUID, RetiredTarget> retired) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent, "encounters-", ".tmp");
        try {
            byte[] bytes = (GSON.toJson(new Document(2, List.copyOf(next.values()),
                    List.copyOf(nextCooldowns.values()), List.copyOf(retired.values()))) + "\n")
                    .getBytes(StandardCharsets.UTF_8);
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            // Same-directory rename. Unsupported atomic replacement is an error, not a reset.
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            entries = next;
            cooldowns = nextCooldowns;
            retiredTargets = retired;
            dirty = false;
        } finally { Files.deleteIfExists(temp); }
    }
}
