package local.aventura;

import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Uses the actual RCT command, spawned entities, Fabric use event and Minecraft template transforms. */
public final class RgsGameTest {
    @GameTest(structure="aventura_test:arena", maxTicks=800, setupTicks=100)
    public void measureServerTicksWithLoadedArenas(GameTestHelper context) {
        if (!Boolean.getBoolean("aventura.perf.rgs_live")) { context.succeed(); return; }
        Fixture fixture = new Fixture(context);
        try {
            var first = fixture.player();
            var second = fixture.player();
            var arena = fixture.arena("pewter", Rotation.NONE, Mirror.NONE);
            BlockPos position = arena.world(arena.definition().initial().trigger()).offset(4, 1, 4);
            first.setPos(Vec3.atCenterOf(position));
            second.setPos(Vec3.atCenterOf(position.offset(1, 0, 0)));
            measureLiveArenaPhase(context, fixture, 1);
        } catch (RuntimeException | Error failure) {
            fixture.close(); context.fail(Component.literal(failure.toString()));
        }
    }

    private static void measureLiveArenaPhase(GameTestHelper context, Fixture fixture, int arenaCount) {
        // Allow the chunk load and server timing ring to settle before sampling.
        context.runAfterDelay(140, () -> {
            try {
                long[] samples = java.util.Arrays.stream(fixture.level.getServer().getTickTimesNanos())
                        .filter(value -> value > 0).sorted().toArray();
                require(samples.length >= 40, "Not enough completed server tick samples");
                int p95 = Math.min(samples.length - 1, (int)Math.ceil(samples.length * 0.95) - 1);
                int p99 = Math.min(samples.length - 1, (int)Math.ceil(samples.length * 0.99) - 1);
                System.out.printf(java.util.Locale.ROOT,
                        "[RGS-LIVE-PERF] arenas=%d players=%d samples=%d mspt_p50=%.3f mspt_p95=%.3f mspt_p99=%.3f mspt_max=%.3f%n",
                        arenaCount, fixture.level.players().size(), samples.length, samples[samples.length / 2] / 1e6,
                        samples[p95] / 1e6, samples[p99] / 1e6, samples[samples.length - 1] / 1e6);
                if (arenaCount == 40) { fixture.close(); context.succeed(); return; }
                int next = arenaCount == 1 ? 10 : 40;
                for (int i = arenaCount; i < next; i++) fixture.arena("pewter", Rotation.NONE, Mirror.NONE);
                measureLiveArenaPhase(context, fixture, next);
            } catch (RuntimeException | Error failure) {
                fixture.close(); context.fail(Component.literal(failure.toString()));
            }
        });
    }
    @GameTest(structure="aventura_test:arena", maxTicks=600, setupTicks=100)
    public void measureLeagueJigsawPiecesInEnd(GameTestHelper context) {
        if (!Boolean.getBoolean("aventura.perf.league")) { context.succeed(); return; }
        var level = context.getLevel().getServer().getLevel(net.minecraft.world.level.Level.END);
        try {
            require(level != null, "End level is unavailable");
            var registry = level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
            var key = net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.STRUCTURE,
                    Identifier.parse("aventura:rgs/kanto_league"));
            var holder = registry.getOrThrow(key);
            var structure = holder.value();
            var generator = level.getChunkSource().getGenerator();
            var randomState = level.getChunkSource().randomState();
            var sampler = randomState.createClimateSampler(net.minecraft.world.level.levelgen.densityfunction.SamplerContext.EMPTY_UNCACHED);
            net.minecraft.world.level.levelgen.structure.StructureStart start = null;
            int attempts = 0;
            long begin = System.nanoTime();
            for (int i = 0; i < 128; i++) {
                var pos = new net.minecraft.world.level.ChunkPos(312 + i * 7, 312 + (i % 7) * 7);
                attempts++;
                var candidate = structure.generate(holder, level.dimension(), level.registryAccess(), generator,
                        generator.getBiomeSource(), sampler, randomState, level.getStructureTemplateManager(),
                        // The test server's End biome source does not reliably include End Highlands.
                        // Force the structure's biome predicate here; this benchmark measures jigsaw
                        // expansion and per-chunk placement, while natural biome eligibility is tested
                        // separately through the world's structure set data.
                        level.getSeed(), pos, 0, level, biome -> true);
                if (candidate.isValid()) { start = candidate; break; }
            }
            long selected = System.nanoTime();
            require(start != null, "No valid League start in sampled End chunks");
            var box = start.getBoundingBox();
            List<Long> generation = new ArrayList<>(), placement = new ArrayList<>();
            for (int x = box.minX() >> 4; x <= box.maxX() >> 4; x++) {
                for (int z = box.minZ() >> 4; z <= box.maxZ() >> 4; z++) {
                    var chunk = new net.minecraft.world.level.ChunkPos(x, z);
                    long mark = System.nanoTime();
                    level.getChunk(x, z);
                    generation.add(System.nanoTime() - mark);
                    var slice = new net.minecraft.world.level.levelgen.structure.BoundingBox(
                            chunk.getMinBlockX(), level.getMinY(), chunk.getMinBlockZ(),
                            chunk.getMaxBlockX(), level.getMaxY(), chunk.getMaxBlockZ());
                    mark = System.nanoTime();
                    start.placeInChunk(level, level.structureManager(), generator, level.getRandom(), slice, chunk);
                    placement.add(System.nanoTime() - mark);
                }
            }
            generation.sort(Long::compare); placement.sort(Long::compare);
            int p95 = Math.min(placement.size() - 1, (int)Math.ceil(placement.size() * 0.95) - 1);
            System.out.printf(java.util.Locale.ROOT,
                    "[LEAGUE-JIGSAW-PERF] attempts=%d start_ms=%.2f chunks=%d end_new_chunk_p95_ms=%.2f end_new_chunk_max_ms=%.2f piece_p50_ms=%.2f piece_p95_ms=%.2f piece_max_ms=%.2f%n",
                    attempts, (selected - begin) / 1e6, placement.size(), generation.get(p95) / 1e6,
                    generation.getLast() / 1e6, placement.get(placement.size() / 2) / 1e6,
                    placement.get(p95) / 1e6, placement.getLast() / 1e6);
            context.succeed();
        } catch (Exception ex) { throw new AssertionError(ex); }
    }
    @GameTest(structure="aventura_test:arena", maxTicks=400, setupTicks=100)
    public void measureLeagueChunkSlicesInEnd(GameTestHelper context) {
        if (!Boolean.getBoolean("aventura.perf.league")) { context.succeed(); return; }
        var level = context.getLevel().getServer().getLevel(net.minecraft.world.level.Level.END);
        try {
            require(level != null, "End level is unavailable");
            var template = level.getServer().getStructureTemplateManager()
                    .get(Identifier.parse("aventura:rgs/kanto_league")).orElseThrow();
            BlockPos origin = new BlockPos(5000, 64, 5000);
            List<Long> generation = new ArrayList<>(), placement = new ArrayList<>(), loaded = new ArrayList<>();
            for (int x = origin.getX() >> 4; x <= (origin.getX() + 72) >> 4; x++) {
                for (int z = origin.getZ() >> 4; z <= (origin.getZ() + 77) >> 4; z++) {
                    long started = System.nanoTime();
                    level.getChunk(x, z);
                    generation.add(System.nanoTime() - started);
                    started = System.nanoTime();
                    level.getChunk(x, z);
                    loaded.add(System.nanoTime() - started);
                    var bounds = new net.minecraft.world.level.levelgen.structure.BoundingBox(
                            x * 16, level.getMinY(), z * 16, x * 16 + 15, level.getMaxY(), z * 16 + 15);
                    started = System.nanoTime();
                    template.placeInWorld(level, origin, origin, new StructurePlaceSettings().setBoundingBox(bounds),
                            level.getRandom(), 2);
                    placement.add(System.nanoTime() - started);
                }
            }
            generation.sort(Long::compare); placement.sort(Long::compare); loaded.sort(Long::compare);
            int p95 = Math.min(placement.size() - 1, (int)Math.ceil(placement.size() * 0.95) - 1);
            System.out.printf(java.util.Locale.ROOT,
                    "[LEAGUE-CHUNK-PERF] chunks=%d end_new_chunk_p95_ms=%.2f end_new_chunk_max_ms=%.2f loaded_chunk_p95_ms=%.3f slice_p50_ms=%.2f slice_p95_ms=%.2f slice_max_ms=%.2f%n",
                    placement.size(), generation.get(p95) / 1e6, generation.getLast() / 1e6,
                    loaded.get(p95) / 1e6, placement.get(placement.size() / 2) / 1e6,
                    placement.get(p95) / 1e6, placement.getLast() / 1e6);
            context.succeed();
        } catch (Exception ex) { throw new AssertionError(ex); }
    }
    @GameTest(structure="aventura_test:arena", maxTicks=400, setupTicks=100)
    public void measureLeaguePlacementInDisposableWorld(GameTestHelper context) {
        if (!Boolean.getBoolean("aventura.perf.league")) { context.succeed(); return; }
        var level = context.getLevel();
        var runtime = Runtime.getRuntime();
        try {
            var template = level.getServer().getStructureTemplateManager()
                    .get(Identifier.parse("aventura:rgs/kanto_league")).orElseThrow();
            BlockPos origin = new BlockPos(5000, 64, 5000);
            long beforeMemory = runtime.totalMemory() - runtime.freeMemory();
            long started = System.nanoTime();
            for (int x = origin.getX() >> 4; x <= (origin.getX() + 72) >> 4; x++)
                for (int z = origin.getZ() >> 4; z <= (origin.getZ() + 77) >> 4; z++) level.getChunk(x, z);
            long generated = System.nanoTime();
            require(template.placeInWorld(level, origin, origin, new StructurePlaceSettings(), level.getRandom(), 2),
                    "League template could not be placed");
            long placed = System.nanoTime();
            long afterMemory = runtime.totalMemory() - runtime.freeMemory();
            System.out.printf(java.util.Locale.ROOT,
                    "[LEAGUE-PERF] fresh_chunks_ms=%.1f direct_template_placement_ms=%.1f heap_delta_mib=%.1f%n",
                    (generated - started) / 1e6, (placed - generated) / 1e6, (afterMemory - beforeMemory) / 1048576.0);
            context.succeed();
        } catch (Exception ex) { throw new AssertionError(ex); }
    }
    @GameTest(structure="aventura_test:arena", maxTicks=400, setupTicks=100)
    public void measureControllerWithLoadedArenas(GameTestHelper context) {
        var level = context.getLevel();
        var controller = RgsController.forServer(level.getServer());
        List<Marker> markers = new ArrayList<>();
        try {
            for (int count : new int[]{1, 10, 40}) {
                int present = markers.size() / 3;
                for (int i = present; i < count; i++) {
                    BlockPos base = context.absolutePos(new BlockPos(16 + (i % 8) * 4, 3, 16 + (i / 8) * 4));
                    for (String role : List.of("root", "axis_x", "axis_z")) {
                        BlockPos pos = base.offset(role.equals("axis_x") ? 1 : 0, 0, role.equals("axis_z") ? 1 : 0);
                        level.getChunk(pos);
                        Marker marker = new Marker(BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse("minecraft:marker")), level);
                        marker.addTag("aventura.rgs.v1." + role + ".pewter");
                        marker.setPos(Vec3.atCenterOf(pos));
                        require(level.addFreshEntity(marker), "Could not add benchmark marker");
                        controller.loaded(marker);
                        markers.add(marker);
                    }
                }
                for (int i = 0; i < 50; i++) controller.tick();
                long[] samples = new long[200];
                for (int i = 0; i < samples.length; i++) {
                    long start = System.nanoTime();
                    controller.tick();
                    samples[i] = System.nanoTime() - start;
                }
                // Reproduce the old marker-wide scan only. It excludes all
                // other controller work, so it is not a full old-tick time.
                List<Marker> roots = markers.stream()
                        .filter(m -> m.entityTags().contains("aventura.rgs.v1.root.pewter")).toList();
                for (int i = 0; i < 50; i++) legacyMarkerScan(roots, markers);
                long[] legacy = new long[200];
                for (int i = 0; i < legacy.length; i++) {
                    long start = System.nanoTime();
                    legacyMarkerScan(roots, markers);
                    legacy[i] = System.nanoTime() - start;
                }
                java.util.Arrays.sort(samples);
                java.util.Arrays.sort(legacy);
                System.out.printf(java.util.Locale.ROOT,
                        "[RGS-PERF] arenas_added=%d players=%d controller_p50_ms=%.4f controller_p95_ms=%.4f controller_max_ms=%.4f legacy_marker_scan_p50_ms=%.4f legacy_marker_scan_p95_ms=%.4f%n",
                        count, level.players().size(), samples[100] / 1e6, samples[190] / 1e6, samples[199] / 1e6,
                        legacy[100] / 1e6, legacy[190] / 1e6);
            }
            context.succeed();
        } catch (Exception ex) { throw new AssertionError(ex); }
        finally {
            for (Marker marker : markers) { controller.unloaded(marker); marker.discard(); }
        }
    }

    private static void legacyMarkerScan(List<Marker> roots, List<Marker> markers) {
        for (Marker root : roots) {
            var nearby = markers.stream().filter(m -> !m.isRemoved() && m.level() == root.level()
                    && m.position().distanceToSqr(root.position()) <= 1.1 * 1.1).toList();
            var xs = nearby.stream().filter(m -> m.entityTags().contains("aventura.rgs.v1.axis_x.pewter")).toList();
            var zs = nearby.stream().filter(m -> m.entityTags().contains("aventura.rgs.v1.axis_z.pewter")).toList();
            require(xs.size() == 1 && zs.size() == 1, "Legacy benchmark basis is invalid");
        }
    }
    @GameTest(structure="aventura_test:arena", maxTicks=100, setupTicks=100)
    public void basisCacheInvalidatesWhenMarkerUnloadsAndReloads(GameTestHelper context) {
        try (Fixture f = new Fixture(context)) {
            var arena = f.arena("pewter", Rotation.CLOCKWISE_90, Mirror.NONE);
            Marker axis = f.markers.stream().filter(m -> m.entityTags().contains("aventura.rgs.v1.axis_x.pewter"))
                    .findFirst().orElseThrow();
            require(f.controller.resolve(arena.root()) != null, "Initial basis missing");
            f.controller.unloaded(axis);
            require(f.controller.resolve(arena.root()) == null, "Unloaded axis remained cached");
            f.controller.loaded(axis);
            var restored = f.controller.resolve(arena.root());
            require(restored != null && restored.world(restored.definition().initial().trigger())
                    .equals(arena.world(arena.definition().initial().trigger())), "Reload changed arena rotation");
            Vec3 original = axis.position();
            axis.setPos(original.add(32, 0, 0));
            require(f.controller.resolve(arena.root()) == null, "Moved axis remained cached");
            axis.setPos(original);
            require(f.controller.resolve(arena.root()) != null, "Returned axis was not reindexed");
            context.succeed();
        } catch (Exception ex) { throw new AssertionError(ex); }
    }

    @GameTest(structure="aventura_test:arena", maxTicks=300, setupTicks=100)
    public void pressurePlateFindsNearbyPlayerAmongManyPlayers(GameTestHelper context) {
        try (Fixture f = new Fixture(context)) {
            var arena = f.arena("pewter", Rotation.NONE, Mirror.NONE);
            BlockPos plate = arena.world(arena.definition().initial().trigger());
            for (int i = 0; i < 8; i++) {
                var player = f.player();
                player.setPos(plate.getX() + 24.5 + i, plate.getY(), plate.getZ() + 24.5);
            }
            var nearby = f.player();
            nearby.setPos(plate.getX() + 0.5, plate.getY(), plate.getZ() + 0.5);
            var secondNearby = f.player();
            secondNearby.setPos(plate.getX() + 0.5, plate.getY(), plate.getZ() + 0.5);
            var state = f.level.getBlockState(plate);
            require(state.hasProperty(BlockStateProperties.POWERED), "Expected powered pressure plate");
            f.block(plate, state.setValue(BlockStateProperties.POWERED, true));
            f.controller.tick();
            var entry = f.controller.store().get(arena.root().getUUID());
            require(entry != null && entry.initialConsumed(), "Nearby player did not activate the arena");
            require(entry.owner().equals(nearby.getUUID()), "Player ordering changed when two players used the plate");
            context.succeed();
        } catch (Exception ex) { throw new AssertionError(ex); }
    }
    private static final AtomicInteger SITE = new AtomicInteger();

    @GameTest(structure="aventura_test:arena", maxTicks=200, setupTicks=100)
    public void reviewedPositionsAndAllControlSupportsLoad(GameTestHelper context) {
        ServerLevel level=context.getLevel();
        try (var input=RgsGameTest.class.getResourceAsStream("/rgs/source-oracle.json")) {
            var oracle=JsonParser.parseReader(new InputStreamReader(input)).getAsJsonObject();
            int found=0;
            for (String section:List.of("cells","supports")) for (var value:oracle.getAsJsonArray(section)) {
                var row=value.getAsJsonArray();
                var template=level.getServer().getStructureTemplateManager()
                        .get(Identifier.parse("aventura:rgs/"+row.get(0).getAsString())).orElseThrow();
                var expected=new BlockPos(row.get(1).getAsInt(),row.get(2).getAsInt(),row.get(3).getAsInt());
                var block=BuiltInRegistries.BLOCK.getValue(Identifier.parse(row.get(4).getAsString()));
                require(template.filterBlocks(BlockPos.ZERO,new StructurePlaceSettings(),block)
                        .stream().anyMatch(cell->cell.pos().equals(expected) && (section.equals("supports") || cell.nbt()==null)),
                        "Reviewed RGS replacement/support differs at "+row);
                found++;
            }
            require(found==335,"Expected 288 replacements and 47 supports");
            for (var spec:RgsDefinitions.load().values()) {
                var template=level.getServer().getStructureTemplateManager()
                        .get(Identifier.parse("aventura:rgs/"+spec.template())).orElseThrow();
                for (var block:List.of(Blocks.COMMAND_BLOCK,Blocks.CHAIN_COMMAND_BLOCK,Blocks.REPEATING_COMMAND_BLOCK))
                    require(template.filterBlocks(BlockPos.ZERO,new StructurePlaceSettings(),block).isEmpty(),"Command block survived");
            }
            context.succeed();
        } catch (Exception ex) { throw new AssertionError(ex); }
    }

    @GameTest(structure="aventura_test:arena", maxTicks=200, setupTicks=100)
    public void allThirteenArenasSummonRealRctAndChargeTheCorrectGem(GameTestHelper context) {
        try (Fixture f=new Fixture(context)) {
            ServerPlayer player=f.player();
            for (var spec:RgsDefinitions.load().values()) {
                var arena=f.arena(spec.key(),Rotation.NONE,Mirror.NONE);
                player.setPos(Vec3.atCenterOf(arena.world(spec.initial().trigger())));
                require(f.controller.challenge(player,arena,true)==RgsController.Result.SUCCESS,"Initial summon failed for "+spec.key());
                Entity trainer=f.trainer(arena);
                require(trainer.getClass().getMethod("getTrainerId").invoke(trainer).equals(spec.initial().trainer()),"Initial RCT ID differs");
                BlockPos target=arena.world(spec.initial().spawn());
                require(trainer.position().distanceToSqr(new Vec3(target.getX()+0.5,target.getY(),target.getZ()+0.5))<0.001,"Initial height/position differs");
                require(trainer instanceof Mob mob && mob.isPersistenceRequired() && trainer.shouldBeSaved(),"Leader is not saved by RCT");
                var slow=((LivingEntity)trainer).getEffect(MobEffects.SLOWNESS);
                require(slow!=null && slow.getAmplifier()==100 && slow.isInfiniteDuration(),"Initial slowness missing");
                require(slow.isVisible()==!spec.initial().hideParticles(),"Source slowness particle flag changed");
                require(f.level.getBlockState(arena.world(spec.initial().trigger())).isAir(),"Initial plate was not consumed");
                // Actual entity removal event releases only this arena's trainer binding.
                trainer.discard();
                require(f.controller.store().get(arena.root().getUUID()).trainer()==null,"Entity removal did not release its arena");
                player.getInventory().clearContent();
                var gem=new ItemStack(BuiltInRegistries.ITEM.getValue(spec.rematch().gem()),2);
                gem.set(DataComponents.CUSTOM_NAME,Component.literal("RGS payment receipt"));
                player.getInventory().setItem(4,gem);
                f.click(player,arena);
                require(gem.getCount()==1,"Revanche did not charge exactly one matching gem for "+spec.key());
                Entity second=f.trainer(arena);
                BlockPos expected=arena.world(spec.rematch().spawn());
                require(second.position().distanceToSqr(new Vec3(expected.getX()+0.5,expected.getY(),expected.getZ()+0.5))<0.001,"Rematch height/position differs for "+spec.key());
                require(second.getClass().getMethod("getTrainerId").invoke(second).equals(spec.rematch().trainer()),"Rematch trainer ID differs");
                require(f.controller.store().get(arena.root().getUUID()).initialConsumed(),"Rematch reset initial progress");
                second.discard();
            }
            context.succeed();
        } catch (Exception ex) { throw new AssertionError(ex); }
    }

    @GameTest(structure="aventura_test:arena", maxTicks=200, setupTicks=100)
    public void clickedPlayerAndArenaStayIsolatedAndPoweredButtonsDoNotDoubleCharge(GameTestHelper context) {
        try (Fixture f=new Fixture(context)) {
            var first=f.player();var bystander=f.player();var arena=f.arena("pewter",Rotation.CLOCKWISE_90,Mirror.FRONT_BACK);
            var gemId=arena.definition().rematch().gem();
            first.getInventory().setItem(0,new ItemStack(BuiltInRegistries.ITEM.getValue(gemId),3));
            bystander.getInventory().setItem(0,new ItemStack(BuiltInRegistries.ITEM.getValue(gemId),7));
            bystander.setPos(Vec3.atCenterOf(arena.world(arena.definition().rematch().trigger())));
            f.click(first,arena);
            require(first.getInventory().getItem(0).getCount()==2,"Actual clicker was not charged");
            require(bystander.getInventory().getItem(0).getCount()==7,"Nearby spectator was charged");
            UUID trainer=f.trainer(arena).getUUID();
            f.click(first,arena);
            require(first.getInventory().getItem(0).getCount()==2 && f.trainer(arena).getUUID().equals(trainer),"Powered button repeated transaction");
            // A second arena of the same gym uses another persistent anchor UUID.
            var other=f.arena("pewter",Rotation.COUNTERCLOCKWISE_90,Mirror.NONE);
            f.click(bystander,other);
            require(bystander.getInventory().getItem(0).getCount()==6,"Second arena was incorrectly locked by the first");
            require(!f.trainer(other).getUUID().equals(trainer),"Different structures shared a trainer");
            context.succeed();
        }
    }

    @GameTest(structure="aventura_test:arena", maxTicks=200, setupTicks=100)
    public void rematchAllowsCarpetButNotSolidObstruction(GameTestHelper context) {
        try (Fixture f=new Fixture(context)) {
            var player=f.player(); var arena=f.arena("league.bruno",Rotation.NONE,Mirror.NONE);
            var gem=new ItemStack(BuiltInRegistries.ITEM.getValue(arena.definition().rematch().gem()),2);
            player.getInventory().setItem(0,gem);
            BlockPos spawn=arena.world(arena.definition().rematch().spawn());
            f.level.setBlock(spawn,BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:white_carpet")).defaultBlockState(),3);
            f.click(player,arena);
            require(gem.getCount()==1,"Carpet rejected a valid rematch");
            require(Math.abs(f.trainer(arena).getY()-(spawn.getY()+0.0625))<0.001,
                    "Trainer did not stand on the carpet");
            context.succeed();
        }
    }

    @GameTest(structure="aventura_test:arena", maxTicks=200, setupTicks=100)
    public void blockedAndMissingGemDoNotConsumeAnything(GameTestHelper context) {
        try (Fixture f=new Fixture(context)) {
            var player=f.player();var arena=f.arena("league.lorelei",Rotation.NONE,Mirror.NONE);
            f.click(player,arena);
            require(f.controller.store().get(arena.root().getUUID())==null,"Missing gem still summoned a trainer");
            f.resetButton(arena);
            var gem=new ItemStack(BuiltInRegistries.ITEM.getValue(arena.definition().rematch().gem()),2);
            player.getInventory().setItem(0,gem);
            f.level.setBlock(arena.world(arena.definition().rematch().spawn()).above(),Blocks.STONE.defaultBlockState(),3);
            f.click(player,arena);
            require(gem.getCount()==2 && f.controller.store().get(arena.root().getUUID())==null,"Blocked spawn consumed payment");
            context.succeed();
        }
    }

    @GameTest(structure="aventura_test:arena", maxTicks=200, setupTicks=100)
    public void failedLedgerWriteRollsBackRealTrainerAndExactItemComponents(GameTestHelper context) {
        try (Fixture f=new Fixture(context)) {
            var player=f.player();var arena=f.arena("cerulean",Rotation.NONE,Mirror.NONE);
            var blocker=Files.createTempFile("rgs-unwritable-parent-", ".txt");
            var faulty=new RgsController(new RgsArenaStore(blocker.resolve("rgs.json")),new RgsTrainerGateway.Rct());
            var gem=new ItemStack(BuiltInRegistries.ITEM.getValue(arena.definition().rematch().gem()),2);
            gem.set(DataComponents.CUSTOM_NAME,Component.literal("Keep this component"));
            player.getInventory().setItem(5,gem);
            player.setPos(Vec3.atCenterOf(arena.world(arena.definition().rematch().trigger())).add(0,0,1));
            require(faulty.challenge(player,arena,false)==RgsController.Result.FAILED,"Fault injection did not reach ledger write");
            var restored=player.getInventory().getItem(5);
            require(restored.getCount()==2 && Component.literal("Keep this component").equals(restored.get(DataComponents.CUSTOM_NAME)),"Rollback lost gem or components");
            require(f.level.getEntitiesOfClass(Entity.class,new AABB(arena.root().blockPosition()).inflate(35),
                    e->e.entityTags().contains("aventura.rgs.arena."+arena.root().getUUID())).isEmpty(),"Failed transaction leaked an RCT trainer");
            require(faulty.store().get(arena.root().getUUID())==null,"Failed disk write committed arena in memory");
            Files.delete(blocker);
            f.click(player,arena);
            require(f.controller.store().get(arena.root().getUUID())!=null,"Failure prevented a subsequent valid retry");
            context.succeed();
        } catch(Exception ex) { throw new AssertionError(ex); }
    }

    @GameTest(structure="aventura_test:arena", maxTicks=200, setupTicks=100)
    public void everyArenaButtonResolvesAcrossAllEightOrientations(GameTestHelper context) {
        try(Fixture f=new Fixture(context)) {
            var player=f.player();int count=0;
            for(var spec:RgsDefinitions.load().values()) for(var mirror:List.of(Mirror.NONE,Mirror.FRONT_BACK))
                for(var rotation:Rotation.values()) {
                    var arena=f.arena(spec.key(),rotation,mirror);
                    BlockPos expected=f.currentBase.offset(StructureTemplate.transform(spec.rematch().trigger(),mirror,rotation,BlockPos.ZERO));
                    require(arena.world(spec.rematch().trigger()).equals(expected),"Transformed button mismatch");
                    f.click(player,arena); // no gem: identify the real rotated button, but never spawn/charge.
                    require(f.level.getBlockState(expected).getValue(BlockStateProperties.POWERED),"Rotated/mirrored button did not activate");
                    require(f.controller.store().get(arena.root().getUUID())==null,"No-gem rotated button summoned");
                    count++;
                }
            require(count==104,"Missing arena/orientation combinations");context.succeed();
        }
    }

    @GameTest(structure="aventura_test:arena", maxTicks=200, setupTicks=100)
    public void elevatorsMoveOnlyOccupantsToSourceDestinationsAndRejectObstruction(GameTestHelper context) {
        try(Fixture f=new Fixture(context)) {
            var player=f.player();var bystander=f.player();int count=0;
            for(var key:List.of("league.lorelei","league.bruno","league.agatha","league.lance","league.champion")) {
                var arena=f.arena(key,Rotation.CLOCKWISE_90,Mirror.FRONT_BACK);
                var lift=arena.definition().lift();BlockPos plate=arena.world(lift.trigger());
                f.level.setBlock(plate,f.level.getBlockState(plate).setValue(BlockStateProperties.POWERED,true),2);
                Vec3 from=new Vec3(plate.getX()+0.5,plate.getY()+0.1,plate.getZ()+0.5);
                Vec3 expected=arena.world(lift.destination());
                player.setPos(from);bystander.setPos(from.add(1.1,0,0));Vec3 spectator=bystander.position();
                f.controller.tick();
                require(player.position().distanceToSqr(expected)<0.001,"Wrong elevator destination for "+key);
                require(bystander.position().equals(spectator),"Elevator moved the nearest bystander");
                player.setPos(from);f.controller.tick();
                require(player.position().distanceToSqr(from)<0.001,"Held plate repeated without a new entry");
                player.setPos(from.add(3,0,0));f.controller.tick();player.setPos(from);
                f.level.setBlock(BlockPos.containing(expected).above(),Blocks.STONE.defaultBlockState(),3);
                f.controller.tick();
                require(player.position().distanceToSqr(from)<0.001,"Blocked target still teleported player");
                player.setPos(from.add(3,0,0));f.controller.tick();
                f.level.setBlock(BlockPos.containing(expected).above(),Blocks.AIR.defaultBlockState(),3);
                player.setPos(from);f.controller.tick();
                require(player.position().distanceToSqr(expected)<0.001,"Unblocked elevator could not retry");
                player.setPos(from.add(10,0,0));count++;
            }
            require(count==5,"Missing elevator cases");context.succeed();
        }
    }

    private static void require(boolean condition,String message) { if(!condition)throw new AssertionError(message); }


    private static final class Fixture implements AutoCloseable {
        final ServerLevel level;
        final RgsController controller;
        final List<Marker> markers=new ArrayList<>();
        final List<ServerPlayer> players=new ArrayList<>();
        final List<EmbeddedChannel> channels=new ArrayList<>();
        final List<BlockPos> touched=new ArrayList<>();
        final Set<net.minecraft.world.level.ChunkPos> forced=new java.util.HashSet<>();
        BlockPos currentBase;
        Fixture(GameTestHelper context){level=context.getLevel();controller=RgsController.forServer(level.getServer());}
        ServerPlayer player(){
            var profile=new GameProfile(UUID.randomUUID(),"rgs"+UUID.randomUUID().toString().substring(0,10));
            var cookie=CommonListenerCookie.createInitial(profile,false);
            var player=new ServerPlayer(level.getServer(),level,profile,cookie.clientInformation());
            var connection=new Connection(PacketFlow.SERVERBOUND);channels.add(new EmbeddedChannel(connection));
            level.getServer().getPlayerList().placeNewPlayer(connection,player,cookie);players.add(player);return player;
        }
        void block(BlockPos pos,net.minecraft.world.level.block.state.BlockState state){touched.add(pos);level.setBlock(pos,state,2);}
        RgsController.Arena arena(String key,Rotation rotation,Mirror mirror){
            var spec=RgsDefinitions.load().get(key);int index=SITE.getAndIncrement();
            // Test sites are outside the framework structures and never overlap each other.
            currentBase=new BlockPos(2000+(index%16)*96,40,2000+(index/16)*96);
            java.util.function.Function<BlockPos,BlockPos> transform=p->currentBase.offset(StructureTemplate.transform(p,mirror,rotation,BlockPos.ZERO));
            for (var c:List.of(spec.initial(),spec.rematch())) {
                force(transform.apply(c.trigger()));force(transform.apply(c.spawn()));
            }
            force(transform.apply(spec.origin()));force(transform.apply(spec.origin().offset(1,0,1)));
            if (spec.lift()!=null) force(transform.apply(spec.lift().trigger()));
            level.getChunkSource().tick(()->true,false);
            Marker root=null;
            for(var role:List.of("root","axis_x","axis_z")){
                BlockPos local=spec.origin().offset(role.equals("axis_x")?1:0,0,role.equals("axis_z")?1:0);
                var marker=new Marker(BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse("minecraft:marker")),level);
                marker.addTag("aventura.rgs.v1."+role+"."+key);
                marker.setPos(Vec3.atCenterOf(transform.apply(local)));
                level.getChunk(marker.blockPosition());
                require(level.addFreshEntity(marker),"World rejected RGS basis entity");
                // GameTest spawns entities without the normal chunk-load callback.
                controller.loaded(marker);
                markers.add(marker);
                if(role.equals("root"))root=marker;
            }
            var arena=controller.resolve(root);
            require(arena!=null,"Could not resolve arena basis at "+root.position());
            var triggerPositions=new java.util.HashSet<BlockPos>();
            for(var c:List.of(spec.initial(),spec.rematch()))triggerPositions.add(arena.world(c.trigger()));
            if(spec.lift()!=null)triggerPositions.add(arena.world(spec.lift().trigger()));
            for(var c:List.of(spec.initial(),spec.rematch())){
                BlockPos trigger=arena.world(c.trigger());block(trigger.below(),Blocks.STONE.defaultBlockState());
                var state=BuiltInRegistries.BLOCK.getValue(c.block()).defaultBlockState();
                if(state.hasProperty(BlockStateProperties.ATTACH_FACE))state=state.setValue(BlockStateProperties.ATTACH_FACE,AttachFace.FLOOR);
                block(trigger,state);BlockPos spawn=arena.world(c.spawn());
                if(!triggerPositions.contains(spawn.below()))block(spawn.below(),Blocks.STONE.defaultBlockState());
                if(!triggerPositions.contains(spawn))block(spawn,Blocks.AIR.defaultBlockState());
                if(!triggerPositions.contains(spawn.above()))block(spawn.above(),Blocks.AIR.defaultBlockState());
            }
            if(spec.lift()!=null){
                BlockPos plate=arena.world(spec.lift().trigger());block(plate.below(),Blocks.STONE.defaultBlockState());
                block(plate,Blocks.POLISHED_BLACKSTONE_PRESSURE_PLATE.defaultBlockState());
                BlockPos target=BlockPos.containing(arena.world(spec.lift().destination()));
                block(target.below(),Blocks.STONE.defaultBlockState());block(target.above(),Blocks.AIR.defaultBlockState());
            }
            return arena;
        }
        void force(BlockPos p){
            var chunk=net.minecraft.world.level.ChunkPos.containing(p);
            if(forced.add(chunk)){level.setChunkForced(chunk.x(),chunk.z(),true);level.getChunk(p);}
        }
        void resetButton(RgsController.Arena arena){BlockPos p=arena.world(arena.definition().rematch().trigger());level.setBlock(p,level.getBlockState(p).setValue(BlockStateProperties.POWERED,false),2);}
        void click(ServerPlayer player,RgsController.Arena arena){
            BlockPos p=arena.world(arena.definition().rematch().trigger());player.setPos(Vec3.atCenterOf(p).add(0,0,1));
            var hit=new BlockHitResult(Vec3.atCenterOf(p),Direction.UP,p,false);
            // Invoke the exact callback body: GameTest's embedded player is not driven
            // through Minecraft's packet interaction pipeline.
            var result=controller.use(player,InteractionHand.MAIN_HAND,hit);
            require(result.consumesAction(),"RGS did not handle its own button at "+p+" state="
                    +BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock())+" arena="+arena.world(arena.definition().rematch().trigger())
                    +" resolved="+(controller.resolve(arena.root())!=null)+" playerLevel="+player.level().dimension().identifier()
                    +" rootLevel="+arena.root().level().dimension().identifier());
        }
        Entity trainer(RgsController.Arena arena){
            var entry=controller.store().get(arena.root().getUUID());require(entry!=null && entry.trainer()!=null,"Arena has no trainer receipt");
            var e=level.getEntityInAnyDimension(entry.trainer());require(e!=null,"Receipt points to an absent entity");return e;
        }
        @Override public void close(){
            for(Marker root:markers) if(root.entityTags().stream().anyMatch(t->t.startsWith("aventura.rgs.v1.root."))){
                var entry=controller.store().get(root.getUUID());if(entry!=null && entry.trainer()!=null){var e=level.getEntityInAnyDimension(entry.trainer());if(e!=null)e.discard();}
            }
            markers.forEach(Entity::discard);touched.forEach(p->level.setBlock(p,Blocks.AIR.defaultBlockState(),2));
            for(var c:forced)level.setChunkForced(c.x(),c.z(),false);
            for(var p:players){level.getServer().getPlayerList().remove(p);p.discard();}channels.forEach(EmbeddedChannel::close);
        }
    }
}
