package local.aventura;

import com.cobblemon.mod.common.api.events.CobblemonEvents;
import com.cobblemon.mod.common.entity.pokemon.PokemonEntity;
import com.cobblemon.mod.common.pokemon.Pokemon;
import com.cobblemon.mod.common.battles.BattleRegistry;
import java.io.IOException;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Server-side bridge; no registries, network packets or ordinary spawning changes. */
public final class AventuraMod implements ModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("aventura");
    private static MinecraftServer activeServer;
    private static EncounterStore store;
    private static EncounterPolicy policy;
    private static OnlineEncounterClock onlineClock;
    private static long checkpointAt;

    public static EncounterStore storeFor(MinecraftServer server) {
        if (activeServer != server || store == null) throw new IllegalStateException("Encounter ledger not loaded");
        return store;
    }

    @Override public void onInitialize() {
        RgsController.install();
        OfferingProtection.install(server -> activeServer == server && policy != null && policy.protectOfferingVases());
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            try {
                policy = EncounterPolicy.load(FabricLoader.getInstance().getConfigDir().resolve("aventura-encounters.json"));
                store = new EncounterStore(server.getWorldPath(LevelResource.ROOT)
                        .resolve("aventura/encounters-v1.json"), policy.cooldownMillis());
                onlineClock = new OnlineEncounterClock(store, policy.countAfkTime(), policy.afkTimeoutSeconds());
                checkpointAt = System.nanoTime();
                activeServer = server;
            } catch (IOException ex) {
                throw new IllegalStateException("Aventura ledger could not be read; refusing to reset encounters", ex);
            }
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (server == activeServer) onlineClock.join(handler.player.getUUID(), System.nanoTime());
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (server != activeServer) return;
            onlineClock.leave(handler.player.getUUID(), System.nanoTime(),
                    Math.max(0L, net.minecraft.util.Util.getMillis() - handler.player.getLastActionTime()));
            checkpoint();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server != activeServer) return;
            long now = System.nanoTime();
            sampleClock(server, now);
            if (now - checkpointAt >= 60_000_000_000L) { checkpointAt = now; checkpoint(); }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (server != activeServer) return;
            sampleClock(server, System.nanoTime());
            checkpoint();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            if (activeServer == server) { activeServer = null; store = null; onlineClock = null; policy = null; }
        });
        CobblemonEvents.POKEMON_CAPTURED.subscribe(event -> resolve(event.getPlayer().level().getServer(),
                event.getPokemon().getUuid(), EncounterStore.State.CAPTURED, event.getPlayer().getUUID()));
        CobblemonEvents.POKEMON_FAINTED.subscribe(event -> {
            // Wild Pokemon can have no active-state entity reference at the moment of fainting.
            // The event's Pokemon UUID is the identity; never require a visible world entity.
            if (!event.getPokemon().isClient$com_cobblemon_mod_common())
                reconcile(activeServer, event.getPokemon());
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (!(entity instanceof PokemonEntity pokemon)) return;
            if (level.getServer() == activeServer && pokemon.getPokemon().getOwnerUUID() == null
                    && store.isRetired(pokemon.getPokemon().getUuid(), pokemon.getUUID())) {
                pokemon.discard();
                return;
            }
            reconcile(level.getServer(), pokemon.getPokemon());
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> {
            dispatcher.register(Commands.literal("aventura")
                .then(Commands.literal("abandonar").executes(context -> abandon(context.getSource().getPlayerOrException())))
                .then(Commands.literal("encontro").executes(context -> {
                    var player = context.getSource().getPlayerOrException();
                    var ledger = storeFor(context.getSource().getServer());
                    var active = ledger.activeFor(player.getUUID());
                    if (active != null) {
                        player.sendSystemMessage(Component.literal("Você possui um encontro lendário ativo. Para desistir sem capturar ou derrotar o alvo, use /aventura abandonar."));
                    } else {
                        var nearest = player.level().getEntitiesOfClass(Interaction.class, player.getBoundingBox().inflate(128),
                                altar -> validAltar(altar)).stream().min(java.util.Comparator.comparingDouble(player::distanceToSqr));
                        long remaining = nearest.map(altar -> ledger.remainingMillis(altar.getUUID(), player.getUUID())).orElse(0L);
                        player.sendSystemMessage(Component.literal(remaining > 0 ?
                                "Sem encontro ativo. Recarga neste santuário: " + duration(remaining) + " de " + clockDescription() + "." :
                                "Você não possui encontro lendário ativo. As recargas contam " + clockDescription() + "."));
                    }
                    return 1;
                }))
                .then(Commands.literal("can_begin").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).then(Commands.argument("altar", EntityArgument.entity())
                    .executes(context -> {
                        var source = context.getSource();
                        Entity altar = EntityArgument.getEntity(context, "altar");
                        if (!validAltar(altar) || source.getPlayer() == null) return 0;
                        return storeFor(source.getServer()).canBegin(altar.getUUID(), source.getPlayer().getUUID()) ? 1 : 0;
                    })))
                .then(Commands.literal("resolved").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).then(Commands.argument("altar", EntityArgument.entity())
                    .executes(context -> {
                        Entity altar = EntityArgument.getEntity(context, "altar");
                        if (!validAltar(altar)) return 0;
                        return storeFor(context.getSource().getServer()).isResolved(altar.getUUID()) ? 1 : 0;
                    })))
                .then(Commands.literal("begin").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).then(Commands.argument("altar", EntityArgument.entity())
                    .then(Commands.argument("pokemon", EntityArgument.entity()).executes(context -> {
                        var source = context.getSource();
                        Entity altar = EntityArgument.getEntity(context, "altar");
                        Entity target = EntityArgument.getEntity(context, "pokemon");
                        // LegendaryStructures places some encounter command blocks far from
                        // their clickable altar (Moltres is 65 blocks above it). Keep the
                        // normal pilot altar tight while allowing the documented source
                        // coordinates for the migrated structures.
                        var tags = altar.entityTags();
                        boolean sourceStructure = tags.contains("aventura.legends_untold")
                                || tags.contains("aventura.articuno") || tags.contains("aventura.moltres")
                                || tags.contains("aventura.zapdos") || tags.contains("aventura.sky")
                                || tags.contains("aventura.mewtwo")
                                || tags.stream().anyMatch(tag -> tag.startsWith("aventura.guardian."));
                        double maxEncounterDistance = sourceStructure ? 128.0 : 5.0;
                        if (!validAltar(altar) || source.getPlayer() == null || !(target instanceof PokemonEntity pokemon)
                                || altar.level() != pokemon.level() || source.getLevel() != altar.level()
                                || altar.distanceToSqr(pokemon) > maxEncounterDistance * maxEncounterDistance
                                || !pokemon.entityTags().contains("aventura.pilot")
                                || pokemon.getPokemon().getOwnerUUID() != null || pokemon.getPokemon().isFainted()) return 0;
                        try {
                            // Opt only this ritual target into world saving and out of natural despawn.
                            pokemon.setPersistenceRequired();
                            boolean recorded = storeFor(source.getServer()).begin(new EncounterStore.Encounter(
                                    altar.getUUID(), source.getPlayer().getUUID(), pokemon.getPokemon().getUuid(),
                                    pokemon.getUUID(), source.getLevel().dimension().identifier().toString(),
                                    System.currentTimeMillis(), EncounterStore.State.ACTIVE, null));
                            if (!recorded) pokemon.discard();
                            return recorded ? 1 : 0;
                        } catch (IOException ex) {
                            LOG.error("Could not persist ritual; no relic should be charged", ex);
                            pokemon.discard();
                            return 0;
                        }
                    }))))
                .then(Commands.literal("status").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).then(Commands.argument("altar_uuid", UuidArgument.uuid())
                    .executes(context -> {
                        var entry = storeFor(context.getSource().getServer()).get(UuidArgument.getUuid(context, "altar_uuid"));
                        context.getSource().sendSuccess(() -> Component.literal(entry == null ?
                                "Nenhum encontro registrado para esse altar." : entry.toString()), false);
                        return entry == null ? 0 : 1;
                    }))));
        });
    }

    private static void sampleClock(MinecraftServer server, long nowNanos) {
        long nowMillis = net.minecraft.util.Util.getMillis();
        var idle = new java.util.HashMap<UUID, Long>();
        for (var player : server.getPlayerList().getPlayers())
            idle.put(player.getUUID(), Math.max(0L, nowMillis - player.getLastActionTime()));
        onlineClock.sample(idle.keySet(), nowNanos, idle::get);
    }

    private static String clockDescription() {
        return policy.countAfkTime() ? "tempo conectado (AFK incluído)" :
                "tempo conectado ativo (AFK após " + policy.afkTimeoutSeconds() + " s não conta)";
    }

    private static void checkpoint() {
        try { store.checkpoint(); }
        catch (IOException ex) { LOG.error("Could not checkpoint online encounter cooldowns; restart may restore a longer cooldown", ex); }
    }

    private static String duration(long millis) {
        long seconds = (millis + 999) / 1000;
        return (seconds / 3600) + "h " + ((seconds % 3600) / 60) + "min " + (seconds % 60) + "s";
    }

    private static int abandon(net.minecraft.server.level.ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        if (!policy.allowAbandon()) {
            player.sendSystemMessage(Component.literal("O abandono de encontros está desativado neste servidor.")); return 0;
        }
        var ledger = storeFor(server);
        var entry = ledger.activeFor(player.getUUID());
        if (entry == null) { player.sendSystemMessage(Component.literal("Você não possui encontro lendário ativo.")); return 0; }
        Entity target = null;
        for (ServerLevel level : server.getAllLevels()) {
            target = level.getEntity(entry.entity());
            if (target != null) break;
        }
        if (BattleRegistry.getBattleByParticipatingPlayer(player) != null
                || (target instanceof PokemonEntity pokemon && (pokemon.isBattling() || pokemon.isBusy()))) {
            player.sendSystemMessage(Component.literal("Saia da batalha ou aguarde a captura terminar antes de abandonar o encontro.")); return 0;
        }
        if (target instanceof PokemonEntity pokemon && pokemon.getPokemon().getOwnerUUID() != null) {
            reconcile(server, pokemon.getPokemon());
            player.sendSystemMessage(Component.literal("O alvo já foi capturado; o encontro foi reconciliado.")); return 0;
        }
        try {
            var abandoned = ledger.abandon(player.getUUID());
            if (abandoned == null) return 0;
            if (target instanceof PokemonEntity pokemon && pokemon.getPokemon().getUuid().equals(abandoned.pokemon())
                    && pokemon.getPokemon().getOwnerUUID() == null) pokemon.discard();
            player.sendSystemMessage(Component.literal("Encontro abandonado. Você está livre para outros santuários. Recarga deste santuário: "
                    + duration(ledger.remainingMillis(entry.altar(), player.getUUID())) + " de " + clockDescription() + "."));
            return 1;
        } catch (IOException ex) {
            LOG.error("Could not persist abandonment; keeping the original encounter", ex);
            player.sendSystemMessage(Component.literal("Não foi possível salvar o abandono. O encontro foi preservado; tente novamente depois."));
            return 0;
        }
    }

    private static boolean validAltar(Entity entity) {
        return entity instanceof Interaction && entity.entityTags().contains("aventura.altar");
    }

    private static void reconcile(MinecraftServer server, Pokemon pokemon) {
        UUID owner = pokemon.getOwnerUUID();
        // Ownership is stronger evidence than a later faint after an unsaved capture event.
        if (owner != null) resolve(server, pokemon.getUuid(), EncounterStore.State.CAPTURED, owner);
        else if (pokemon.isFainted()) resolve(server, pokemon.getUuid(), EncounterStore.State.DEFEATED, null);
    }

    private static void resolve(MinecraftServer server, UUID pokemon, EncounterStore.State state, UUID by) {
        if (server == null || server != activeServer || store == null) return;
        try { store.resolve(pokemon, state, by); }
        catch (IOException ex) { LOG.error("Could not save encounter resolution; keeping the ledger blocked", ex); }
    }
}
