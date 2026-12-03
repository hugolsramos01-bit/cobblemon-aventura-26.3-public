package local.aventura;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToLongFunction;

/** Session-local monotonic clock: disconnected time never reaches the ledger. */
public final class OnlineEncounterClock {
    private final EncounterStore store;
    private final boolean countAfkTime;
    private final long timeoutNanos;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private static final class Session {
        long sampledAt, activeUntil, remainderNanos;
        Session(long now, long timeout) { sampledAt = now; activeUntil = now + timeout; }
    }

    public OnlineEncounterClock(EncounterStore store) { this(store, true, 300); }

    public OnlineEncounterClock(EncounterStore store, boolean countAfkTime, long afkTimeoutSeconds) {
        if (afkTimeoutSeconds < 1 || afkTimeoutSeconds > 86400) throw new IllegalArgumentException("Invalid AFK timeout");
        this.store = store;
        this.countAfkTime = countAfkTime;
        this.timeoutNanos = afkTimeoutSeconds * 1_000_000_000L;
    }

    public void join(UUID player, long nowNanos) { sessions.put(player, new Session(nowNanos, timeoutNanos)); }

    public void leave(UUID player, long nowNanos) {
        leave(player, nowNanos, Long.MAX_VALUE);
    }

    public void leave(UUID player, long nowNanos, long idleMillis) {
        credit(player, nowNanos, idleMillis);
        sessions.remove(player);
    }

    public void sample(Collection<UUID> online, long nowNanos) {
        sample(online, nowNanos, player -> Long.MAX_VALUE);
    }

    /** Idle durations come from the server's activity clock, not client AFK claims. */
    public void sample(Collection<UUID> online, long nowNanos, ToLongFunction<UUID> idleMillis) {
        sessions.keySet().retainAll(online);
        for (UUID player : online) {
            if (!sessions.containsKey(player)) join(player, nowNanos);
            else credit(player, nowNanos, idleMillis.applyAsLong(player));
        }
    }

    private void credit(UUID player, long nowNanos, long idleMillis) {
        Session session = sessions.get(player);
        if (session == null || nowNanos <= session.sampledAt) return;
        if (idleMillis < 0) throw new IllegalArgumentException("Negative idle duration");
        long eligible = nowNanos - session.sampledAt;
        if (!countAfkTime) {
            long oldEnd = Math.max(session.sampledAt, Math.min(nowNanos, session.activeUntil));
            eligible = oldEnd - session.sampledAt;
            // A long stall followed by new activity must not retroactively credit
            // the gap. Add only the union of the old and new activity windows.
            if (idleMillis != Long.MAX_VALUE) {
                long idleNanos = Math.min(idleMillis, Long.MAX_VALUE / 1_000_000L) * 1_000_000L;
                long activityAt = nowNanos - idleNanos;
                long newEnd = activityAt + timeoutNanos;
                long newStart = Math.max(oldEnd, Math.max(session.sampledAt, activityAt));
                eligible += Math.max(0, Math.min(nowNanos, newEnd) - newStart);
                session.activeUntil = Math.max(session.activeUntil, newEnd);
            }
        }
        long accumulated = eligible + session.remainderNanos;
        store.advanceOnline(player, accumulated / 1_000_000L);
        session.remainderNanos = accumulated % 1_000_000L;
        session.sampledAt = nowNanos;
    }
}
