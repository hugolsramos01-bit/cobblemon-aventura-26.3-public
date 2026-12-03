package local.aventura;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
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

/** Separate from legendary encounter progress. An unloaded trainer keeps its UUID. */
public final class RgsArenaStore {
    public record ArenaRef(UUID anchor, String key, String dimension, int x, int y, int z,
                           int xx, int xz, int zx, int zz) {
        public ArenaRef {
            Objects.requireNonNull(anchor);
            if (key == null || !key.matches("(?:league\\.)?[a-z_]+") || dimension == null
                    || !dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))
                throw new IllegalArgumentException("Invalid RGS arena identity");
            if (xx*xx + xz*xz != 1 || zx*zx + zz*zz != 1 || xx*zx + xz*zz != 0)
                throw new IllegalArgumentException("Invalid rotation/mirror basis");
        }
    }
    public record Entry(ArenaRef arena, boolean initialConsumed, UUID trainer, UUID owner, boolean completed, long changedAt) {
        public Entry {
            Objects.requireNonNull(arena);
            if (changedAt < 0 || trainer != null && owner == null)
                throw new IllegalArgumentException("Invalid RGS arena state");
        }
    }
    private record Document(int schema, List<Entry> arenas) {}
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;
    private Map<UUID, Entry> entries = new LinkedHashMap<>();

    public RgsArenaStore(Path file) throws IOException {
        this.file = file;
        if (!Files.exists(file)) return;
        try {
            Document doc = GSON.fromJson(Files.readString(file), Document.class);
            if (doc == null || doc.schema != 1 || doc.arenas == null) throw new IllegalArgumentException("Invalid schema");
            var trainers = new java.util.HashSet<UUID>();
            for (Entry e : doc.arenas) {
                if (e == null || entries.putIfAbsent(e.arena.anchor, e) != null
                        || e.trainer != null && !trainers.add(e.trainer))
                    throw new IllegalArgumentException("Duplicate RGS arena/trainer");
            }
        } catch (RuntimeException ex) { throw new IOException("Refusing invalid RGS arena ledger", ex); }
    }

    public synchronized Entry get(UUID anchor) { return entries.get(anchor); }

    public synchronized void spawn(ArenaRef arena, UUID trainer, UUID owner, boolean initial) throws IOException {
        Entry old = get(arena.anchor);
        if (old != null && !old.arena.equals(arena)) throw new IOException("RGS arena identity moved or changed");
        if (entries.values().stream().anyMatch(e -> trainer.equals(e.trainer)))
            throw new IOException("Trainer already belongs to another RGS arena");
        var next = new LinkedHashMap<>(entries);
        next.put(arena.anchor, new Entry(arena, initial || old != null && old.initialConsumed,
                trainer, owner, false, System.currentTimeMillis()));
        commit(next);
    }

    public synchronized void removed(UUID trainer) throws IOException {
        var next = new LinkedHashMap<>(entries);
        boolean changed = false;
        for (var e : entries.values()) if (trainer.equals(e.trainer)) {
            next.put(e.arena.anchor, new Entry(e.arena, e.initialConsumed, null, e.owner, e.completed, System.currentTimeMillis()));
            changed = true;
        }
        if (changed) commit(next);
    }

    public synchronized void finished(UUID trainer) throws IOException {
        var next = new LinkedHashMap<>(entries);
        boolean changed = false;
        for (var e : entries.values()) if (trainer.equals(e.trainer) && !e.completed) {
            next.put(e.arena.anchor, new Entry(e.arena, e.initialConsumed, trainer, e.owner, true, System.currentTimeMillis()));
            changed = true;
        }
        if (changed) commit(next);
    }

    private void commit(Map<UUID, Entry> next) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent, "rgs-", ".tmp");
        try {
            byte[] bytes = (GSON.toJson(new Document(1, List.copyOf(next.values()))) + "\n").getBytes(StandardCharsets.UTF_8);
            try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            entries = next;
        } finally { Files.deleteIfExists(temp); }
    }
}
