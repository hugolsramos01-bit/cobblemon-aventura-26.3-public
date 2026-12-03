package local.aventura;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Only the thirteen imported RGS arenas opt in. Ordinary RCT trainers are untouched. */
public final class RgsController {
    public enum Result { SUCCESS, CONSUMED, BUSY, UNLOADED, NO_GEM, BLOCKED, INVALID, FAILED }
    private static final Logger LOG = LoggerFactory.getLogger("aventura-rgs");
    private static final String ROOT_TAG = "aventura.rgs.v1.root.";
    private static MinecraftServer activeServer;
    private static RgsController active;
    private final RgsArenaStore store;
    private final RgsTrainerGateway gateway;
    private final Map<String, RgsDefinitions.Arena> definitions;
    private final Map<UUID, Marker> roots = new HashMap<>();
    private final Map<UUID, Marker> basisMarkers = new HashMap<>();
    private final Map<MarkerRegion, Set<Marker>> markersByRegion = new HashMap<>();
    private final Map<UUID, MarkerRegion> markerRegions = new HashMap<>();
    private final Map<UUID, Vec3> markerPositions = new HashMap<>();
    private final Map<UUID, CachedArena> resolvedArenas = new HashMap<>();
    private final Set<UUID> busy = new HashSet<>();
    private Set<Occupancy> previousOccupants = Set.of();
    private record Occupancy(UUID arena, UUID player, boolean lift) {}
    private record MarkerRegion(net.minecraft.world.level.Level level, int x, int z) {}
    private record CachedArena(Arena arena, Marker x, Marker z, Vec3 rootPos, Vec3 xPos, Vec3 zPos) {}

    private static MarkerRegion region(Marker marker) {
        BlockPos pos = marker.blockPosition();
        return new MarkerRegion(marker.level(), pos.getX() >> 4, pos.getZ() >> 4);
    }

    public RgsController(RgsArenaStore store, RgsTrainerGateway gateway) {
        this.store = store;
        this.gateway = gateway;
        this.definitions = RgsDefinitions.load();
    }

    public static RgsController forServer(MinecraftServer server) {
        if (activeServer != server || active == null) throw new IllegalStateException("RGS controller is not loaded");
        return active;
    }

    public static void install() {
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            try {
                active = new RgsController(new RgsArenaStore(server.getWorldPath(LevelResource.ROOT)
                        .resolve("aventura/rgs-arenas-v1.json")), new RgsTrainerGateway.Rct());
                activeServer = server;
            } catch (Exception ex) { throw new IllegalStateException("RGS state/bridge could not be loaded; refusing to reset", ex); }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            if (server == activeServer) { active = null; activeServer = null; }
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (active != null && level.getServer() == activeServer) active.loaded(entity);
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
            if (active != null && level.getServer() == activeServer) active.unloaded(entity);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (active != null && server == activeServer) active.tick();
        });
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!(player instanceof ServerPlayer serverPlayer) || active == null || level.getServer() != activeServer)
                return InteractionResult.PASS;
            return active.use(serverPlayer, hand, hit);
        });
    }

    public RgsArenaStore store() { return store; }

    public void loaded(Entity entity) {
        if (entity instanceof Marker marker && markerRole(marker) != null) {
            basisMarkers.put(marker.getUUID(), marker);
            markersByRegion.computeIfAbsent(region(marker), ignored -> new HashSet<>()).add(marker);
            markerRegions.put(marker.getUUID(), region(marker));
            markerPositions.put(marker.getUUID(), marker.position());
            resolvedArenas.clear();
            if (markerRole(marker).equals("root")) roots.put(marker.getUUID(), marker);
        }
    }

    public void unloaded(Entity entity) {
        roots.remove(entity.getUUID());
        Marker removed = basisMarkers.remove(entity.getUUID());
        if (removed != null) {
            // Remove by identity even if an operator moved a marker after loading.
            markersByRegion.values().forEach(markers -> markers.remove(removed));
            markersByRegion.values().removeIf(Set::isEmpty);
            markerRegions.remove(entity.getUUID());
            markerPositions.remove(entity.getUUID());
            resolvedArenas.clear();
        }
        var reason = entity.getRemovalReason();
        if (entity.entityTags().contains("aventura.rgs.trainer")
                && (reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED)) {
            try { store.removed(entity.getUUID()); }
            catch (IOException ex) { LOG.error("Could not record removed RGS trainer; keeping its arena locked", ex); }
        }
    }

    private void refreshMovedMarkers() {
        for (Marker marker : basisMarkers.values()) {
            UUID id = marker.getUUID();
            MarkerRegion oldRegion = markerRegions.get(id);
            MarkerRegion newRegion = region(marker);
            if (!newRegion.equals(oldRegion) || !marker.position().equals(markerPositions.get(id))) {
                Set<Marker> old = markersByRegion.get(oldRegion);
                if (old != null) {
                    old.remove(marker);
                    if (old.isEmpty()) markersByRegion.remove(oldRegion);
                }
                markersByRegion.computeIfAbsent(newRegion, ignored -> new HashSet<>()).add(marker);
                markerRegions.put(id, newRegion);
                markerPositions.put(id, marker.position());
                resolvedArenas.clear();
            }
        }
    }

    private String markerRole(Marker marker) {
        return marker.entityTags().stream().map(tag -> {
            for (String role : List.of("root", "axis_x", "axis_z")) {
                String prefix = "aventura.rgs.v1." + role + ".";
                if (tag.startsWith(prefix) && definitions.containsKey(tag.substring(prefix.length()))) return role;
            }
            return null;
        }).filter(java.util.Objects::nonNull).findFirst().orElse(null);
    }

    private String key(Marker marker) {
        String role = markerRole(marker);
        if (role == null) return null;
        String prefix = "aventura.rgs.v1." + role + ".";
        return marker.entityTags().stream().filter(tag -> tag.startsWith(prefix))
                .map(tag -> tag.substring(prefix.length())).filter(definitions::containsKey).findFirst().orElse(null);
    }

    /** Basis points are transformed by Minecraft itself, including mirrors. */
    public record Arena(Marker root, RgsDefinitions.Arena definition, int xx, int xz, int zx, int zz) {
        public BlockPos world(BlockPos local) {
            int dx = local.getX() - definition.origin().getX();
            int dz = local.getZ() - definition.origin().getZ();
            return root.blockPosition().offset(xx*dx + zx*dz,
                    local.getY() - definition.origin().getY(), xz*dx + zz*dz);
        }
        public Vec3 world(Vec3 local) {
            double dx = local.x - definition.origin().getX() - 0.5;
            double dz = local.z - definition.origin().getZ() - 0.5;
            return root.position().add(xx*dx + zx*dz,
                    local.y - definition.origin().getY() - 0.5, xz*dx + zz*dz);
        }
        public RgsArenaStore.ArenaRef reference() {
            BlockPos p = root.blockPosition();
            return new RgsArenaStore.ArenaRef(root.getUUID(), definition.key(),
                    root.level().dimension().identifier().toString(), p.getX(), p.getY(), p.getZ(), xx,xz,zx,zz);
        }
    }

    public Arena resolve(Marker marker) {
        refreshMovedMarkers();
        return resolveIndexed(marker);
    }

    private Arena resolveIndexed(Marker marker) {
        String key = key(marker);
        if (key == null || !(marker.level() instanceof ServerLevel level)) return null;
        CachedArena cached = resolvedArenas.get(marker.getUUID());
        if (cached != null && !cached.x().isRemoved() && !cached.z().isRemoved()
                && cached.arena().root() == marker && cached.arena().definition() == definitions.get(key)
                && cached.x().level() == level && cached.z().level() == level
                && cached.rootPos().equals(marker.position()) && cached.xPos().equals(cached.x().position())
                && cached.zPos().equals(cached.z().position())
                && cached.x().entityTags().contains("aventura.rgs.v1.axis_x." + key)
                && cached.z().entityTags().contains("aventura.rgs.v1.axis_z." + key)) return cached.arena();
        resolvedArenas.remove(marker.getUUID());
        // Marker entities do not participate reliably in spatial entity queries in 26.3.
        // Keep the three transformed basis points indexed from ENTITY_LOAD instead.
        var nearby = new ArrayList<Marker>();
        MarkerRegion center = region(marker);
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            for (Marker e : markersByRegion.getOrDefault(new MarkerRegion(level, center.x() + dx, center.z() + dz), Set.of()))
                if (!e.isRemoved() && e.level() == level && e.position().distanceToSqr(marker.position()) <= 1.1 * 1.1)
                    nearby.add(e);
        }
        var xs = nearby.stream().filter(e -> e.entityTags().contains("aventura.rgs.v1.axis_x." + key)).toList();
        var zs = nearby.stream().filter(e -> e.entityTags().contains("aventura.rgs.v1.axis_z." + key)).toList();
        if (xs.size() != 1 || zs.size() != 1) return null;
        Vec3 x = xs.getFirst().position().subtract(marker.position());
        Vec3 z = zs.getFirst().position().subtract(marker.position());
        int xx=(int)Math.round(x.x), xz=(int)Math.round(x.z), zx=(int)Math.round(z.x), zz=(int)Math.round(z.z);
        if (x.distanceToSqr(new Vec3(xx,0,xz)) > 1e-8 || z.distanceToSqr(new Vec3(zx,0,zz)) > 1e-8
                || xx*xx+xz*xz != 1 || zx*zx+zz*zz != 1 || xx*zx+xz*zz != 0) return null;
        Arena arena = new Arena(marker, definitions.get(key), xx,xz,zx,zz);
        resolvedArenas.put(marker.getUUID(), new CachedArena(arena, xs.getFirst(), zs.getFirst(),
                marker.position(), xs.getFirst().position(), zs.getFirst().position()));
        return arena;
    }

    public void tick() {
        refreshMovedMarkers();
        Set<Occupancy> now = new HashSet<>();
        Map<ServerLevel, Map<Long, List<ServerPlayer>>> playerRegions = new HashMap<>();
        for (Marker root : List.copyOf(roots.values())) {
            if (root.isRemoved()) continue;
            Arena arena = resolveIndexed(root);
            if (arena == null) continue;
            ServerLevel level = (ServerLevel)root.level();
            var entry = store.get(root.getUUID());
            if (entry != null && !entry.completed() && entry.trainer() != null && entry.arena().equals(arena.reference())) {
                Entity trainer = level.getEntityInAnyDimension(entry.trainer());
                try {
                    if (trainer != null && trainer.entityTags().contains("aventura.rgs.arena." + root.getUUID())
                            && !gateway.inBattle(trainer) && gateway.finished(trainer)) store.finished(trainer.getUUID());
                } catch (Exception ex) { LOG.error("Could not persist RGS trainer completion; keeping arena locked", ex); }
            }
            var initial = arena.definition.initial();
            BlockPos plate = arena.world(initial.trigger());
            if (entry != null && entry.initialConsumed() && entry.arena().equals(arena.reference())) {
                if (matches(level, plate, initial.block())) level.setBlock(plate, Blocks.AIR.defaultBlockState(), 3);
            } else {
                for (ServerPlayer player : nearbyPlayers(level, plate, playerRegions)) if (standingOn(player, plate) && powered(level, plate, initial.block())) {
                    var occupancy = new Occupancy(root.getUUID(), player.getUUID(), false);
                    now.add(occupancy);
                    if (!previousOccupants.contains(occupancy)) challenge(player, arena, true);
                }
            }
            var lift = arena.definition.lift();
            if (lift != null) {
                BlockPos liftPlate = arena.world(lift.trigger());
                for (ServerPlayer player : nearbyPlayers(level, liftPlate, playerRegions)) if (standingOn(player, liftPlate) && powered(level, liftPlate, lift.block())) {
                    var occupancy = new Occupancy(root.getUUID(), player.getUUID(), true);
                    now.add(occupancy);
                    if (!previousOccupants.contains(occupancy) && elevator(player, arena) == Result.SUCCESS)
                        playerRegions.remove(level);
                }
            }
        }
        previousOccupants = now;
    }

    public InteractionResult use(ServerPlayer player, InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND || player.isSpectator()
                || player.isShiftKeyDown() && !player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        refreshMovedMarkers();
        for (Marker root : List.copyOf(roots.values())) {
            if (root.isRemoved() || root.level() != player.level()) continue;
            Arena arena = resolveIndexed(root);
            if (arena == null || !arena.world(arena.definition.rematch().trigger()).equals(hit.getBlockPos())) continue;
            var state = player.level().getBlockState(hit.getBlockPos());
            if (!matches((ServerLevel)player.level(), hit.getBlockPos(), arena.definition.rematch().block())) return InteractionResult.PASS;
            if (!state.getValue(BlockStateProperties.POWERED)) challenge(player, arena, false);
            // Invoke the real vanilla button for its visual, sound and release timer.
            state.useWithoutItem(player.level(), player, hit);
            return InteractionResult.SUCCESS_SERVER;
        }
        return InteractionResult.PASS;
    }

    public Result challenge(ServerPlayer player, Arena arena, boolean initial) {
        RgsDefinitions.Challenge c = initial ? arena.definition.initial() : arena.definition.rematch();
        if (player.isSpectator() || player.level() != arena.root.level() || arena.root.isRemoved()
                || player.distanceToSqr(Vec3.atCenterOf(arena.world(c.trigger()))) > 36)
            return Result.INVALID;
        ServerLevel level = (ServerLevel)player.level();
        if (!matches(level, arena.world(c.trigger()), c.block())) return Result.INVALID;
        UUID id = arena.root.getUUID();
        if (!busy.add(id)) return notify(player, Result.BUSY);
        ItemStack reserved = ItemStack.EMPTY;
        int paymentSlot = -1;
        Entity created = null;
        boolean committed = false;
        try {
            RgsArenaStore.Entry old = store.get(id);
            if (old != null && !old.arena().equals(arena.reference())) return notify(player, Result.INVALID);
            if (initial && old != null && old.initialConsumed()) return Result.CONSUMED;
            Entity previous = null;
            if (old != null && old.trainer() != null) {
                previous = level.getEntityInAnyDimension(old.trainer());
                if (previous == null) return notify(player, Result.UNLOADED);
                if (previous.level() != level || !previous.entityTags().contains("aventura.rgs.arena." + id)
                        || gateway.inBattle(previous) || !(old.completed() || gateway.finished(previous)
                            || gateway.finishedWith(previous, player.getUUID())))
                    return notify(player, Result.BUSY);
            }
            BlockPos spawn = arena.world(c.spawn());
            if (!level.hasChunkAt(spawn)) return notify(player, Result.BLOCKED);
            var spawnShape = level.getBlockState(spawn).getCollisionShape(level, spawn);
            // Several League arenas place the trainer on a one-pixel carpet.
            // Allow thin floor coverings without accepting a solid obstruction.
            double floorOffset = !spawnShape.isEmpty() && spawnShape.max(Direction.Axis.Y) <= 0.125
                    ? spawnShape.max(Direction.Axis.Y) : 0;
            Vec3 position = new Vec3(spawn.getX()+0.5, spawn.getY()+floorOffset, spawn.getZ()+0.5);
            AABB body = new AABB(position.x-0.3, position.y, position.z-0.3,
                    position.x+0.3, position.y+1.8, position.z+0.3);
            final Entity retired = previous;
            if (!level.hasChunkAt(spawn) || !level.getWorldBorder().isWithinBounds(spawn)
                    // The defeated trainer is replaced only after the new one is
                    // committed, so it must not obstruct its own rematch spawn.
                    || !level.noCollision(retired, body)
                    || !level.getEntitiesOfClass(LivingEntity.class, body,
                        e -> e != retired && e.isAlive()).isEmpty()) return notify(player, Result.BLOCKED);
            if (!initial) {
                for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
                    ItemStack stack = player.getInventory().getItem(slot);
                    if (!stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(c.gem())) { paymentSlot=slot; break; }
                }
                if (paymentSlot < 0) return notify(player, Result.NO_GEM);
                reserved = player.getInventory().getItem(paymentSlot).split(1);
                player.getInventory().setChanged();
            }
            created = gateway.summon(level, player, c.trainer(), position, id);
            if (!(created instanceof LivingEntity living) || !created.isAlive())
                throw new IllegalStateException("RCT did not return a live trainer receipt");
            living.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, -1, 100, false, !c.hideParticles(), !c.hideParticles()));
            store.spawn(arena.reference(), created.getUUID(), player.getUUID(), initial);
            committed = true;
            if (initial) level.setBlock(arena.world(c.trigger()), Blocks.AIR.defaultBlockState(), 3);
            if (previous != null) previous.discard();
            if (!initial) level.getServer().getPlayerList().saveAll();
            player.inventoryMenu.broadcastChanges();
            player.sendSystemMessage(Component.literal(initial ? "O líder está pronto para a batalha."
                    : "A gema foi aceita. O treinador está pronto para a revanche."));
            return Result.SUCCESS;
        } catch (Exception ex) {
            if (!committed && created != null) created.discard();
            LOG.error("RGS transaction failed for arena {} and player {}", id, player.getUUID(), ex);
            if (committed) return Result.SUCCESS;
            return notify(player, Result.FAILED);
        } finally {
            if (!committed && !reserved.isEmpty()) {
                if (player.getInventory().getItem(paymentSlot).isEmpty()) player.getInventory().setItem(paymentSlot, reserved);
                else if (!player.getInventory().add(reserved)) {
                    var dropped = player.spawnAtLocation((ServerLevel)player.level(), reserved);
                    if (dropped != null) dropped.setTarget(player.getUUID());
                }
                player.getInventory().setChanged();
                player.inventoryMenu.broadcastChanges();
            }
            busy.remove(id);
        }
    }

    public Result elevator(ServerPlayer player, Arena arena) {
        var lift = arena.definition.lift();
        if (lift == null || player.level() != arena.root.level() || !standingOn(player, arena.world(lift.trigger())))
            return Result.INVALID;
        ServerLevel level = (ServerLevel)player.level();
        Vec3 destination = arena.world(lift.destination());
        BlockPos feet = BlockPos.containing(destination);
        if (!level.hasChunkAt(feet) || !level.getWorldBorder().isWithinBounds(feet)
                || level.getBlockState(feet.below()).getCollisionShape(level, feet.below()).isEmpty()
                || !level.noCollision(player, player.getBoundingBox().move(destination.subtract(player.position()))))
            return notify(player, Result.BLOCKED);
        boolean moved = player.teleportTo(level, destination.x, destination.y, destination.z, Set.of(),
                player.getYRot(), player.getXRot(), true);
        return moved ? Result.SUCCESS : notify(player, Result.BLOCKED);
    }

    private static boolean matches(ServerLevel level, BlockPos pos, net.minecraft.resources.Identifier id) {
        return level.hasChunkAt(pos) && BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).equals(id);
    }
    private static boolean powered(ServerLevel level, BlockPos pos, net.minecraft.resources.Identifier id) {
        var state = level.getBlockState(pos);
        return matches(level,pos,id) && state.hasProperty(BlockStateProperties.POWERED) && state.getValue(BlockStateProperties.POWERED);
    }
    private static boolean standingOn(ServerPlayer player, BlockPos pos) {
        return player.isAlive() && !player.isSpectator()
                && player.getBoundingBox().intersects(new AABB(pos.getX(),pos.getY(),pos.getZ(),pos.getX()+1,pos.getY()+0.25,pos.getZ()+1));
    }
    private static List<ServerPlayer> nearbyPlayers(ServerLevel level, BlockPos pos,
            Map<ServerLevel, Map<Long, List<ServerPlayer>>> playerRegions) {
        // A direct player-list scan is cheaper for the usual small servers.
        // With many players, index current bounding boxes directly: the level's
        // entity index can lag behind a player moved during this same tick.
        if (level.players().size() <= 8) return level.players();
        Map<Long, List<ServerPlayer>> regions = playerRegions.computeIfAbsent(level, ignored -> {
            Map<Long, List<ServerPlayer>> result = new HashMap<>();
            for (ServerPlayer player : level.players()) {
                AABB box = player.getBoundingBox();
                int minX = net.minecraft.util.Mth.floor(box.minX) >> 4;
                int maxX = net.minecraft.util.Mth.floor(box.maxX) >> 4;
                int minZ = net.minecraft.util.Mth.floor(box.minZ) >> 4;
                int maxZ = net.minecraft.util.Mth.floor(box.maxZ) >> 4;
                for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++)
                    result.computeIfAbsent(net.minecraft.world.level.ChunkPos.pack(x, z), key -> new ArrayList<>()).add(player);
            }
            return result;
        });
        return regions.getOrDefault(net.minecraft.world.level.ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4), List.of());
    }
    private static Result notify(ServerPlayer player, Result result) {
        String text = switch (result) {
            case BUSY -> "Há um treinador ativo nesta arena. Termine a batalha antes de chamar outro.";
            case UNLOADED -> "O treinador desta arena está descarregado. Aguarde seu carregamento; nenhuma gema foi cobrada.";
            case NO_GEM -> "Esta revanche exige uma gema do tipo do ginásio ou da arena.";
            case BLOCKED -> "O ponto de destino está obstruído ou descarregado. Nenhuma gema foi cobrada.";
            case INVALID -> "Não foi possível validar esta arena.";
            case FAILED -> "A invocação falhou. Sua gema foi preservada e você pode tentar novamente.";
            default -> "";
        };
        if (!text.isEmpty()) player.sendSystemMessage(Component.literal(text));
        return result;
    }
}
