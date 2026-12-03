package local.aventura;

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity;
import com.mojang.authlib.GameProfile;
import com.cobblemon.mod.common.api.fossil.Fossils;
import com.cobblemon.mod.common.api.drop.ItemDropEntry;
import com.cobblemon.mod.common.api.pokemon.PokemonSpecies;
import com.cobblemon.mod.common.api.spawning.CobblemonSpawnPools;
import com.cobblemon.mod.common.api.spawning.SpawnCause;
import com.cobblemon.mod.common.api.spawning.SpawningZone;
import com.cobblemon.mod.common.api.spawning.detail.PokemonSpawnDetail;
import com.cobblemon.mod.common.api.spawning.influence.SpawningInfluence;
import com.cobblemon.mod.common.api.spawning.position.GroundedSpawnablePosition;
import com.cobblemon.mod.common.api.spawning.spawner.BasicSpawner;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.advancements.triggers.PlayerTrigger;
import net.minecraft.advancements.predicates.entity.EntityPredicate;
import net.minecraft.advancements.predicates.entity.EntitySubPredicate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.placement.AbstractSpreadingStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.storage.loot.predicates.AllOfCondition;
import net.minecraft.world.level.storage.loot.predicates.LootItemEntityPropertyCondition;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Executes the shipped datapack, not a Java reimplementation of the ritual. */
public final class AltarGameTest {
    @GameTest(structure = "aventura_test:arena", maxTicks = 80)
    public void legendaryStructuresEncounterPiecesLoadCurrentCobblemonPokemon(GameTestHelper context) {
        Fixture f = new Fixture(context);
        String[] pieces = {
                "ice_cave_spawns_dewgong=34", "ice_cave_spawns_golbat=36", "ice_cave_spawns_golduck=39",
                "ice_cave_spawns_jynx=38", "ice_cave_spawns_psyduck=31", "ice_cave_spawns_seel=29",
                "ice_cave_spawns_shellder=34", "ice_cave_spawns_slowbro=40", "ice_cave_spawns_slowpoke=31",
                "mesa_peak_spawns_arbok=41", "mesa_peak_spawns_cubone=33", "mesa_peak_spawns_geodude=31",
                "mesa_peak_spawns_graveler=36", "mesa_peak_spawns_magmar=37", "mesa_peak_spawns_marowak=40",
                "mesa_peak_spawns_onix=36", "mesa_peak_spawns_rhyhorn=33", "mesa_peak_spawns_sandslash=41",
                "power_plant_spawns_electabuzz=36", "power_plant_spawns_electrode=40", "power_plant_spawns_grimer=33",
                "power_plant_spawns_magnemite=34", "power_plant_spawns_magneton=38", "power_plant_spawns_muk=37",
                "power_plant_spawns_pikachu=30", "power_plant_spawns_voltorb=33",
                "sky_pillar_spawns_baltoy=42", "sky_pillar_spawns_claydol=53", "sky_pillar_spawns_golbat=44",
                "sky_pillar_spawns_mawile=50", "sky_pillar_spawns_sableye=48", "sky_pillar_spawns_zubat=39"
        };
        var manager = f.level.getServer().getStructureTemplateManager();
        try {
            for (int i = 0; i < pieces.length; i++) {
                String[] entry = pieces[i].split("=");
                String path = entry[0];
                int expectedLevel = Integer.parseInt(entry[1]);
                BlockPos origin = BlockPos.containing(context.absoluteVec(
                        new Vec3(4 + (i % 6) * 5 + 0.5, 6, 4 + (i / 6) * 5 + 0.5)));
                var template = manager.get(Identifier.parse("aventura:" + path.substring(0, path.lastIndexOf('_'))
                        + "/" + path));
                // The parent folder is the pool name, which is everything before the species suffix.
                if (template.isEmpty()) {
                    String pool = path.substring(0, path.indexOf("_spawns_") + "_spawns".length());
                    template = manager.get(Identifier.parse("aventura:" + pool + "/" + path));
                }
                require(template.isPresent(), "Imported encounter piece did not load: " + path);
                if (i == 0) {
                    try {
                        var entityInfosField = template.orElseThrow().getClass().getDeclaredField("entityInfoList");
                        entityInfosField.setAccessible(true);
                        Object entityInfo = ((List<?>) entityInfosField.get(template.orElseThrow())).getFirst();
                        var rawEntity = (net.minecraft.nbt.CompoundTag) entityInfo.getClass().getField("nbt").get(entityInfo);
                        var pokemonNbt = rawEntity.getCompoundOrEmpty("Pokemon");
                        var ops = f.level.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE);
                        var decoded = com.cobblemon.mod.common.pokemon.Pokemon.Companion.getCODEC().parse(ops, pokemonNbt);
                        require(decoded.result().isPresent(), "Cobblemon codec rejected restored Pokémon: "
                                + decoded.error().map(error -> error.message()).orElse("no codec result"));
                    } catch (ReflectiveOperationException error) {
                        throw new AssertionError("Could not inspect restored encounter payload", error);
                    }
                }
                require(template.orElseThrow().placeInWorld(f.level, origin, origin,
                                new StructurePlaceSettings(), f.level.getRandom(), 2),
                        "Imported encounter piece could not be placed: " + path);
                List<PokemonEntity> spawned = f.level.getEntitiesOfClass(PokemonEntity.class,
                        new AABB(origin).inflate(2));
                require(spawned.size() == 1, "Encounter piece did not create exactly one Pokemon: " + path
                        + " (found " + spawned.size() + ")");
                PokemonEntity pokemon = spawned.getFirst();
                String expectedSpecies = path.substring(path.lastIndexOf('_') + 1);
                require(pokemon.getPokemon().getSpecies().getName().equalsIgnoreCase(expectedSpecies),
                        "Encounter piece spawned the wrong species for " + path + ": "
                                + pokemon.getPokemon().getSpecies().getName());
                require(pokemon.getPokemon().getLevel() == expectedLevel,
                        "Encounter piece changed the level of " + path + " to " + pokemon.getPokemon().getLevel());
                pokemon.discard();
            }
            System.out.println("[Aventura GameTest] all 32 LegendaryStructures Pokemon encounter templates loaded, "
                    + "spawned, and retained their species and levels");
        } catch (Throwable failure) {
            context.fail(failure.toString());
            return;
        } finally {
            f.close();
        }
        context.succeed();
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 80)
    public void legendaryStructuresJigsawPoolsExpandAndSpawnTheirPokemon(GameTestHelper context) {
        Fixture f = new Fixture(context);
        String[][] pools = {
                {"ice_cave_spawns", "cave_pokemon_connector", "dewgong", "golbat", "golduck", "jynx", "psyduck", "seel",
                        "shellder", "slowbro", "slowpoke"},
                {"mesa_peak_spawns", "peak_pokemon_connector", "arbok", "cubone", "geodude", "graveler", "magmar", "marowak",
                        "onix", "rhyhorn", "sandslash"},
                {"power_plant_spawns", "power_pokemon_connector", "electabuzz", "electrode", "grimer", "magnemite", "magneton",
                        "muk", "pikachu", "voltorb"},
                {"sky_pillar_spawns", "pillar_pokemon_connector", "baltoy", "claydol", "golbat", "mawile", "sableye", "zubat"}
        };
        ServerPlayer player = f.player("jigsaw-test");
        try {
            var skyPillar = f.level.getServer().getStructureTemplateManager()
                    .get(Identifier.parse("aventura:sky_pillar"));
            require(skyPillar.isPresent(), "Adapted LegendaryStructures Sky Pillar did not load");
            var skyConnectors = skyPillar.orElseThrow().getJigsaws(BlockPos.ZERO, Rotation.NONE).stream()
                    .filter(jigsaw -> jigsaw.pool().identifier().equals(Identifier.parse("aventura:sky_pillar_spawns")))
                    .toList();
            Set<BlockPos> sourceJigsawPositions = Set.of(
                    new BlockPos(13, 4, 12), new BlockPos(16, 4, 6), new BlockPos(23, 4, 24),
                    new BlockPos(25, 4, 20), new BlockPos(7, 13, 18), new BlockPos(13, 13, 26),
                    new BlockPos(21, 13, 6), new BlockPos(18, 22, 8), new BlockPos(28, 22, 22),
                    new BlockPos(13, 31, 9), new BlockPos(21, 31, 8), new BlockPos(29, 31, 22),
                    new BlockPos(20, 40, 19), new BlockPos(22, 40, 23), new BlockPos(8, 49, 19),
                    new BlockPos(17, 49, 28));
            require(skyConnectors.size() == 16,
                    "Expected all 16 source Sky Pillar encounter connectors, found " + skyConnectors.size());
            require(skyConnectors.stream().allMatch(jigsaw ->
                            jigsaw.target().equals(Identifier.parse("aventura:pillar_pokemon_connector"))),
                    "Sky Pillar connector target names differ from the source pool");
            require(skyConnectors.stream().map(jigsaw -> jigsaw.pos().subtract(BlockPos.ZERO))
                            .collect(java.util.stream.Collectors.toSet()).equals(sourceJigsawPositions),
                    "Sky Pillar encounter connectors moved from their source positions");
            String[][] sourceConnectors = {
                    {"ice_cave", "ice_cave_spawns", "cave_pokemon_connector", "16"},
                    {"mesa_peak", "mesa_peak_spawns", "peak_pokemon_connector", "17"},
                    {"power_plant_upper", "power_plant_spawns", "power_pokemon_connector", "10"}
            };
            for (String[] connector : sourceConnectors) {
                var template = f.level.getServer().getStructureTemplateManager()
                        .get(Identifier.parse("aventura:" + connector[0]));
                require(template.isPresent(), "Adapted LegendaryStructures template missing: " + connector[0]);
                var matches = template.orElseThrow().getJigsaws(BlockPos.ZERO, Rotation.NONE).stream()
                        .filter(jigsaw -> jigsaw.pool().identifier()
                                .equals(Identifier.parse("aventura:" + connector[1])))
                        .toList();
                require(matches.size() == Integer.parseInt(connector[3]),
                        "Source encounter connector count changed in " + connector[0] + ": " + matches.size());
                require(matches.stream().allMatch(jigsaw -> jigsaw.target()
                                .equals(Identifier.parse("aventura:" + connector[2]))),
                        "Source encounter connector target changed in " + connector[0]);
            }
            var powerLower = f.level.getServer().getStructureTemplateManager()
                    .get(Identifier.parse("aventura:power_plant_lower"));
            require(powerLower.isPresent(), "Adapted lower Power Plant template did not load");
            var floorConnector = powerLower.orElseThrow().getJigsaws(BlockPos.ZERO, Rotation.NONE).stream()
                    .filter(jigsaw -> jigsaw.pos().subtract(BlockPos.ZERO).equals(new BlockPos(22, 5, 24)))
                    .toList();
            require(floorConnector.size() == 1
                            && floorConnector.getFirst().name().equals(Identifier.parse("minecraft:power_connector")),
                    "Power Plant lower-floor connector moved or changed name");
            var powerRoot = f.level.getServer().getStructureTemplateManager()
                    .get(Identifier.parse("aventura:power_plant_upper"));
            var sourceBarriers = powerRoot.orElseThrow().filterBlocks(
                    BlockPos.ZERO, new StructurePlaceSettings(), Blocks.BARRIER);
            Set<BlockPos> expectedBarrierPositions = Set.of(
                    new BlockPos(23, 5, 38), new BlockPos(23, 6, 38),
                    new BlockPos(23, 7, 38), new BlockPos(23, 8, 38),
                    new BlockPos(23, 9, 38), new BlockPos(23, 10, 38));
            require(sourceBarriers.size() == 6
                            && sourceBarriers.stream().map(info -> info.pos().subtract(BlockPos.ZERO))
                            .collect(java.util.stream.Collectors.toSet()).equals(expectedBarrierPositions),
                    "Power Plant upper must retain the six invisible source barriers at their original positions");
            require(powerRoot.orElseThrow().getJigsaws(BlockPos.ZERO, Rotation.NONE).stream()
                            .anyMatch(jigsaw -> jigsaw.pos().subtract(BlockPos.ZERO).equals(new BlockPos(22, 0, 24))
                                    && jigsaw.pool().identifier().equals(Identifier.parse("aventura:power_plant_lower"))
                                    && jigsaw.name().equals(Identifier.parse("minecraft:empty"))
                                    && jigsaw.target().equals(Identifier.parse("minecraft:power_connector"))),
                    "Power Plant upper-to-lower floor jigsaw link differs from source");
            for (int i = 0; i < pools.length; i++) {
                String[] pool = pools[i];
                Vec3 origin = context.absoluteVec(new Vec3(8.5 + i * 24, 6, 20.5));
                f.clearSite(origin);
                player.setPos(origin);
                f.command(player, origin, "place jigsaw aventura:" + pool[0] + " aventura:" + pool[1]
                        + " 1 ~ ~ ~");
                List<PokemonEntity> spawned = f.pokemon(origin.add(0, 0, 0));
                require(spawned.size() == 1, "Jigsaw pool did not spawn exactly one Pokemon: " + pool[0]
                        + " (found " + spawned.size() + ")");
                String species = spawned.getFirst().getPokemon().getSpecies().getName().toLowerCase();
                require(List.of(pool).subList(2, pool.length).contains(species),
                        "Jigsaw pool " + pool[0] + " spawned unexpected species " + species);
                spawned.forEach(PokemonEntity::discard);
            }
            System.out.println("[Aventura GameTest] all four LegendaryStructures encounter pools, all 59 source connectors and the Power Plant floor link passed");
        } catch (Throwable failure) {
            context.fail(failure.toString());
            return;
        } finally {
            f.close();
        }
        context.succeed();
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 160)
    public void teamRocketGuardiansGatePersistentMewtwoEncounter(GameTestHelper context) {
        Fixture f = new Fixture(context);
        String[] guardians = {"blastoise", "charizard", "venusaur"};
        Vec3[] positions = new Vec3[4];
        for (int i = 0; i < positions.length; i++) {
            positions[i] = context.absoluteVec(new Vec3(8.5 + i * 25.5, 6, 20.5));
            f.clearSite(positions[i]);
        }
        context.runAfterDelay(2, () -> {
            try {
                ServerPlayer player = f.player("rocket-mewtwo");
                f.command(player, positions[0], "function aventura:load");
                Interaction[] altars = new Interaction[positions.length];
                for (int i = 0; i < guardians.length; i++) {
                    Vec3 pos = positions[i];
                    player.setPos(pos);
                    f.command(player, pos, "summon minecraft:interaction ~ ~1 ~ {Tags:[\"aventura.altar\",\"aventura.guardian\",\"aventura.guardian." + guardians[i] + "\"],width:1.5f,height:1.3f,response:1b}");
                    altars[i] = f.onlyAltar(pos);
                }
                Vec3 mewtwoPos = positions[3];
                player.setPos(mewtwoPos);
                f.command(player, mewtwoPos, "summon minecraft:interaction ~ ~1 ~ {Tags:[\"aventura.altar\",\"aventura.mewtwo\"],width:1.5f,height:1.3f,response:1b}");
                altars[3] = f.onlyAltar(mewtwoPos);

                f.click(altars[3], player, InteractionHand.MAIN_HAND);
                require(f.score(player, "av.result") == -9,
                        "Mewtwo altar opened before all three guardians were resolved");
                require(f.pokemon(mewtwoPos).stream().noneMatch(p -> p.getPokemon().getSpecies().getName().equals("Mewtwo")),
                        "Mewtwo spawned before all three guardians were resolved");

                for (int i = 0; i < guardians.length; i++) {
                    String species = guardians[i];
                    Vec3 pos = positions[i];
                    player.setPos(pos);
                    f.command(player, pos, "function aventura:tick");
                    require(f.score(player, "av.result") == 1,
                            "Source proximity trigger failed to spawn " + species);
                    require(f.score(altars[i], "av.busy") == 40,
                            "Guardian proximity trigger did not debounce " + species);
                    Vec3 entryAir = switch (species) {
                        case "blastoise" -> new Vec3(1, 0, 0);
                        case "charizard" -> new Vec3(0, 0, -1);
                        default -> new Vec3(-1, 0, 0);
                    };
                    Vec3 idleTorch = species.equals("venusaur")
                            ? new Vec3(-2, 0, -2) : new Vec3(2, 0, -2);
                    require(f.level.getBlockState(BlockPos.containing(altars[i].position().add(
                                    idleTorch.x, idleTorch.y, idleTorch.z))).is(Blocks.REDSTONE_TORCH),
                            "Source no-guardian circuit torch was not enabled for " + species);
                    require(f.level.getBlockState(BlockPos.containing(altars[i].position().add(
                                    entryAir.x, entryAir.y, entryAir.z))).isAir(),
                            "Source chamber entry did not clear the guardian door for " + species);
                    List<Vec3> activeTorches = switch (species) {
                        case "blastoise" -> List.of(new Vec3(-1, 0, -2), new Vec3(-1, 0, 0));
                        case "charizard" -> List.of(new Vec3(0, 0, 1), new Vec3(2, 0, 1));
                        default -> List.of(new Vec3(1, 0, -2), new Vec3(1, 0, 0));
                    };
                    for (Vec3 offset : activeTorches)
                        require(f.level.getBlockState(BlockPos.containing(altars[i].position().add(
                                        offset.x, offset.y, offset.z))).is(Blocks.REDSTONE_TORCH),
                                "Source circuit torch was not enabled for active guardian " + species);
                    List<PokemonEntity> spawned = f.pokemon(pos.add(0, 3, 0)).stream()
                            .filter(p -> p.getPokemon().getSpecies().getName().equalsIgnoreCase(species))
                            .toList();
                    require(spawned.size() == 1,
                            "Rocket guardian altar did not spawn exactly one " + species + " (found " + spawned.size() + ")");
                    PokemonEntity pokemon = spawned.getFirst();
                    require(pokemon.getPokemon().getLevel() == 65,
                            "Rocket guardian level changed for " + species);
                    require(Math.abs(pokemon.getY() - (altars[i].getY() + 2)) < 0.15,
                            "Rocket guardian source spawn height changed for " + species);
                    EncounterStore store = AventuraMod.storeFor(f.level.getServer());
                    EncounterStore.Encounter encounter = store.get(altars[i].getUUID());
                    require(encounter != null && encounter.state() == EncounterStore.State.ACTIVE
                                    && encounter.pokemon().equals(pokemon.getPokemon().getUuid()),
                            "Rocket guardian was not added to the persistent encounter ledger: " + species);
                    require(store.resolve(pokemon.getPokemon().getUuid(), EncounterStore.State.DEFEATED, null),
                            "Could not record guardian resolution for " + species);
                    require(store.isResolved(altars[i].getUUID()),
                            "Resolved guardian was not persisted for " + species);
                    pokemon.discard();
                    player.setPos(mewtwoPos);
                    f.command(player, mewtwoPos, "scoreboard players set @s av.cooldown 0");
                }

                player.setPos(mewtwoPos);
                BlockPos chamberPane = BlockPos.containing(altars[3].getX() - 2,
                        altars[3].getY() + 5, altars[3].getZ() - 13);
                f.level.setBlock(chamberPane, Blocks.GLASS.defaultBlockState(), 3);
                f.click(altars[3], player, InteractionHand.MAIN_HAND);
                require(f.score(player, "av.result") == 1,
                        "Mewtwo encounter did not finish through its own handler");
                List<PokemonEntity> mewtwo = f.pokemon(mewtwoPos).stream()
                        .filter(p -> p.getPokemon().getSpecies().getName().equals("Mewtwo")).toList();
                require(mewtwo.size() == 1, "Mewtwo did not spawn after all guardians were resolved");
                require(mewtwo.getFirst().getPokemon().getLevel() == 80,
                        "Team Rocket HQ Mewtwo level changed");
                require(Math.abs(mewtwo.getFirst().getY() - altars[3].getY()) < 0.15,
                        "Team Rocket HQ Mewtwo source spawn height changed");
                EncounterStore.Encounter encounter = AventuraMod.storeFor(f.level.getServer())
                        .get(altars[3].getUUID());
                require(encounter != null && encounter.state() == EncounterStore.State.ACTIVE
                                && encounter.pokemon().equals(mewtwo.getFirst().getPokemon().getUuid()),
                        "Mewtwo was not registered as a persistent encounter");
                require(player.getMainHandItem().isEmpty(),
                        "Mewtwo's source encounter unexpectedly required an item");
                require(f.level.getBlockState(chamberPane).isAir(),
                        "Mewtwo release did not clear its original glass chamber");
                System.out.println("[Aventura GameTest] Team Rocket source proximity triggers, persistent guardian outcomes, Mewtwo gate and release effects passed");
            } catch (Throwable failure) {
                context.fail(failure.toString());
                return;
            } finally {
                f.close();
            }
            context.succeed();
        });
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 80)
    public void legendaryStructuresNativeEvolutionStonesActivateBirdAltars(GameTestHelper context) {
        Fixture f = new Fixture(context);
        String[][] encounters = {
                {"articuno", "cobblemon:ice_stone", "Articuno", "2"},
                {"moltres", "cobblemon:fire_stone", "Moltres", "0"},
                {"zapdos", "cobblemon:thunder_stone", "Zapdos", "11"}
        };
        try {
            requireImportedPuzzleSockets(f, "ice_cave", "ice_stone");
            requireImportedPuzzleSockets(f, "mesa_peak", "fire_stone");
            requireImportedPuzzleSockets(f, "power_plant_lower", "thunder_stone");
            for (int i = 0; i < encounters.length; i++) {
                String[] encounter = encounters[i];
                Vec3 pos = context.absoluteVec(new Vec3(8.5 + i * 18, 6, 20.5));
                f.clearSite(pos);
                if (encounter[0].equals("articuno") || encounter[0].equals("moltres")) {
                    int[] wireY = encounter[0].equals("articuno") ? new int[] {-8, -8, -8, -8} : new int[] {0, 0, 0, 0};
                    int[] wireZ = encounter[0].equals("articuno")
                            ? new int[] {-9, -7, -5, -3} : new int[] {-4, -4, -4, -4};
                    int[] wireX = encounter[0].equals("articuno")
                            ? new int[] {0, 0, 0, 0} : new int[] {2, 4, 6, 8};
                    BlockPos altarBlock = BlockPos.containing(pos);
                    for (int wire = 0; wire < wireX.length; wire++)
                        f.level.setBlock(altarBlock.offset(wireX[wire], wireY[wire], wireZ[wire]),
                                Blocks.STONE_BRICKS.defaultBlockState(), 3);
                }
                int spawnOffset = Integer.parseInt(encounter[3]);
                if (spawnOffset > 9) f.clearSite(pos.add(0, spawnOffset, 0));
                ServerPlayer player = f.player("native-" + encounter[0]);
                player.setPos(pos);
                var itemLookup = f.level.registryAccess().lookupOrThrow(Registries.ITEM)
                        .getValue(Identifier.parse(encounter[1]));
                require(itemLookup != null && !itemLookup.equals(Items.AIR),
                        "Source encounter item is not registered in Cobblemon: " + encounter[1]);
                ItemStack originalItem = new ItemStack(itemLookup, 5);
                player.setItemInHand(InteractionHand.MAIN_HAND, originalItem);
                f.command(player, pos, "summon minecraft:interaction ~ ~1 ~ {Tags:[\"aventura.altar\",\"aventura."
                        + encounter[0] + "\"],width:1.5f,height:1.3f,response:1b}");
                Interaction altar = f.onlyAltar(pos);

                if (encounter[0].equals("moltres")) altar.entityTags().add("aventura.moltres.surface_v1");
                if (encounter[0].equals("zapdos")) altar.entityTags().add("aventura.zapdos.access_v1");
                String puzzleItem = switch (encounter[0]) {
                    case "articuno" -> "ice_stone";
                    case "moltres" -> "fire_stone";
                    default -> "thunder_stone";
                };
                String socketTag = "aventura.puzzle." + puzzleItem;
                Vec3 firstSocketPos = pos.add(0, 0, 10);
                f.clearSite(firstSocketPos);
                player.setPos(firstSocketPos);
                f.command(player, firstSocketPos, "summon minecraft:interaction ~ ~ ~ {Tags:[\"aventura.altar\",\"aventura.puzzle\",\""
                        + socketTag + "\",\"" + socketTag + ".1\"],width:1.2f,height:1.0f,response:1b}");
                Interaction firstSocket = f.level.getEntitiesOfClass(Interaction.class,
                                new AABB(BlockPos.containing(firstSocketPos)).inflate(1),
                                entity -> entity.entityTags().contains(socketTag + ".1"))
                        .stream().findFirst().orElseThrow(() -> new AssertionError("First source puzzle socket was not created"));
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.PAPER));
                f.click(firstSocket, player, InteractionHand.MAIN_HAND);
                require(player.getMainHandItem().getCount() == 1 && f.score(altar, "av.puzzle") == 0,
                        "Wrong offering was consumed or advanced the " + encounter[0] + " puzzle");
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(itemLookup, 5));
                player.setPos(pos);
                f.click(altar, player, InteractionHand.MAIN_HAND);
                require(player.getMainHandItem().getCount() == 5 && f.pokemonNear(pos, 120).stream()
                                .noneMatch(p -> p.getPokemon().getSpecies().getName().equals(encounter[2])),
                        encounter[0] + " awakened before the four source offering points were completed");

                // This is a synthetic arena, not the imported template. The old
                // wire positions can be below its cleared volume (Articuno y=-7).
                // Establish the empty baseline that the no-recreation check needs.
                if (encounter[0].equals("articuno") || encounter[0].equals("moltres")) {
                    int wireY = encounter[0].equals("articuno") ? -7 : 1;
                    int[] xs = encounter[0].equals("articuno") ? new int[]{0, 0, 0, 0} : new int[]{2, 4, 6, 8};
                    int[] zs = encounter[0].equals("articuno") ? new int[]{-9, -7, -5, -3} : new int[]{-4, -4, -4, -4};
                    for (int wire = 0; wire < 4; wire++)
                        f.level.setBlock(BlockPos.containing(pos).offset(xs[wire], wireY, zs[wire]), Blocks.AIR.defaultBlockState(), 3);
                }
                if (encounter[0].equals("articuno")) {
                    player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    player.setPos(firstSocketPos);
                    ItemEntity droppedStone = new ItemEntity(f.level, firstSocketPos.x, firstSocketPos.y,
                            firstSocketPos.z, new ItemStack(itemLookup));
                    droppedStone.setPickUpDelay(1200);
                    f.level.addFreshEntity(droppedStone);
                    // First tick initializes the socket score; the next tick
                    // handles the source-style dropped stone near its marker.
                    f.command(player, firstSocketPos, "function aventura:tick");
                    f.command(player, firstSocketPos, "function aventura:tick");
                    require(f.score(altar, "av.puzzle") == 1 && droppedStone.isRemoved(),
                            "Throwing the original Ice Stone beside its source marker did not activate one socket");
                } else {
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(itemLookup, 5));
                    f.click(firstSocket, player, InteractionHand.MAIN_HAND);
                    require(f.score(altar, "av.puzzle") == 1,
                            "Clicking the first offering socket did not advance " + encounter[0]);
                }

                for (int point = 0; point < 4; point++) {
                    if (point == 0) continue;
                    int pointIndex = point + 1;
                    Vec3 socketPos = pos.add(0, 0, 10 + point * 2);
                    if (point > 0) {
                        f.clearSite(socketPos);
                        player.setPos(socketPos);
                        f.command(player, socketPos, "summon minecraft:interaction ~ ~ ~ {Tags:[\"aventura.altar\",\"aventura.puzzle\",\""
                                + socketTag + "\",\"" + socketTag + "." + pointIndex
                                + "\"],width:1.2f,height:1.0f,response:1b}");
                    }
                    Interaction socket = f.level.getEntitiesOfClass(Interaction.class,
                                    new AABB(BlockPos.containing(socketPos)).inflate(1),
                                    entity -> entity.entityTags().contains(socketTag + "." + pointIndex))
                            .stream().findFirst().orElseThrow(() -> new AssertionError("Missing source puzzle point " + pointIndex));
                    int[][] moltresFlames = switch (point) {
                        case 0 -> new int[][] {{-2, 5, -1}, {-2, 5, 1}, {-2, 6, 0}};
                        case 1 -> new int[][] {{-1, 5, -1}, {1, 5, -1}, {0, 6, -1}};
                        case 2 -> new int[][] {{2, 5, -1}, {2, 5, 1}, {2, 6, 0}};
                        default -> new int[][] {{-1, 5, -1}, {-1, 5, 1}, {-1, 6, 0}};
                    };
                    if (encounter[0].equals("moltres")) {
                        BlockPos socketBlock = BlockPos.containing(socketPos);
                        for (int[] flame : moltresFlames)
                            f.level.setBlock(socketBlock.offset(flame[0], flame[1] - 1, flame[2]),
                                    Blocks.NETHERRACK.defaultBlockState(), 3);
                    }
                    player.setPos(socketPos);
                    if (encounter[0].equals("articuno")) {
                        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(itemLookup, 5 - point));
                        f.click(socket, player, InteractionHand.MAIN_HAND);
                    } else {
                        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                        int torchDepth = encounter[0].equals("moltres") ? 5 : 3;
                        var originalUnderground = f.level.getBlockState(BlockPos.containing(socketPos).below(torchDepth));
                        ItemEntity droppedStone = new ItemEntity(f.level, socketPos.x, socketPos.y,
                                socketPos.z, new ItemStack(itemLookup));
                        droppedStone.setPickUpDelay(1200);
                        f.level.addFreshEntity(droppedStone);
                        f.command(player, socketPos, "function aventura:tick");
                        f.command(player, socketPos, "function aventura:tick");
                        require(f.level.getBlockState(BlockPos.containing(socketPos).below(torchDepth))
                                        .equals(originalUnderground),
                                "Thrown " + encounter[1] + " recreated obsolete underground redstone");
                        require(droppedStone.isRemoved(), "Thrown " + encounter[1] + " remained after its socket activated");
                    }
                    require(f.score(altar, "av.puzzle") == point + 1,
                            "Source offering point did not advance " + encounter[0] + " to " + (point + 1));
                    if (encounter[0].equals("moltres")) {
                        BlockPos socketBlock = BlockPos.containing(socketPos);
                        for (int[] flame : moltresFlames)
                            require(f.level.getBlockState(socketBlock.offset(flame[0], flame[1], flame[2]))
                                            .is(Blocks.FIRE),
                                    "Moltres source offering point " + pointIndex
                                            + " did not recreate fire at its exact source position");
                        int[][] lightningOffset = switch (point) {
                            case 0 -> new int[][] {{-2, 6, 0}};
                            case 1 -> new int[][] {{0, 6, -1}};
                            case 2 -> new int[][] {{2, 6, 0}};
                            default -> new int[][] {{-1, 6, 0}};
                        };
                        for (int[] bolt : lightningOffset) {
                            BlockPos boltBlock = socketBlock.offset(bolt[0], bolt[1], bolt[2]);
                            require(!f.level.getEntitiesOfClass(LightningBolt.class, new AABB(boltBlock).inflate(1),
                                            entity -> true).isEmpty(),
                                    "Moltres source offering point " + pointIndex
                                            + " did not summon lightning at its exact source position");
                        }
                    }
                    if (encounter[0].equals("articuno")) {
                        require(f.level.getBlockState(BlockPos.containing(socketPos).above(3))
                                        .is(Blocks.SOUL_CAMPFIRE),
                                "Articuno source offering did not recreate its campfire at the source height");
                    }
                    if (point == 3 && (encounter[0].equals("articuno") || encounter[0].equals("moltres"))) {
                        int wireY = encounter[0].equals("articuno") ? -7 : 1;
                        int[] wireZ = encounter[0].equals("articuno")
                                ? new int[] {-9, -7, -5, -3} : new int[] {-4, -4, -4, -4};
                        int[] wireX = encounter[0].equals("articuno")
                                ? new int[] {0, 0, 0, 0} : new int[] {2, 4, 6, 8};
                        BlockPos altarBlock = BlockPos.containing(pos);
                        for (int wire = 0; wire < wireX.length; wire++)
                            require(f.level.getBlockState(altarBlock.offset(wireX[wire], wireY, wireZ[wire]))
                                            .isAir(),
                                    encounter[0] + " source circuit wire " + wire
                                            + " was recreated after migration to direct functions");
                    }
                    if (encounter[0].equals("articuno"))
                        require(player.getMainHandItem().getCount() == 4 - point,
                                "Source offering point consumed the wrong number of " + encounter[1]);
                }

                player.setPos(pos);
                player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                if (encounter[0].equals("articuno")) f.click(altar, player, InteractionHand.MAIN_HAND);
                else {
                    player.setPos(altar.position().add(0, encounter[0].equals("zapdos") ? 11 : 0, 0));
                    f.command(player, pos, "scoreboard players set @e[tag=aventura.bird.natural_v1] av.auto 0");
                    f.command(player, pos, "function aventura:tick");
                }

                Vec3 expectedSpawn = pos.add(encounter[0].equals("moltres") ? 1 : 0, 1 + spawnOffset, 0);
                List<PokemonEntity> spawned = f.pokemonNear(expectedSpawn, 2).stream()
                        .filter(p -> p.getPokemon().getSpecies().getName().equals(encounter[2]))
                        .toList();
                require(spawned.size() == 1, "Original stone did not awaken " + encounter[2]
                        + " at its LegendaryStructures altar");
                require(spawned.getFirst().getPokemon().getLevel() == 50,
                        "LegendaryStructures " + encounter[2] + " level differs from source");
                require(Math.abs(spawned.getFirst().getY() - expectedSpawn.y) < 0.15,
                        "LegendaryStructures " + encounter[2] + " source spawn height changed");
                require(player.getMainHandItem().isEmpty(), "Successful " + encounter[0]
                        + " ritual did not consume exactly one source stone");
                require(f.score(player, "av.result") == 1, "Native " + encounter[0] + " interaction failed");
                EncounterStore.Encounter saved = AventuraMod.storeFor(f.level.getServer()).get(altar.getUUID());
                require(saved != null && saved.state() == EncounterStore.State.ACTIVE,
                        "Native " + encounter[0] + " encounter was not persisted");
                spawned.getFirst().discard();
            }
            System.out.println("[Aventura GameTest] original Cobblemon Ice/Fire/Thunder Stones activate and persist the three LegendaryStructures bird encounters");
        } catch (Throwable failure) {
            f.close();
            context.fail(failure.toString());
            return;
        }
        f.close();
        context.succeed();
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 40)
    public void importedLegendaryStructuresMarkerEffectsRunFromTick(GameTestHelper context) {
        Fixture f = new Fixture(context);
        Vec3 pos = context.absoluteVec(new Vec3(8.5, 6, 20.5));
        f.clearSite(pos);
        try {
            for (BlockPos support : List.of(BlockPos.containing(pos).offset(-4, 1, -2),
                    BlockPos.containing(pos).offset(-2, 1, -2),
                    BlockPos.containing(pos).offset(2, 1, -2)))
                f.level.setBlock(support, Blocks.STONE_BRICKS.defaultBlockState(), 3);
            ServerPlayer player = f.player("source-markers");
            player.setPos(pos);
            f.command(player, pos, "summon minecraft:interaction ~ ~1 ~ {Tags:[\"aventura.source_marker.hq\"],width:0.1f,height:0.1f,response:0b}");
            Interaction hqMarker = f.level.getEntitiesOfClass(Interaction.class,
                            new AABB(BlockPos.containing(pos)).inflate(2),
                            entity -> entity.entityTags().contains("aventura.source_marker.hq"))
                    .stream().findFirst().orElseThrow(() -> new AssertionError("HQ source marker interaction was not summoned"));
            f.command(player, pos, "function aventura:tick");
            require(f.level.getBlockState(BlockPos.containing(pos).above(2)).is(Blocks.REDSTONE_TORCH),
                    "HQ proximity marker did not set its source torch");
            for (BlockPos wire : List.of(BlockPos.containing(pos).offset(-4, 2, -2),
                    BlockPos.containing(pos).offset(-2, 2, -2),
                    BlockPos.containing(pos).offset(2, 2, -2)))
                require(f.level.getBlockState(wire).isAir(),
                        "HQ entry marker recreated an obsolete redstone wire");
            hqMarker.discard();

            String[][] cleanupCases = {
                    {"netherite", "minecraft:netherite_block"},
                    {"beacon", "minecraft:beacon"},
                    {"emerald", "minecraft:emerald_block"},
            };
            for (String[] cleanupCase : cleanupCases) {
                f.command(player, pos, "summon minecraft:interaction ~ ~1 ~ {Tags:[\"aventura.source_marker."
                        + cleanupCase[0] + "\"],width:0.1f,height:0.1f,response:0b}");
                Item item = f.level.registryAccess().lookupOrThrow(Registries.ITEM)
                        .getValue(Identifier.parse(cleanupCase[1]));
                require(item != null && !item.equals(Items.AIR), "Missing source cleanup item " + cleanupCase[1]);
                ItemEntity dropped = new ItemEntity(f.level, pos.x, pos.y, pos.z, new ItemStack(item));
                dropped.setPickUpDelay(1200);
                f.level.addFreshEntity(dropped);
                f.command(player, pos, "function aventura:tick");
                require(dropped.isRemoved(), "Source marker did not clean up dropped " + cleanupCase[1]);
                f.level.getEntitiesOfClass(Interaction.class, new AABB(BlockPos.containing(pos)).inflate(2),
                        entity -> entity.entityTags().contains("aventura.source_marker." + cleanupCase[0]))
                        .forEach(Interaction::discard);
            }
            System.out.println("[Aventura GameTest] LegendaryStructures HQ torch and dropped Netherite/Beacon/Emerald cleanup markers passed");
        } catch (Throwable failure) {
            context.fail(failure.toString());
            return;
        } finally {
            f.close();
        }
        context.succeed();
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 80)
    public void teamRocketHeadquartersButtonsTeleportBetweenFloors(GameTestHelper context) {
        Fixture f = new Fixture(context);
        Vec3 upperButton = context.absoluteVec(new Vec3(10.5, 6.5, 10.5));
        Vec3 lowerButton = context.absoluteVec(new Vec3(20.5, 15.5, 10.5));
        f.clearSite(upperButton);
        f.clearSite(lowerButton);
        context.runAfterDelay(2, () -> {
            try {
                ServerPlayer player = f.player("rocket-lifts");
                f.command(player, upperButton, "function aventura:load");
                f.command(player, upperButton,
                        "summon minecraft:interaction ~ ~ ~ {Tags:[\"aventura.altar\",\"aventura.teleport\",\"aventura.teleport.up\"],width:1.0f,height:0.9f,response:1b}");
                Interaction up = f.onlyAltar(upperButton);
                player.setPos(upperButton);
                f.click(up, player, InteractionHand.MAIN_HAND);
                require(Math.abs(player.getY() - (upperButton.y + 7.5)) < 0.2
                                && Math.abs(player.getZ() - (upperButton.z + 2.0)) < 0.2,
                        "HQ upper button destination mismatch: " + player.position()
                                + " expected y=" + (upperButton.y + 7.5) + " z=" + (upperButton.z + 2.0));

                f.command(player, lowerButton,
                        "summon minecraft:interaction ~ ~ ~ {Tags:[\"aventura.altar\",\"aventura.teleport\",\"aventura.teleport.down\"],width:1.0f,height:0.9f,response:1b}");
                Interaction down = f.onlyAltar(lowerButton);
                player.setPos(lowerButton);
                f.click(down, player, InteractionHand.MAIN_HAND);
                require(Math.abs(player.getY() - (lowerButton.y - 10.5)) < 0.2
                                && Math.abs(player.getZ() - (lowerButton.z + 2.0)) < 0.2,
                        "HQ lower button did not reproduce its source teleport destination");
                System.out.println("[Aventura GameTest] Team Rocket HQ upper and lower teleport buttons passed");
            } catch (Throwable failure) {
                context.fail(failure.toString());
                return;
            } finally {
                f.close();
            }
            context.succeed();
        });
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 80)
    public void onlineEncounterAbandonmentReleasesOnlyItsOwnerAndTarget(GameTestHelper context) {
        Fixture f = new Fixture(context);
        try {
            Vec3 pos = context.absoluteVec(new Vec3(8.5, 5, 8.5));
            f.clearSite(pos);
            ServerPlayer player = f.player("abandon-owner");
            ServerPlayer other = f.player("abandon-other");
            player.setPos(pos); other.setPos(pos.add(2, 0, 0));
            f.command(player, pos, "summon minecraft:interaction ~ ~ ~ {Tags:[\"aventura.altar\"]}");
            f.command(player, pos, "spawnpokemonat ~ ~3 ~ eevee level=30");
            var target = f.pokemon(pos).getFirst();
            var altar = f.onlyAltar(pos);
            var ledger = AventuraMod.storeFor(f.level.getServer());
            require(ledger.begin(new EncounterStore.Encounter(altar.getUUID(), player.getUUID(),
                    target.getPokemon().getUuid(), target.getUUID(), f.level.dimension().identifier().toString(),
                    System.currentTimeMillis(), EncounterStore.State.ACTIVE, null)), "Could not set up live encounter");
            var commands = f.level.getServer().getCommands();
            commands.performPrefixedCommand(other.createCommandSourceStack(), "aventura abandonar");
            require(!target.isRemoved() && ledger.activeFor(player.getUUID()) != null,
                    "Other player retired an encounter they did not own");
            Object lock = new Object();
            target.getBusyLocks().add(lock);
            commands.performPrefixedCommand(player.createCommandSourceStack(), "aventura abandonar");
            require(!target.isRemoved() && ledger.activeFor(player.getUUID()) != null,
                    "Busy/capturing Pokemon was removed");
            target.getBusyLocks().remove(lock);
            commands.performPrefixedCommand(player.createCommandSourceStack(), "aventura abandonar");
            require(target.isRemoved() && ledger.activeFor(player.getUUID()) == null,
                    "Unprivileged owner could not abandon and release the target");
            require(ledger.get(altar.getUUID()).state() == EncounterStore.State.ABANDONED
                            && ledger.isRetired(target.getPokemon().getUuid(), target.getUUID()),
                    "Abandoned target was not persistently retired");
            require(ledger.remainingMillis(altar.getUUID(), player.getUUID()) > 0
                            && ledger.canBegin(UUID.randomUUID(), player.getUUID())
                            && ledger.canBegin(altar.getUUID(), other.getUUID()),
                    "Cooldown affected another shrine/player or failed to affect the original pair");
            System.out.println("[Aventura GameTest] owner-only abandonment, busy guard, target removal and per-player shrine cooldown passed");
            context.succeed();
        } catch (Throwable failure) { context.fail(failure.toString()); }
        finally { f.close(); }
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 80)
    public void unifiedSkyPillarRequiresJadeOrbAndIgnoresItsGraniteFloor(GameTestHelper context) {
        Fixture f = new Fixture(context);
        try {
            Vec3 markerPos = context.absoluteVec(new Vec3(8.5, 6, 20.5));
            Vec3 anchorPos = markerPos.add(0, 4, -4);
            f.clearSite(markerPos);
            f.clearSite(anchorPos.add(0, 1, 0));
            // The production anchor sits at y=71, inside the summit's granite floor.
            // Clearance must begin above this support block, not reject it.
            f.level.setBlock(BlockPos.containing(anchorPos), Blocks.GRANITE.defaultBlockState(), 3);
            ServerPlayer player = f.player("sky-pillar-rayquaza");
            player.setPos(markerPos);
            f.command(player, markerPos, "function aventura:load");
            f.command(player, markerPos, "summon minecraft:interaction ~ ~ ~ {Tags:[\"aventura.source_marker\",\"aventura.source_marker.pillar\"],width:0.1f,height:0.1f,response:0b}");
            f.command(player, anchorPos, "summon minecraft:interaction ~ ~ ~ {Tags:[\"aventura.altar\",\"aventura.sky\"],width:0.1f,height:0.1f,response:0b}");
            Interaction altar = f.level.getEntitiesOfClass(Interaction.class,
                            new AABB(BlockPos.containing(anchorPos)).inflate(2),
                            entity -> entity.entityTags().contains("aventura.sky"))
                    .stream().findFirst().orElseThrow(() -> new AssertionError("Sky Pillar source spawn anchor was not found"));
            Interaction marker = f.level.getEntitiesOfClass(Interaction.class,
                            new AABB(BlockPos.containing(markerPos)).inflate(2),
                            entity -> entity.entityTags().contains("aventura.source_marker.pillar"))
                    .stream().findFirst().orElseThrow(() -> new AssertionError("Sky Pillar source proximity marker was not found"));
            player.setPos(markerPos.add(11, 0, 0));
            f.command(player, markerPos, "function aventura:tick");
            require(f.score(marker, "av.puzzle") == 0
                            && f.level.getBlockState(BlockPos.containing(markerPos).above(3)).isAir()
                            && f.pokemonNear(anchorPos, 8).stream()
                            .noneMatch(p -> p.getPokemon().getSpecies().getName().equals("Rayquaza")),
                    "Sky Pillar marker triggered outside the source 10-block radius");
            player.setPos(markerPos);
            f.command(player, markerPos, "function aventura:tick");
            require(f.score(marker, "av.puzzle") == 0
                            && f.pokemonNear(anchorPos, 8).stream()
                            .noneMatch(p -> p.getPokemon().getSpecies().getName().equals("Rayquaza")),
                    "Unified Sky Pillar spawned Rayquaza without the Jade Orb");
            for (int retry = 0; retry < 6; retry++) {
                f.command(player, markerPos, "scoreboard players set @e[type=minecraft:interaction,tag=aventura.source_marker.pillar,limit=1] av.busy 0");
                f.command(player, markerPos, "function aventura:tick");
            }
            require(f.score(player, "av.notice") > 0 && f.messages.stream().noneMatch(message ->
                            message.equals("Segure o Jade Orb na mão principal para despertar Rayquaza no Sky Pillar.")),
                    "Repeated automatic attempts spammed the Jade Orb hint in chat");
            f.command(player, markerPos,
                    "scoreboard players set @e[type=minecraft:interaction,tag=aventura.source_marker.pillar,limit=1] av.busy 0");
            f.level.setBlock(BlockPos.containing(anchorPos.add(0, 1, 0)), Blocks.STONE.defaultBlockState(), 3);
            f.command(player, markerPos, "function aventura:admin/jade_orb");
            player.setPos(markerPos);
            f.command(player, markerPos, "function aventura:tick");
            require(f.score(marker, "av.puzzle") == 0
                            && f.pokemonNear(anchorPos, 8).stream()
                            .noneMatch(p -> p.getPokemon().getSpecies().getName().equals("Rayquaza"))
                            && player.getMainHandItem().is(Items.ECHO_SHARD),
                    "Obstructed unified Sky Pillar consumed the Jade Orb or latched its trigger");
            f.level.setBlock(BlockPos.containing(anchorPos.add(0, 1, 0)), Blocks.AIR.defaultBlockState(), 3);
            f.command(player, markerPos,
                    "scoreboard players set @e[type=minecraft:interaction,tag=aventura.source_marker.pillar,limit=1] av.busy 0");
            // Older builds latched the marker before validating the encounter.
            // Model that saved score and ensure this build migrates it safely.
            f.command(player, markerPos,
                    "scoreboard players set @e[type=minecraft:interaction,tag=aventura.source_marker.pillar,limit=1] av.puzzle 1");
            player.setPos(markerPos);
            f.command(player, markerPos, "function aventura:tick");
            Vec3 expectedSpawn = anchorPos.add(0, 1, 0);
            List<PokemonEntity> spawned = f.pokemonNear(expectedSpawn, 2).stream()
                    .filter(p -> p.getPokemon().getSpecies().getName().equals("Rayquaza"))
                    .toList();
            require(spawned.size() == 1, "Sky Pillar did not summon exactly one Rayquaza");
            require(spawned.getFirst().getPokemon().getLevel() == 70,
                    "LegendaryStructures Rayquaza level differs from source");
            require(Math.abs(spawned.getFirst().getY() - expectedSpawn.y) < 0.15,
                    "LegendaryStructures Rayquaza source spawn height changed");
            require(player.getMainHandItem().isEmpty(), "Unified Sky Pillar did not consume the Jade Orb after success");
            require(f.level.getBlockState(BlockPos.containing(markerPos).above(3)).isAir(),
                    "Sky Pillar proximity trigger recreated its obsolete circuit torch");
            require(f.score(marker, "av.puzzle") == 1,
                    "Sky Pillar source proximity marker did not latch after activation");
            EncounterStore.Encounter encounter = AventuraMod.storeFor(f.level.getServer()).get(altar.getUUID());
            require(encounter != null && encounter.state() == EncounterStore.State.ACTIVE,
                    "Sky Pillar Rayquaza encounter was not persisted");
            spawned.getFirst().discard();
            f.command(player, markerPos, "function aventura:tick");
            require(f.pokemonNear(expectedSpawn, 2).stream()
                            .noneMatch(p -> p.getPokemon().getSpecies().getName().equals("Rayquaza")),
                    "Sky Pillar source proximity marker retriggered after activation");
            System.out.println("[Aventura GameTest] LegendaryStructures Sky Pillar source marker radius, spawn position, persistence and one-shot activation passed");
        } catch (Throwable failure) {
            f.close();
            context.fail(failure.toString());
            return;
        }
        f.close();
        context.succeed();
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 200)
    public void naturalStructureConfigurationPreservesBiomeAndDistributionRules(GameTestHelper context) {
        ServerLevel level = context.getLevel();
        var structureRegistry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        var structureSetRegistry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET);
        var biomeRegistry = level.registryAccess().lookupOrThrow(Registries.BIOME);
        String[][] structures = {
                // ID, spacing, separation, salt, depth, step, terrain, expansion, heightmap, start height, source biome selector.
                {"aventura:ice_cave", "200", "70", "13", "2", "underground_structures", "bury", "false", "WORLD_SURFACE_WG", "{\"type\":\"minecraft:uniform\",\"min_inclusive\":{\"absolute\":-100},\"max_inclusive\":{\"absolute\":-60}}", "minecraft:snowy_plains,minecraft:ice_spikes,minecraft:snowy_taiga,minecraft:grove,minecraft:snowy_slopes,minecraft:frozen_peaks,minecraft:jagged_peaks,minecraft:frozen_river"},
                {"aventura:mesa_peak", "200", "70", "12", "2", "surface_structures", "beard_box", "false", "none", "{\"type\":\"minecraft:uniform\",\"min_inclusive\":{\"absolute\":62},\"max_inclusive\":{\"absolute\":66}}", "minecraft:badlands"},
                {"aventura:power_plant", "200", "70", "11", "3", "surface_structures", "beard_thin", "true", "WORLD_SURFACE_WG", "{\"absolute\":0}", "minecraft:swamp,minecraft:mangrove_swamp"},
                {"aventura:sky_pillar", "240", "80", "10", "2", "surface_structures", "beard_thin", "false", "WORLD_SURFACE_WG", "{\"absolute\":0}", "minecraft:desert"},
                {"aventura:team_rocket_hq", "240", "80", "15", "1", "underground_structures", "bury", "false", "WORLD_SURFACE_WG", "{\"type\":\"minecraft:uniform\",\"min_inclusive\":{\"absolute\":-100},\"max_inclusive\":{\"absolute\":-60}}", "minecraft:plains"},
                {"legends_untold:mew_ruins", "250", "80", "949542791", "2", "surface_structures", "beard_thin", "false", "WORLD_SURFACE_WG", "{\"absolute\":0}", "#cobblemon:is_jungle"},
                {"legends_untold:psychic_den", "250", "80", "246138556", "2", "surface_structures", "beard_thin", "false", "WORLD_SURFACE_WG", "{\"absolute\":0}", "#minecraft:is_overworld"},
                {"legends_untold:water_den", "250", "80", "648549185", "2", "surface_structures", "beard_thin", "false", "WORLD_SURFACE_WG", "{\"absolute\":0}", "#minecraft:is_overworld"},
                {"legends_untold:xerneas_tree", "300", "100", "816448540", "2", "surface_structures", "beard_thin", "false", "WORLD_SURFACE_WG", "{\"absolute\":1}", "#cobblemon:has_block/oak_log"}
        };
        for (String[] entry : structures) {
            String id = entry[0];
            ResourceKey<Structure> key = ResourceKey.create(Registries.STRUCTURE, Identifier.parse(id));
            Structure structure = structureRegistry.getOrThrow(key).value();
            require(structure.biomes().size() > 0, "Natural structure has no biome filter: " + id);
            Set<String> actualBiomes = structure.biomes().stream()
                    .map(holder -> holder.unwrapKey().orElseThrow().identifier().toString())
                    .collect(java.util.stream.Collectors.toSet());
            Set<String> expectedBiomes;
            if (entry[10].startsWith("#")) {
                TagKey<Biome> biomeTag = TagKey.create(Registries.BIOME, Identifier.parse(entry[10].substring(1)));
                expectedBiomes = biomeRegistry.get(biomeTag).orElseThrow(() -> new AssertionError("Missing biome tag " + entry[10]))
                        .stream().map(holder -> holder.unwrapKey().orElseThrow().identifier().toString())
                        .collect(java.util.stream.Collectors.toSet());
            } else {
                expectedBiomes = Set.of(entry[10].split(","));
            }
            require(actualBiomes.equals(expectedBiomes),
                    "Biome selector changed for " + id + ": expected=" + expectedBiomes + ", actual=" + actualBiomes);
            require(structure.step().getSerializedName().equals(entry[5]),
                    "Generation step changed for " + id + ": " + structure.step().getSerializedName());
            require(structure.terrainAdaptation().getSerializedName().equals(entry[6]),
                    "Terrain adaptation changed for " + id + ": " + structure.terrainAdaptation().getSerializedName());
            require(structure instanceof JigsawStructure,
                    "Natural structure is no longer jigsaw-based: " + id);
            JigsawStructure jigsaw = (JigsawStructure) structure;
            require(jigsawMaxDepth(jigsaw) == Integer.parseInt(entry[4]),
                    "Jigsaw expansion depth differs from the pinned source for " + id);
            require(jigsaw.getStartPool().unwrapKey().orElseThrow().identifier().toString().equals(id),
                    "Jigsaw start pool changed for " + id);
            require(jigsawExpansionHack(jigsaw) == Boolean.parseBoolean(entry[7]),
                    "Jigsaw expansion hack changed for " + id);
            String expectedHeightmap = jigsawHeightmap(jigsaw).map(Enum::name).orElse("none");
            require(expectedHeightmap.equals(entry[8]),
                    "Jigsaw heightmap projection changed for " + id + ": " + expectedHeightmap);
            String actualHeight = HeightProvider.CODEC.encodeStart(JsonOps.INSTANCE, jigsawStartHeight(jigsaw))
                    .getOrThrow().toString();
            require(JsonParser.parseString(actualHeight).equals(JsonParser.parseString(entry[9])),
                    "Jigsaw start-height provider changed for " + id + ": " + actualHeight);
            require(jigsawMaxDistance(jigsaw) == 80,
                    "Jigsaw max distance changed from source for " + id);

            ResourceKey<StructureSet> setKey = ResourceKey.create(Registries.STRUCTURE_SET,
                    Identifier.parse(id));
            StructureSet set = structureSetRegistry.getOrThrow(setKey).value();
            require(set.structures().size() == 1 && set.structures().getFirst().structure().value() == structure,
                    "Natural structure set points at the wrong structure: " + id);
            StructurePlacement placement = set.placement();
            require(placement instanceof RandomSpreadStructurePlacement,
                    "Expected random-spread placement for " + id + ", got " + placement.getClass().getSimpleName());
            RandomSpreadStructurePlacement spread = (RandomSpreadStructurePlacement) placement;
            require(spread.spacing() == Integer.parseInt(entry[1])
                            && spread.separation() == Integer.parseInt(entry[2]),
                    "Natural distribution changed for " + id + ": spacing=" + spread.spacing()
                            + ", separation=" + spread.separation());
            require(spreadSalt(spread) == Integer.parseInt(entry[3]),
                    "Random-spread salt changed for " + id + ": " + spreadSalt(spread));
            require(spread.spreadType() == RandomSpreadType.LINEAR,
                    "Random-spread type changed for " + id + ": " + spread.spreadType());
        }
        require(!structureSetRegistry.containsKey(Identifier.parse("legends_untold:sky_pillar")),
                "Duplicate Legends Untold Sky Pillar still has a natural generation set");
        System.out.println("[Aventura GameTest] nine natural structures preserve their worldgen settings; the duplicate Sky Pillar no longer generates");
        context.succeed();
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 120)
    public void regiStructuresLoadAndUseReducedModpackFrequency(GameTestHelper context) {
        ServerLevel level = context.getLevel();
        var structures = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        var structureSets = level.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET);
        var pools = level.registryAccess().lookupOrThrow(Registries.TEMPLATE_POOL);
        var templates = level.getServer().getStructureTemplateManager();
        String[][] expected = {
                {"regice_cave", "regice", "70", "256", "80", "#cobblemon:is_snowy_taiga"},
                {"regirock_cave", "regirock", "70", "256", "80", "#cobblemon:is_badlands"},
                {"registeel_cave", "registeel", "70", "256", "80", "#cobblemon:is_mountain"},
                {"regieleki_cave", "regieleki", "70", "256", "80", "#cobblemon:is_desert"},
                {"regidrago_cave", "regidrago", "70", "256", "80", "#cobblemon:is_jungle"},
                {"snowpoint_temple", "regigigas", "80", "384", "128", "#cobblemon:is_snowy_taiga"}
        };
        try {
            for (int i = 0; i < expected.length; i++) {
                String[] row = expected[i];
                String structureId = "aventura:regis/" + row[0];
                String species = row[1];
                String setId = structureId;
                var structure = structures.getValue(Identifier.parse(structureId));
                require(structure != null, "Regi structure is missing: " + structureId);
                var set = structureSets.getValue(Identifier.parse(setId));
                require(set != null && set.structures().size() == 1
                                && set.structures().getFirst().structure().value() == structure,
                        "Regi structure set does not point to its structure: " + structureId);
                require(set.placement() instanceof RandomSpreadStructurePlacement,
                        "Regi placement is not random spread: " + structureId);
                var spread = (RandomSpreadStructurePlacement) set.placement();
                require(spread.spacing() == Integer.parseInt(row[3])
                                && spread.separation() == Integer.parseInt(row[4]),
                        "Regi frequency changed for " + structureId + ": " + spread.spacing()
                                + "/" + spread.separation());

                String rootPool = row[0].equals("snowpoint_temple")
                        ? "snowpoint_temple_top" : row[0];
                String rootPoolId = "aventura:regis/" + rootPool;
                require(pools.containsKey(Identifier.parse(rootPoolId)),
                        "Regi jigsaw pool did not load: " + rootPoolId);
                require(templates.get(Identifier.parse("aventura:regis/" + rootPool)).isPresent(),
                        "Regi structure NBT did not load: " + rootPool);
                String pokemonPoolId = "aventura:regis/pokemon/" + species;
                require(pools.containsKey(Identifier.parse(pokemonPoolId)),
                        "Regi Pokémon pool did not load: " + pokemonPoolId);
                var pokemonTemplate = templates.get(Identifier.parse("aventura:regis/pokemon/" + species));
                require(pokemonTemplate.isPresent(), "Regi Pokémon template did not load: " + species);
                BlockPos origin = BlockPos.containing(context.absoluteVec(
                        new Vec3(5 + (i % 3) * 12.0, 6, 5 + (i / 3) * 12.0)));
                var nearby = level.getEntitiesOfClass(PokemonEntity.class, new AABB(origin).inflate(4));
                nearby.forEach(PokemonEntity::discard);
                require(pokemonTemplate.orElseThrow().placeInWorld(level, origin, origin,
                                new StructurePlaceSettings(), level.getRandom(), 2),
                        "Regi encounter template could not be placed: " + species);
                List<PokemonEntity> spawned = level.getEntitiesOfClass(PokemonEntity.class,
                        new AABB(origin).inflate(4)).stream()
                        .filter(pokemon -> pokemon.getPokemon().getSpecies().getName().equalsIgnoreCase(species))
                        .toList();
                require(spawned.size() == 1, "Expected exactly one " + species + " encounter entity, found "
                        + spawned.size());
                PokemonEntity pokemon = spawned.getFirst();
                require(pokemon.getPokemon().getLevel() == Integer.parseInt(row[2]),
                        "Imported encounter changed level for " + species + ": got "
                                + pokemon.getPokemon().getLevel());
                pokemon.discard();
            }
            var bottomPool = pools.getValue(Identifier.parse("aventura:regis/snowpoint_temple_bottom"));
            require(bottomPool != null && templates.get(Identifier.parse("aventura:regis/snowpoint_temple_bottom")).isPresent(),
                    "Snowpoint Temple lower floor or puzzle link did not load");
            System.out.println("[Aventura GameTest] five rare Regi Mounds, Snowpoint Temple, and all six current Cobblemon encounter pieces loaded");
        } catch (Throwable failure) {
            context.fail(failure.toString());
            return;
        }
        context.succeed();
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 80)
    public void legendaryStructuresTreeMarkerRetainsDawnStoneAndTotemTrigger(GameTestHelper context) {
        Fixture f = new Fixture(context);
        try {
            Vec3 markerPos = context.absoluteVec(new Vec3(12.5, 6, 20.5));
            f.clearSite(markerPos);
            ServerPlayer player = f.player("tree-marker");
            player.setPos(markerPos);
            var dawnStone = f.level.registryAccess().lookupOrThrow(Registries.ITEM)
                    .getValue(Identifier.parse("cobblemon:dawn_stone"));
            require(dawnStone != null && !dawnStone.equals(Items.AIR), "Cobblemon Dawn Stone is not registered");
            f.command(player, markerPos, "summon minecraft:marker ~ ~ ~ {Tags:[\"tree\"]}");

            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(dawnStone));
            player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            f.command(player, markerPos, "function aventura:tick");
            require(f.level.getBlockState(BlockPos.containing(markerPos).above()).isAir(),
                    "Tree trigger activated without the source Totem requirement");

            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            f.command(player, markerPos, "function aventura:tick");
            require(f.level.getBlockState(BlockPos.containing(markerPos).above()).is(Blocks.REDSTONE_TORCH),
                    "Source tree marker did not activate with Dawn Stone and offhand Totem");
            System.out.println("[Aventura GameTest] LegendaryStructures tree marker still requires mainhand Dawn Stone and offhand Totem and activates the source torch");
        } catch (Throwable failure) {
            context.fail(failure.toString());
            return;
        } finally {
            f.close();
        }
        context.succeed();
    }

    private static int jigsawMaxDepth(JigsawStructure structure) {
        return jigsawField(structure, "maxDepth", Integer.class);
    }

    private static boolean jigsawExpansionHack(JigsawStructure structure) {
        return jigsawField(structure, "useExpansionHack", Boolean.class);
    }

    private static HeightProvider jigsawStartHeight(JigsawStructure structure) {
        return jigsawField(structure, "startHeight", HeightProvider.class);
    }

    @SuppressWarnings("unchecked")
    private static java.util.Optional<net.minecraft.world.level.levelgen.Heightmap.Types> jigsawHeightmap(JigsawStructure structure) {
        return jigsawField(structure, "projectStartToHeightmap", java.util.Optional.class);
    }

    private static int jigsawMaxDistance(JigsawStructure structure) {
        Object distance = jigsawField(structure, "maxDistanceFromCenter", Object.class);
        try {
            var field = distance.getClass().getDeclaredMethod("horizontal");
            field.setAccessible(true);
            return (int) field.invoke(distance);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("Could not inspect the decoded jigsaw maximum distance", ex);
        }
    }

    private static int spreadSalt(AbstractSpreadingStructurePlacement placement) {
        try {
            var field = AbstractSpreadingStructurePlacement.class.getDeclaredField("salt");
            field.setAccessible(true);
            return field.getInt(placement);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("Could not inspect the decoded random-spread salt", ex);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T jigsawField(JigsawStructure structure, String name, Class<T> type) {
        try {
            var field = JigsawStructure.class.getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(structure);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("Could not inspect decoded jigsaw field " + name, ex);
        }
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 160)
    public void legendsUntoldAdvancementsStartPersistentEncounters(GameTestHelper context) {
        Fixture f = new Fixture(context);
        String[] ids = {"mew", "xerneas", "walkingwake", "ironleaves"};
        String[] advancements = {"mew_ruins", "xerneas_tree", "walkingwake", "ironleaves"};
        String[] names = {"Mew", "Xerneas", "Walking Wake", "Iron Leaves"};
        int[] levels = {30, 50, 75, 75};
        int[] heights = {3, 3, 3, 3};
        Vec3[] positions = new Vec3[ids.length];
        for (int i = 0; i < ids.length; i++) {
            // Keep all five columns inside the GameTest's loaded area while
            // spacing them beyond the nearby-Pokemon exclusion radius.
            positions[i] = context.absoluteVec(new Vec3(8.5 + i * 13, 6, 20.5));
            f.clearSite(positions[i]);
        }
        context.runAfterDelay(2, () -> {
            try {
                for (int i = 0; i < ids.length; i++) {
                    String id = ids[i];
                    Vec3 altarPos = positions[i];
                    ServerPlayer player = f.player("lu-" + id);
                    player.setPos(altarPos);
                    f.pokemon(altarPos).forEach(PokemonEntity::discard);
                    f.command(player, altarPos,
                            "summon minecraft:interaction ~ ~1 ~ {Tags:[\"aventura.altar\",\"aventura.legends_untold\",\"aventura.lu." + id + "\"],width:1.5f,height:1.3f,response:1b}");
                    Interaction altar = f.onlyAltar(altarPos);
                    f.command(player, altarPos, "advancement grant @s only legends_untold:find_legendary");
                    if (id.equals("walkingwake") || id.equals("ironleaves"))
                        f.command(player, altarPos, "advancement grant @s only legends_untold:tera_dens");
                    f.command(player, altarPos, "advancement grant @s only legends_untold:" + advancements[i]);
                    List<PokemonEntity> encounters = f.pokemon(altarPos.add(0, heights[i], 0));
                    require(encounters.size() == 1,
                            "Legends Untold reward did not start one " + names[i] + " encounter: " + encounters.size());
                    PokemonEntity pokemon = encounters.getFirst();
                    require(pokemon.getPokemon().getSpecies().getName().equals(names[i]),
                            "Legends Untold advancement spawned the wrong species for " + id);
                    require(pokemon.getPokemon().getLevel() == levels[i],
                            "Legends Untold " + names[i] + " level changed");
                    require(pokemon.isPersistenceRequired() && pokemon.shouldBeSaved(),
                            "Legends Untold " + names[i] + " encounter is not persistent");
                    EncounterStore.Encounter entry = AventuraMod.storeFor(f.level.getServer()).get(altar.getUUID());
                    require(entry != null && entry.state() == EncounterStore.State.ACTIVE
                                    && entry.pokemon().equals(pokemon.getPokemon().getUuid()),
                            "Legends Untold reward did not register " + names[i] + " in the persistent ledger");
                    if (id.equals("mew")) {
                        f.command(player, altarPos, "function legends_untold:spawn_mew");
                        require(f.pokemon(altarPos).size() == 1,
                                "Repeated Legends Untold reward duplicated the active Mew");
                    }
                    pokemon.discard();
                }
                System.out.println("[Aventura GameTest] all four non-Rayquaza Legends Untold advancement rewards, species/levels, persistence and duplicate guard passed");
            } catch (Throwable failure) {
                context.fail(failure.toString());
                return;
            } finally {
                f.close();
            }
            context.succeed();
        });
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 120)
    public void legendsUntoldBlockedEncountersCanBeRetriedAtPedestals(GameTestHelper context) {
        Fixture f = new Fixture(context);
        Vec3 altarPos = context.absoluteVec(new Vec3(20.5, 6, 20.5));
        f.clearSite(altarPos);
        String[] species = {"mew", "xerneas", "walkingwake", "ironleaves"};
        String[] advancements = {"mew_ruins", "xerneas_tree", "walkingwake", "ironleaves"};
        String[] displayNames = {"Mew", "Xerneas", "Walking Wake", "Iron Leaves"};
        int[] levels = {30, 50, 75, 75};
        context.runAfterDelay(2, () -> {
            try {
                for (int i = 0; i < species.length; i++) {
                    String id = species[i];
                    String displayName = displayNames[i];
                    ServerPlayer player = f.player("lu-retry-" + id);
                    player.setPos(altarPos);
                    f.command(player, altarPos,
                            "summon minecraft:interaction ~ ~1 ~ {Tags:[\"aventura.altar\",\"aventura.legends_untold\",\"aventura.lu." + id + "\"],width:1.5f,height:1.3f,response:1b}");
                    Interaction altar = f.onlyAltar(altarPos);
                    f.command(player, altarPos, "spawnpokemonat ~1 ~ ~ pikachu level=5");
                    f.command(player, altarPos, "spawnpokemonat ~ ~4 ~ pikachu level=5");
                    require(f.pokemon(altarPos).stream().anyMatch(p ->
                                    p.getPokemon().getSpecies().getName().equals("Pikachu")),
                            "Could not create the nearby-Pokemon obstruction fixture for " + id);

                    f.command(player, altarPos, "advancement grant @s only legends_untold:find_legendary");
                    if (id.equals("walkingwake") || id.equals("ironleaves"))
                        f.command(player, altarPos, "advancement grant @s only legends_untold:tera_dens");
                    f.command(player, altarPos, "advancement grant @s only legends_untold:" + advancements[i]);
                    require(AventuraMod.storeFor(f.level.getServer()).get(altar.getUUID()) == null,
                            "Blocked initial " + id + " encounter was incorrectly recorded");
                    require(f.pokemon(altarPos).stream().noneMatch(p ->
                                    p.getPokemon().getSpecies().getName().equals(displayName)),
                            displayName + " spawned despite the occupied encounter area");

                    f.pokemon(altarPos).stream().filter(p -> p.distanceToSqr(altar.position().add(0, 3, 0)) < 1)
                            .forEach(PokemonEntity::discard);
                    f.click(altar, player, InteractionHand.MAIN_HAND);
                    List<PokemonEntity> spawned = f.pokemon(altarPos.add(0, 3, 0)).stream()
                            .filter(p -> p.getPokemon().getSpecies().getName().equals(displayName)).toList();
                    require(spawned.size() == 1,
                            "Clicking the " + id + " pedestal did not retry after its initial obstruction");
                    require(spawned.getFirst().getPokemon().getLevel() == levels[i],
                            "Retry changed the source encounter level for " + id);
                    EncounterStore.Encounter entry = AventuraMod.storeFor(f.level.getServer()).get(altar.getUUID());
                    require(entry != null && entry.state() == EncounterStore.State.ACTIVE
                                    && entry.pokemon().equals(spawned.getFirst().getPokemon().getUuid()),
                            "Retried " + id + " encounter was not persisted in the world ledger");
                    require(f.pokemon(altarPos).stream().anyMatch(p -> p.getPokemon().getSpecies().getName().equals("Pikachu")),
                            "A nearby Pokemon should remain present without blocking the encounter");
                    spawned.forEach(PokemonEntity::discard);
                    f.pokemon(altarPos).forEach(PokemonEntity::discard);
                    altar.discard();
                }
                System.out.println("[Aventura GameTest] all four blocked Legends Untold encounters can be retried from their pedestals after their advancements are consumed");
            } catch (Throwable failure) {
                context.fail(failure.toString());
                return;
            } finally {
                f.close();
            }
            context.succeed();
        });
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 160)
    public void legendsUntoldRayquazaAdvancementEvaluatesRealLocationCriteria(GameTestHelper context) {
        Fixture f = new Fixture(context);
        BlockPos foot = BlockPos.containing(context.absoluteVec(new Vec3(20.5, 8, 20.5)));
        Vec3 altarPos = new Vec3(foot.getX() + 0.5, foot.getY(), foot.getZ() + 0.5);
        f.clearSite(altarPos);
        context.runAfterDelay(2, () -> setupRayquazaLocationCriterion(context, f, foot, altarPos));
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 80)
    public void naturalStructureChestLootReferencesResolve(GameTestHelper context) {
        var level = context.getLevel();
        var manager = level.getServer().getStructureTemplateManager();
        var lootRegistry = level.getServer().reloadableRegistries().lookup()
                .lookupOrThrow(Registries.LOOT_TABLE);
        Map<String, Integer> foundLootTables = new java.util.HashMap<>();
        List<String> templates = List.of(
                "aventura:ice_cave", "aventura:mesa_peak", "aventura:power_plant_lower",
                "aventura:power_plant_upper", "aventura:sky_pillar", "aventura:team_rocket_hq",
                "legends_untold:mew_ruins", "legends_untold:psychic_den",
                "legends_untold:water_den", "legends_untold:xerneas_tree");
        try {
            for (String templateId : templates) {
                var template = manager.get(Identifier.parse(templateId)).orElseThrow(() ->
                        new AssertionError("Structure template missing during chest audit: " + templateId));
                for (var container : List.of(Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.BARREL)) {
                    for (var block : template.filterBlocks(BlockPos.ZERO, new StructurePlaceSettings(), container)) {
                        var blockEntity = block.nbt();
                        if (blockEntity == null || !blockEntity.contains("LootTable")) continue;
                        String table = blockEntity.getStringOr("LootTable", "");
                        require(!table.isBlank(), "Empty loot-table reference in " + templateId
                                + " at " + block.pos());
                        Identifier tableId = Identifier.parse(table);
                        require(lootRegistry.listElementIds().anyMatch(key -> key.identifier().equals(tableId)),
                                "Structure " + templateId + " references missing loot table " + table);
                        foundLootTables.merge(table, 1, Integer::sum);
                    }
                }
            }
            Map<String, Integer> expected = Map.of(
                    "legends_untold:chests/sky_pillar", 1,
                    "legends_untold:chests/tera_den", 2);
            require(foundLootTables.equals(expected),
                    "Loaded structure chest loot references changed: " + foundLootTables);
            System.out.println("[Aventura GameTest] loaded templates resolve their chest loot references, including the merged Jade Orb chest");
        } catch (Throwable failure) {
            context.fail(failure.toString());
            return;
        }
        context.succeed();
    }

    private void setupRayquazaLocationCriterion(GameTestHelper context, Fixture f, BlockPos foot, Vec3 altarPos) {
        try {
            ServerPlayer player = f.player("lu-ray-criterion");
            player.setPos(altarPos.add(0, 1, 0));
            f.command(player, altarPos, "function aventura:load");
            f.command(player, altarPos,
                    "summon minecraft:interaction ~ ~1 ~ {Tags:[\"aventura.altar\",\"aventura.sky\"],width:1.5f,height:1.3f,response:1b}");
            f.onlyAltar(altarPos);

            var structureKey = ResourceKey.create(Registries.STRUCTURE, Identifier.parse("aventura:sky_pillar"));
            Structure structure = f.level.registryAccess().lookupOrThrow(Registries.STRUCTURE)
                    .getOrThrow(structureKey).value();
            var manager = f.level.getServer().getStructureTemplateManager();
            StructurePoolElement element = StructurePoolElement.single("aventura:sky_pillar")
                    .apply(StructureTemplatePool.Projection.RIGID);
            var bounds = element.getBoundingBox(manager, foot, Rotation.NONE);
            var piece = new PoolElementStructurePiece(manager, element, foot, 0, Rotation.NONE,
                    bounds, LiquidSettings.IGNORE_WATERLOGGING);
            StructureStart start = new StructureStart(structure,
                    new ChunkPos(foot.getX() >> 4, foot.getZ() >> 4), 0, new PiecesContainer(List.of(piece)));
            require(start.isValid(), "Test Sky Pillar location fixture did not create a valid structure start");
            var structureChunk = f.level.getChunkAt(foot);
            f.level.structureManager().setStartForStructure(structure, start, structureChunk);
            f.level.structureManager().addReferenceForStructure(structure, start.getChunkPos().pack(), structureChunk);
            f.level.setBlock(foot, Blocks.ANDESITE.defaultBlockState(), 3);
            player.setPos(foot.getX() + 0.5, foot.getY() + 1, foot.getZ() + 0.5);
            f.command(player, altarPos, "advancement grant @s only legends_untold:find_legendary");
            f.command(player, altarPos, "advancement grant @s only legends_untold:sky_pillar");
            var weather = f.level.getWeatherData();
            weather.setClearWeatherTime(100000);
            weather.setRainTime(0);
            weather.setRaining(false);
            weather.setThunderTime(0);
            weather.setThundering(false);
            f.level.setRainLevel(0.0F);
            f.level.setThunderLevel(0.0F);
            f.command(player, altarPos, "time set noon");
            context.runAfterDelay(2, () -> finishRayquazaLocationCriterion(context, f, player, foot, altarPos, structure));
        } catch (Throwable failure) {
            f.close();
            context.fail(failure.toString());
        }
    }

    private void finishRayquazaLocationCriterion(GameTestHelper context, Fixture f, ServerPlayer player,
                                                  BlockPos foot, Vec3 altarPos, Structure structure) {
        boolean passed = false;
        try {
            // GameTest's embedded player is teleported and does not run normal gravity.
            // Model the supported state after verifying the block directly below it.
            player.setOnGround(true);
            var advancement = f.level.getServer().getAdvancements()
                    .get(Identifier.parse("legends_untold:spawn_rayquaza"));
            require(advancement != null, "Legends Untold Rayquaza advancement did not load");
            PlayerTrigger.TriggerInstance criterion = (PlayerTrigger.TriggerInstance) advancement.value()
                    .criteria().get("sky_pillar").triggerInstance();
            StructureStart foundStart = f.level.structureManager().getStructureAt(foot, structure);
            require(foundStart != null && foundStart.isValid(),
                    "Rayquaza advancement fixture is not recognized by Minecraft's structure predicate: " + foundStart);
            require(!f.level.isRaining() && !f.level.isThundering(),
                    "GameTest failed to establish the clear-weather part of Rayquaza's original criterion");
            require(f.level.getMaxLocalRawBrightness(player.blockPosition()) == 15,
                    "GameTest failed to establish light level 15 at the player's position: "
                            + f.level.getMaxLocalRawBrightness(player.blockPosition()));
            require(f.level.getBlockState(player.getOnPos()).is(Blocks.ANDESITE),
                    "GameTest player is not actually stepping on the allowed block: onPos=" + player.getOnPos()
                            + ", state=" + f.level.getBlockState(player.getOnPos()) + ", fixture=" + foot
                            + ", onGround=" + player.onGround());
            require(player.onGround(), "GameTest player has not landed on the Sky Pillar trigger block yet");

            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            CriteriaTriggers.LOCATION.trigger(player);
            require(!player.getAdvancements().getOrStartProgress(advancement).isDone(),
                    "Rayquaza location advancement completed without the Jade Orb");
            require(f.pokemon(altarPos.add(0, 4, 0)).isEmpty(),
                    "Rayquaza spawned before satisfying its Jade Orb criterion");
            require(!criterion.player().orElseThrow().value().test(EntityPredicate.createContext(player, player)),
                    "Rayquaza location predicate matched after removing its required Jade Orb");

            f.command(player, altarPos, "function aventura:admin/jade_orb");
            var locationCondition = criterion.player().orElseThrow().value();
            require(locationCondition.test(EntityPredicate.createContext(player, player)),
                    "Decoded Rayquaza location predicate rejected valid structure/weather/light/block/Jade Orb: "
                            + player.getMainHandItem().getComponents() + "; parts="
                            + describeRayquazaPredicate(locationCondition, player));
            CriteriaTriggers.LOCATION.trigger(player);
            require(player.getAdvancements().getOrStartProgress(advancement).isDone(),
                    "Real location trigger failed to record discovery at the unified Sky Pillar");
            require(f.pokemon(altarPos.add(0, 4, 0)).isEmpty(),
                    "Discovery advancement launched a duplicate Rayquaza spawn path");
            require(player.getMainHandItem().is(Items.ECHO_SHARD),
                    "Discovery advancement consumed the Jade Orb outside the encounter trigger");
            System.out.println("[Aventura GameTest] Rayquaza discovery advancement targets the unified Sky Pillar without a second spawn path");
            passed = true;
        } catch (Throwable failure) {
            context.fail(failure.toString());
        } finally {
            f.close();
        }
        if (passed) context.succeed();
    }

    private static String describeRayquazaPredicate(LootItemCondition condition, ServerPlayer player) {
        try {
            var termsField = AllOfCondition.class.getSuperclass().getDeclaredField("terms");
            termsField.setAccessible(true);
            var terms = (net.minecraft.core.HolderSet<LootItemCondition>) termsField.get(condition);
            var context = EntityPredicate.createContext(player, player);
            List<String> details = new ArrayList<>();
            for (var holder : terms.stream().toList()) {
                LootItemCondition term = holder.value();
                String detail = term.getClass().getSimpleName() + "=" + term.test(context);
                if (term instanceof LootItemEntityPropertyCondition properties && properties.predicate().isPresent()) {
                    EntityPredicate predicate = properties.predicate().orElseThrow();
                    var partsField = EntityPredicate.class.getDeclaredField("parts");
                    partsField.setAccessible(true);
                    Map<?, ?> parts = (Map<?, ?>) partsField.get(predicate);
                    List<String> tests = new ArrayList<>();
                    for (Object part : parts.values()) {
                        EntitySubPredicate subPredicate = (EntitySubPredicate) part;
                        tests.add(subPredicate.getClass().getSimpleName() + "="
                                + subPredicate.matches(player, (ServerLevel) player.level(), player.position())
                                + ":" + subPredicate);
                    }
                    detail += " " + tests;
                }
                details.add(detail + ":" + term);
            }
            return details.toString();
        } catch (ReflectiveOperationException failure) {
            return "diagnostic failed: " + failure;
        }
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 160)
    public void retiredLegendsUntoldRayquazaPedestalCannotStartDuplicateEncounter(GameTestHelper context) {
        Fixture f = new Fixture(context);
        Vec3 altarPos = context.absoluteVec(new Vec3(18.5, 6, 20.5));
        f.clearSite(altarPos);
        context.runAfterDelay(2, () -> {
            try {
                ServerPlayer player = f.player("lu-ray-click");
                player.setPos(altarPos);
                f.command(player, altarPos, "function aventura:load");
                f.command(player, altarPos,
                        "summon minecraft:interaction ~ ~1 ~ {Tags:[\"aventura.altar\",\"aventura.legends_untold\",\"aventura.lu.rayquaza\"],width:1.5f,height:1.3f,response:1b}");
                Interaction altar = f.onlyAltar(altarPos);

                f.command(player, altarPos, "function aventura:load");
                f.click(altar, player, InteractionHand.MAIN_HAND);
                require(f.pokemon(altarPos.add(0, 4, 0)).isEmpty(),
                        "Retired Legends Untold pedestal spawned a duplicate Rayquaza");

                f.command(player, altarPos, "function aventura:admin/jade_orb");
                require(player.getMainHandItem().is(Items.ECHO_SHARD),
                        "Jade Orb function did not place the unified encounter item in the main hand");
                f.click(altar, player, InteractionHand.MAIN_HAND);

                require(f.pokemon(altarPos.add(0, 4, 0)).stream()
                                .noneMatch(pokemon -> pokemon.getPokemon().getSpecies().getName().equals("Rayquaza")),
                        "Retired Legends Untold pedestal still starts a duplicate Rayquaza encounter");
                require(player.getMainHandItem().is(Items.ECHO_SHARD),
                        "Retired Legends Untold pedestal consumed the Jade Orb instead of directing the player to the unified pillar");
                require(AventuraMod.storeFor(f.level.getServer()).get(altar.getUUID()) == null,
                        "Retired Legends Untold pedestal created a second persistent encounter");
                System.out.println("[Aventura GameTest] legacy Legends Untold Rayquaza pedestal no longer starts a duplicate encounter");
            } catch (Throwable failure) {
                context.fail(failure.toString());
                return;
            } finally {
                f.close();
            }
            context.succeed();
        });
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 200)
    public void shippedFunctionsValidateClicksCostCooldownAndTwoPlayers(GameTestHelper context) {
        Fixture fixture = new Fixture(context);
        Vec3 altarPos = context.absoluteVec(new Vec3(20.5, 6, 20.5));
        fixture.clearSite(altarPos);
        fixture.clearSite(altarPos.add(48,0,0));
        context.runAfterDelay(2, () -> runScenario(context, fixture, altarPos));
    }

    private void runScenario(GameTestHelper context, Fixture fixture, Vec3 altarPos) {
        Fixture f = fixture;
        try {
            var worldSpawnPool = CobblemonSpawnPools.WORLD_SPAWN_POOL;
            var legendaryWildSpawns = Map.of(
                    "legends-untold-articuno", "articuno",
                    "legends-untold-zapdos", "zapdos",
                    "legends-untold-moltres", "moltres");
            for (var expectedSpawn : legendaryWildSpawns.entrySet()) {
                var detail = worldSpawnPool.getDetails().stream()
                        .filter(spawn -> spawn.getId().equals(expectedSpawn.getKey()))
                        .findFirst().orElse(null);
                require(detail instanceof PokemonSpawnDetail,
                        "Imported natural legendary spawn did not register: " + expectedSpawn.getKey());
                var pokemonSpawn = (PokemonSpawnDetail) detail;
                require(expectedSpawn.getValue().equals(pokemonSpawn.getPokemon().getSpecies())
                                && pokemonSpawn.getBucket().equals("ultra-rare")
                                && pokemonSpawn.getLevelRange() != null
                                && pokemonSpawn.getLevelRange().getFirst() == 45
                                && pokemonSpawn.getLevelRange().getLast() == 70,
                        "Imported natural legendary spawn changed species, rarity bucket, or level range: "
                                + expectedSpawn.getKey());
            }
            var spawnSpawner = new BasicSpawner("aventura-gametest", worldSpawnPool, 1.0F,
                    Map.of("ultra-rare", 1.0F));
            BlockPos spawnPos = BlockPos.containing(context.absoluteVec(new Vec3(8.5, 2, 8.5)));
            int zoneBaseX = spawnPos.getX() - 4;
            int zoneBaseY = spawnPos.getY() - 4;
            int zoneBaseZ = spawnPos.getZ() - 4;
            var zoneBlocks = new SpawningZone.BlockData[9][9][9];
            var skyLevels = new Integer[9][9];
            for (int x = 0; x < 9; x++) {
                for (int y = 0; y < 9; y++) {
                    for (int z = 0; z < 9; z++) {
                        var state = y == 3 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
                        zoneBlocks[x][y][z] = new SpawningZone.BlockData(state, 15, 15);
                    }
                }
                java.util.Arrays.fill(skyLevels[x], Integer.valueOf(zoneBaseY + 4));
            }
            var spawnCause = new SpawnCause(spawnSpawner, null);
            var zone = new SpawningZone(spawnCause, f.level, zoneBaseX, zoneBaseY, zoneBaseZ,
                    zoneBlocks, skyLevels, List.of(), List.of());
            var validPosition = new GroundedSpawnablePosition(spawnCause, f.level, spawnPos, 15, 15,
                    true, new ArrayList<SpawningInfluence>(), 5, List.of(Blocks.STONE.defaultBlockState()), zone);
            var matchingBirds = spawnSpawner.getMatchingSpawns("ultra-rare", validPosition).stream()
                    .filter(detail -> legendaryWildSpawns.containsKey(detail.getId()))
                    .map(detail -> detail.getId()).collect(java.util.stream.Collectors.toSet());
            require(matchingBirds.equals(legendaryWildSpawns.keySet()),
                    "Cobblemon did not select all three imported birds at an open-sky Overworld position: "
                            + matchingBirds);
            Map<String, PokemonSpawnDetail> birdDetails = new java.util.HashMap<>();
            for (var detail : worldSpawnPool.getDetails()) {
                if (detail instanceof PokemonSpawnDetail pokemonDetail
                        && legendaryWildSpawns.containsKey(detail.getId())) {
                    birdDetails.put(detail.getId(), pokemonDetail);
                }
            }
            var articunoSpawnDetail = birdDetails.get("legends-untold-articuno");
            var zapdosSpawnDetail = birdDetails.get("legends-untold-zapdos");
            var moltresSpawnDetail = birdDetails.get("legends-untold-moltres");
            var weather = f.level.getWeatherData();
            weather.setClearWeatherTime(12000);
            weather.setRainTime(0);
            weather.setRaining(false);
            weather.setThunderTime(0);
            weather.setThundering(false);
            f.level.setRainLevel(0.0F);
            f.level.setThunderLevel(0.0F);
            require(Math.abs(validPosition.getWeight(moltresSpawnDetail) - 3.0F) < 0.0001F,
                    "Moltres should receive its 2x clear-sky multiplier at sky light 15");
            weather.setClearWeatherTime(0);
            weather.setRainTime(12000);
            weather.setRaining(true);
            weather.setThunderTime(0);
            weather.setThundering(false);
            f.level.setRainLevel(1.0F);
            f.level.setThunderLevel(0.0F);
            require(Math.abs(validPosition.getWeight(articunoSpawnDetail) - 4.0F) < 0.0001F
                            && Math.abs(validPosition.getWeight(moltresSpawnDetail) - 1.5F) < 0.0001F,
                    "Rain should double Articuno's weight and remove Moltres's clear-weather bonus");
            weather.setThunderTime(12000);
            weather.setThundering(true);
            f.level.setThunderLevel(1.0F);
            require(Math.abs(validPosition.getWeight(zapdosSpawnDetail) - 4.0F) < 0.0001F,
                    "Thunderstorms should double Zapdos's weight");
            weather.setClearWeatherTime(12000);
            weather.setRainTime(0);
            weather.setRaining(false);
            weather.setThunderTime(0);
            weather.setThundering(false);
            f.level.setRainLevel(0.0F);
            f.level.setThunderLevel(0.0F);
            var undergroundPosition = new GroundedSpawnablePosition(spawnCause, f.level, spawnPos, 15, 15,
                    false, new ArrayList<SpawningInfluence>(), 5, List.of(Blocks.STONE.defaultBlockState()), zone);
            var undergroundBirds = spawnSpawner.getMatchingSpawns("ultra-rare", undergroundPosition).stream()
                    .filter(detail -> legendaryWildSpawns.containsKey(detail.getId()))
                    .map(detail -> detail.getId()).toList();
            require(undergroundBirds.isEmpty(),
                    "Imported legendary birds should reject positions without sky access: " + undergroundBirds);
            System.out.println("[Aventura GameTest] all three natural bird spawns are selectable under valid Overworld conditions, weather multipliers match the source, and underground positions reject them");
            for (String id : List.of("load", "tick", "admin/relic", "admin/place_altar",
                    "admin/enable_pilot_extension", "admin/disable_pilot_extension",
                    "admin/pilot_extension_status", "ritual/extension_disabled",
                    "admin/place_aligned", "admin/placement_blocked", "altar/dispatch",
                    "guardian/proximity_dispatch", "guardian/proximity_blastoise",
                    "guardian/proximity_charizard", "guardian/proximity_venusaur",
                    "team_rocket/teleport_up", "team_rocket/teleport_down",
                    "legends_untold/click_mew", "legends_untold/click_xerneas",
                    "legends_untold/click_walkingwake", "legends_untold/click_ironleaves",
                    "legends_untold/click_rayquaza", "legends_untold/need_jade_orb",
                    "ritual/attempt", "ritual/spawn", "ritual/active", "ritual/busy", "ritual/cooldown", "ritual/wrong_item",
                    "ritual/occupied", "ritual/blocked", "ritual/failed")) {
                require(f.level.getServer().getFunctions().get(Identifier.parse("aventura:" + id)).isPresent(),
                        "Shipped function did not compile/load: " + id);
            }
            for (String id : List.of("catch_rayquaza", "give_comet_shard", "reminder", "tick",
                    "reset_ironleaves", "reset_mew",
                    "reset_rayquaza", "reset_walkingwake", "reset_xerneas",
                    "spawn_ironleaves", "spawn_mew", "spawn_rayquaza", "spawn_walkingwake",
                    "spawn_xerneas", "spawn_ironleaves_fallback", "spawn_mew_fallback",
                    "spawn_rayquaza_fallback", "spawn_walkingwake_fallback", "spawn_xerneas_fallback")) {
                require(f.level.getServer().getFunctions().get(Identifier.parse("legends_untold:" + id)).isPresent(),
                        "Imported Legends Untold function did not compile/load: " + id);
            }
            for (String removedPlaceholderConversion : List.of("replace_jade_orb", "replace_mew_dna")) {
                require(f.level.getServer().getFunctions()
                                .get(Identifier.parse("legends_untold:" + removedPlaceholderConversion)).isEmpty(),
                        "Obsolete inventory-wide placeholder conversion is still available: "
                                + removedPlaceholderConversion);
            }
            for (String id : List.of("find_legendary", "sky_pillar", "spawn_rayquaza",
                    "mew_ruins", "obtain_mew_dna", "tera_dens", "walkingwake",
                    "ironleaves", "xerneas_tree")) {
                require(f.level.getServer().getAdvancements().get(Identifier.parse("legends_untold:" + id)) != null,
                        "Legends Untold advancement did not load: " + id);
            }
            for (String id : List.of("sky_pillar", "ice_cave", "mesa_peak", "power_plant", "team_rocket_hq")) {
                require(f.level.registryAccess().lookupOrThrow(Registries.STRUCTURE)
                                .containsKey(Identifier.parse("aventura:" + id)),
                        "LegendaryStructures structure did not load: " + id);
                require(f.level.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET)
                                .containsKey(Identifier.parse("aventura:" + id)),
                        "LegendaryStructures structure set did not load: " + id);
                require(f.level.registryAccess().lookupOrThrow(Registries.TEMPLATE_POOL)
                                .containsKey(Identifier.parse("aventura:" + id)),
                        "LegendaryStructures template pool did not load: " + id);
                String templateId = id.equals("power_plant") ? "power_plant_upper" : id;
                require(f.level.getServer().getStructureTemplateManager()
                                .get(Identifier.parse("aventura:" + templateId)).isPresent(),
                        "LegendaryStructures NBT template did not load: " + templateId);
                if (id.equals("team_rocket_hq")) requireImportedRocketTriggers(f, templateId);
            }
            requireImportedSourceMarkers(f, "sky_pillar", "pillar", 1);
            var skyTemplate = f.level.getServer().getStructureTemplateManager()
                    .get(Identifier.parse("aventura:sky_pillar")).orElseThrow();
            var skyBarriers = skyTemplate.filterBlocks(BlockPos.ZERO, new StructurePlaceSettings(), Blocks.BARRIER);
            require(skyBarriers.size() == 42,
                    "Sky Pillar must retain all 42 invisible source barriers, found " + skyBarriers.size());
            var skyWires = skyTemplate.filterBlocks(BlockPos.ZERO, new StructurePlaceSettings(), Blocks.REDSTONE_WIRE);
            require(skyWires.isEmpty(), "Sky Pillar retained obsolete redstone wires");
            require(skyTemplate.filterBlocks(BlockPos.ZERO, new StructurePlaceSettings(), Blocks.PISTON).isEmpty(),
                    "Sky Pillar retained its obsolete circuit piston");
            require(f.level.registryAccess().lookupOrThrow(Registries.TEMPLATE_POOL)
                            .containsKey(Identifier.parse("aventura:power_plant_lower")),
                    "LegendaryStructures lower Power Plant pool did not load");
            require(f.level.getServer().getStructureTemplateManager()
                            .get(Identifier.parse("aventura:power_plant_lower")).isPresent(),
                    "LegendaryStructures lower Power Plant NBT template did not load");
            requireImportedSourceMarkers(f, "power_plant_lower", "beacon", 1);
            requireImportedSourceMarkers(f, "power_plant_lower", "netherite", 1);
            requireImportedSourceMarkers(f, "power_plant_lower", "emerald", 1);
            for (String id : List.of("mew_ruins", "psychic_den", "water_den", "xerneas_tree")) {
                require(f.level.registryAccess().lookupOrThrow(Registries.STRUCTURE)
                                .containsKey(Identifier.parse("legends_untold:" + id)),
                        "Legends Untold structure did not load: " + id);
                require(f.level.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET)
                                .containsKey(Identifier.parse("legends_untold:" + id)),
                        "Legends Untold structure set did not load: " + id);
                require(f.level.registryAccess().lookupOrThrow(Registries.TEMPLATE_POOL)
                                .containsKey(Identifier.parse("legends_untold:" + id)),
                        "Legends Untold template pool did not load: " + id);
                require(f.level.getServer().getStructureTemplateManager()
                                .get(Identifier.parse("legends_untold:" + id)).isPresent(),
                        "Legends Untold NBT template did not load: " + id);
            }
            require(!f.level.registryAccess().lookupOrThrow(Registries.STRUCTURE)
                            .containsKey(Identifier.parse("legends_untold:sky_pillar"))
                            && !f.level.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET)
                            .containsKey(Identifier.parse("legends_untold:sky_pillar"))
                            && !f.level.registryAccess().lookupOrThrow(Registries.TEMPLATE_POOL)
                            .containsKey(Identifier.parse("legends_untold:sky_pillar"))
                            && f.level.getServer().getStructureTemplateManager()
                            .get(Identifier.parse("legends_untold:sky_pillar")).isEmpty(),
                    "Duplicate Legends Untold Sky Pillar remains in the runtime datapack");
            ServerPlayer first = f.player("altar-test-one");
            var mewFossil = Fossils.getByIdentifier(Identifier.parse("cobblemon:mew"));
            var mewtwoFossil = Fossils.getByIdentifier(Identifier.parse("cobblemon:mewtwo"));
            require(mewFossil != null && mewtwoFossil != null,
                    "Imported Mew and Mewtwo fossils were not loaded into Cobblemon's live fossil registry");
            require(mewFossil.getResult().getSpecies().equals("mewtwo")
                            && mewFossil.getResult().getLevel() == 1
                            && mewtwoFossil.getResult().getSpecies().equals("mewtwo")
                            && mewtwoFossil.getResult().getLevel() == 50,
                    "Imported fossil results differ from the source data");
            var mewSpecies = PokemonSpecies.getByIdentifier(Identifier.parse("cobblemon:mew"));
            require(mewSpecies != null && mewSpecies.getShoulderMountable()
                            && !mewSpecies.getMoves().getAllLegalMoves().isEmpty()
                            && mewSpecies.getRiding() != null,
                    "Mew species addition replaced Cobblemon's current moves or riding/shoulder properties");
            require(mewSpecies.getDrops().getEntries().size() == 1
                            && mewSpecies.getDrops().getEntries().getFirst() instanceof ItemDropEntry,
                    "Legends Untold Mew species addition did not register a single item drop");
            var mewDnaDrop = (ItemDropEntry) mewSpecies.getDrops().getEntries().getFirst();
            var selectedMewDrops = mewSpecies.getDrops().getDrops(mewSpecies.getDrops().getAmount(), null);
            require(mewDnaDrop.getItem().equals(Identifier.parse("minecraft:paper"))
                            && mewDnaDrop.getPercentage() == 100F
                            && mewDnaDrop.getComponents() != null
                            && mewDnaDrop.getComponents().getAsJsonObject().has("minecraft:custom_data")
                            && selectedMewDrops.size() == 1 && selectedMewDrops.getFirst() == mewDnaDrop,
                    "Mew's guaranteed drop is not the tagged Mew DNA item required by the fossil recipes");
            BlockPos mewDropPos = BlockPos.containing(altarPos).above();
            mewDnaDrop.drop(null, f.level, new Vec3(mewDropPos.getX() + 0.5,
                    mewDropPos.getY(), mewDropPos.getZ() + 0.5), null);
            ItemEntity droppedDna = f.level.getEntitiesOfClass(ItemEntity.class,
                            new AABB(mewDropPos).inflate(2)).stream()
                    .filter(item -> Fossils.isFossilIngredient(item.getItem()))
                    .findFirst().orElse(null);
            require(droppedDna != null,
                    "Executing Mew's actual drop table did not create a fossil-compatible Mew DNA item");
            System.out.println("[Aventura GameTest] Mew DNA is a guaranteed tagged drop; Cobblemon Mew data remains intact");
            require(Fossils.isFossilIngredient(droppedDna.getItem()),
                    "The actual Mew drop is not recognized by Cobblemon's fossil ingredient registry");
            ItemStack ordinaryPaper = new ItemStack(Items.PAPER);
            require(!Fossils.isFossilIngredient(ordinaryPaper),
                    "Ordinary paper incorrectly matched the imported Mew DNA fossil ingredient");
            System.out.println("[Aventura GameTest] actual Mew drop is recognized by both live fossil recipes");
            String[] importedLootTables = {
                    "legends_untold:archaeology/mew_ruins", "legends_untold:archaeology/sky_pillar",
                    "legends_untold:archaeology/xerneas_tree", "legends_untold:chests/sky_pillar",
                    "legends_untold:chests/tera_den", "legends_untold:sets/legendary_items",
                    "cobblemon:injection/chests/abandoned_mineshaft",
                    "cobblemon:injection/chests/ancient_city",
                    "cobblemon:injection/chests/bastion_bridge",
                    "cobblemon:injection/chests/bastion_hoglin_stable",
                    "cobblemon:injection/chests/bastion_other",
                    "cobblemon:injection/chests/bastion_treasure",
                    "cobblemon:injection/chests/end_city_treasure",
                    "cobblemon:injection/chests/igloo_chest",
                    "cobblemon:injection/chests/jungle_temple",
                    "cobblemon:injection/chests/nether_bridge",
                    "cobblemon:injection/chests/pillager_outpost",
                    "cobblemon:injection/chests/shipwreck_supply",
                    "cobblemon:injection/chests/simple_dungeon",
                    "cobblemon:injection/chests/stronghold_corridor",
                    "cobblemon:injection/chests/woodland_mansion",
                    "cobblemon:ruins/gilded_chests/ruins"
            };
            var lootRegistry = f.level.getServer().reloadableRegistries().lookup()
                    .lookupOrThrow(Registries.LOOT_TABLE);
            for (String table : importedLootTables) {
                Identifier tableId = Identifier.parse(table);
                require(lootRegistry.listElementIds().anyMatch(key -> key.identifier().equals(tableId)),
                        "Imported loot table did not register: " + table);
                first.getInventory().clearContent();
                f.loot(first, altarPos, table);
            }
            System.out.println("[Aventura GameTest] all " + importedLootTables.length
                    + " imported Legends Untold and Cobblemon loot tables loaded and executed");
            require(f.loot(first, altarPos, "legends_untold:chests/sky_pillar") > 0,
                    "Legends Untold Sky Pillar loot table did not generate loot");
            require(f.loot(first, altarPos, "legends_untold:archaeology/mew_ruins") > 0,
                    "Legends Untold Mew archaeology loot table did not generate loot");
            int injectedLoot = 0;
            for (int i = 0; i < 20; i++)
                injectedLoot += f.loot(first, altarPos, "cobblemon:injection/chests/jungle_temple");
            require(injectedLoot > 0,
                    "Legends Untold Cobblemon jungle temple loot injection did not generate loot");
            f.clearSite(altarPos);
            first.setPos(altarPos);
            BlockPos protectedPos = BlockPos.containing(altarPos).offset(3, -1, 3);
            f.level.setBlock(protectedPos, Blocks.CHEST.defaultBlockState(), 3);
            f.command(first, altarPos, "function aventura:admin/place_altar");
            require(f.altars(altarPos).isEmpty(), "Refused placement still created an altar");
            require(f.level.getBlockState(protectedPos).is(Blocks.CHEST), "Placement overwrote a protected container");
            require(f.level.getBlockState(BlockPos.containing(altarPos)).isAir(), "Refused placement modified the pedestal");
            f.level.setBlock(protectedPos, Blocks.AIR.defaultBlockState(), 3);
            f.command(first, altarPos, "function aventura:admin/place_altar");
            Interaction altar = f.onlyAltar(altarPos);
            require(f.level.getBlockState(BlockPos.containing(altarPos)).is(Blocks.CRYING_OBSIDIAN), "Pedestal was not placed");

            f.command(first, altarPos, "data remove storage aventura:config pilot_extension");
            f.command(first, altarPos, "function aventura:load");
            first.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BLAZE_POWDER, 2));
            f.click(altar, first, InteractionHand.MAIN_HAND);
            require(f.score(first, "av.result") == -9,
                    "The optional pilot ritual extension should be disabled by default");
            require(f.pokemon(altarPos).isEmpty(), "Disabled pilot extension invoked a Pokemon");
            require(first.getMainHandItem().getCount() == 2,
                    "Disabled pilot extension consumed the offered item");

            f.command(first, altarPos, "function aventura:admin/enable_pilot_extension");
            f.command(first, altarPos, "function aventura:load");
            f.click(altar, first, InteractionHand.MAIN_HAND);
            require(f.score(first, "av.result") == -3, "Wrong-item callback did not execute");
            require(f.pokemon(altarPos).isEmpty(), "Ordinary blaze powder invoked a Pokemon");
            require(first.getMainHandItem().getCount() == 2, "Wrong item was consumed");

            f.command(first, altarPos, "function aventura:admin/disable_pilot_extension");
            first.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BLAZE_POWDER, 1));
            f.click(altar, first, InteractionHand.MAIN_HAND);
            require(f.score(first, "av.result") == -9 && first.getMainHandItem().getCount() == 1,
                    "Disabling the pilot extension did not refuse the altar and preserve its item");
            f.command(first, altarPos, "function aventura:admin/enable_pilot_extension");

            f.giveRelic(first);
            ItemStack relic = first.getMainHandItem().copy();
            first.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            first.setItemInHand(InteractionHand.OFF_HAND, relic);
            f.click(altar, first, InteractionHand.OFF_HAND);
            require(f.score(first, "av.result") == -3, "Offhand callback used the wrong branch");
            require(f.pokemon(altarPos).isEmpty(), "Offhand-only relic bypassed the mainhand requirement");
            require(first.getOffhandItem().getCount() == 1, "Offhand relic was consumed");
            first.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            first.setItemInHand(InteractionHand.MAIN_HAND, relic);

            BlockPos obstruction = BlockPos.containing(altar.position()).above(3);
            f.level.setBlock(obstruction, Blocks.STONE.defaultBlockState(), 3);
            f.click(altar, first, InteractionHand.MAIN_HAND);
            require(f.score(first, "av.result") == -6, "Obstruction callback did not execute");
            require(f.pokemon(altarPos).isEmpty(), "Obstructed spawn space was accepted");
            require(first.getMainHandItem().getCount() == 1, "Obstruction consumed the relic");
            f.level.setBlock(obstruction, Blocks.AIR.defaultBlockState(), 3);

            f.click(altar, first, InteractionHand.MAIN_HAND);
            List<PokemonEntity> encounter = f.pokemon(altarPos);
            require(encounter.size() == 1, "Valid ritual did not create exactly one Pokemon: " + encounter.size());
            PokemonEntity moltres = encounter.getFirst();
            require(moltres.getPokemon().getSpecies().getName().equals("Moltres"), "Spawned the wrong species");
            require(moltres.getPokemon().getLevel() == 70, "Spawned the wrong level");
            require(moltres.entityTags().contains("aventura.pilot"), "New encounter is not identifiable");
            require(f.score(first, "av.result") == 1, "Success callback did not execute");
            require(first.getMainHandItem().isEmpty(), "Successful ritual did not consume the relic");
            require(f.score(first, "av.cooldown") == 1200, "Player cooldown was not recorded");
            require(f.score(altar, "av.busy") == 1200, "Altar cooldown was not recorded");
            require(moltres.isPersistenceRequired() && moltres.shouldBeSaved(),
                    "Ritual target is not persistent/saveable in the world");
            var saved = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
                    net.minecraft.util.ProblemReporter.DISCARDING, f.level.registryAccess());
            require(moltres.saveAsPassenger(saved), "Ritual Pokemon refused serialization");
            var restored = EntityType.loadEntityRecursive(saved.buildResult(), f.level,
                    new net.minecraft.world.entity.EntitySpawnRequest(net.minecraft.world.entity.EntitySpawnReason.LOAD, false),
                    entity -> entity);
            require(restored instanceof PokemonEntity copy && copy.getUUID().equals(moltres.getUUID())
                    && copy.getPokemon().getUuid().equals(moltres.getPokemon().getUuid()) && copy.isPersistenceRequired(),
                    "Entity/Pokemon identity or persistence flag changed during save/load");
            var diskLedger = new EncounterStore(f.level.getServer()
                    .getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("aventura/encounters-v1.json"));
            require(!diskLedger.canBegin(altar.getUUID(), first.getUUID()), "Reopening actual world ledger lost the active guard");
            UUID original = moltres.getUUID();

            f.giveRelic(first);
            f.click(altar, first, InteractionHand.MAIN_HAND);
            require(f.pokemon(altarPos).size() == 1 && f.pokemon(altarPos).getFirst().getUUID().equals(original),
                    "Repeated click duplicated/replaced the encounter");
            require(first.getMainHandItem().getCount() == 1, "Cooldown consumed another relic");

            ServerPlayer second = f.player("altar-test-two");
            second.setPos(altarPos.add(0, 0, 2));
            f.giveRelic(second);
            f.click(altar, second, InteractionHand.MAIN_HAND);
            require(f.pokemon(altarPos).size() == 1, "Second player bypassed altar cooldown");
            require(second.getMainHandItem().getCount() == 1, "Busy altar charged the second player");
            require(f.score(second, "av.cooldown") == 0, "A rejected player inherited the other player's cooldown");

            Vec3 otherPos = altarPos.add(48, 0, 0);
            f.clearSite(otherPos);
            second.setPos(otherPos);
            f.command(second, otherPos, "function aventura:admin/place_altar");
            context.startSequence().thenWaitUntil(() ->
                    context.assertTrue(f.altars(otherPos).size() == 1, "Waiting for second clickable altar"))
                    .thenExecute(() -> finishScenario(context, f, first, second, altarPos, otherPos, altar, moltres));
        } catch (Throwable failure) { f.close(); context.fail(failure.toString()); }
    }

    private void finishScenario(GameTestHelper context, Fixture f, ServerPlayer first, ServerPlayer second,
                                Vec3 altarPos, Vec3 otherPos, Interaction altar, PokemonEntity moltres) {
        try (f) {
            Interaction otherAltar = f.onlyAltar(otherPos);
            f.click(otherAltar, first, InteractionHand.MAIN_HAND);
            require(f.score(first, "av.result") == -2 && first.getMainHandItem().getCount() == 1,
                    "Personal cooldown did not protect an independent altar/cost");
            require(f.pokemon(otherPos).isEmpty(), "Personal cooldown still spawned a Pokemon");
            Vec3 originalPosition = moltres.position();
            moltres.setPos(otherAltar.position().add(0,3,0));
            f.click(otherAltar, second, InteractionHand.MAIN_HAND);
            require(f.score(second, "av.result") == -5 && second.getMainHandItem().getCount() == 1,
                    "Nearby Pokemon did not block the ritual without cost");
            moltres.setPos(originalPosition);
            f.click(otherAltar, second, InteractionHand.MAIN_HAND);
            require(f.pokemon(otherPos).size() == 1, "Independent altar did not work for the other player");
            require(f.pokemon(altarPos).size() == 1, "Other altar affected the first encounter");
            require(second.getMainHandItem().isEmpty(), "Independent successful ritual did not consume its own relic");

            int playerCooldown = f.score(first, "av.cooldown");
            int altarCooldown = f.score(altar, "av.busy");
            f.command(first, altar.position(), "function aventura:load");
            require(f.score(first, "av.cooldown") == playerCooldown && f.score(altar, "av.busy") == altarCooldown,
                    "Load function reset persisted cooldown values");
            f.command(first, altar.position(), "function aventura:tick");
            require(f.score(first, "av.cooldown") == playerCooldown - 1 && f.score(altar, "av.busy") == altarCooldown - 1,
                    "Tick did not advance loaded player/altar cooldowns");
            require(!altar.entityTags().contains("aventura.handling") && !otherAltar.entityTags().contains("aventura.handling"),
                    "Dispatch left a transient altar tag behind");
            // A target leaving the loaded altar area must not permit a second invocation.
            f.command(first, altar.position(), "scoreboard players set @s av.cooldown 0");
            f.command(first, altar.position(), "scoreboard players set @e[type=minecraft:interaction,tag=aventura.altar,distance=..2,limit=1] av.busy 0");
            Vec3 away = moltres.position();
            try {
                moltres.setPos(altarPos.add(160, 3, 0));
                f.click(altar, first, InteractionHand.MAIN_HAND);
                require(f.pokemon(altarPos).isEmpty() && first.getMainHandItem().getCount() == 1,
                        "Active encounter leaving the altar allowed duplication/charged another relic");
            } finally { moltres.setPos(away); }
            var ledger = AventuraMod.storeFor(f.level.getServer());
            require(ledger.get(altar.getUUID()).pokemon().equals(moltres.getPokemon().getUuid()), "Ledger has wrong Pokemon identity");
            require(ledger.get(altar.getUUID()).owner().equals(first.getUUID()), "Ledger has wrong summoner");
            var otherPokemon = f.pokemon(otherPos).getFirst();
            otherPokemon.getPokemon().setCurrentHealth(0);
            require(ledger.get(otherAltar.getUUID()).state() == EncounterStore.State.DEFEATED,
                    "Real Pokemon faint did not resolve the encounter");
            var capture = new com.cobblemon.mod.common.api.events.pokemon.PokemonCapturedEvent(
                    moltres.getPokemon(), second, new com.cobblemon.mod.common.entity.pokeball.EmptyPokeBallEntity(f.level));
            com.cobblemon.mod.common.api.events.CobblemonEvents.POKEMON_CAPTURED.emit(capture);
            require(ledger.get(altar.getUUID()).state() == EncounterStore.State.CAPTURED
                    && ledger.get(altar.getUUID()).resolvedBy().equals(second.getUUID()), "Capture event lost actual captor");
            com.cobblemon.mod.common.api.events.CobblemonEvents.POKEMON_CAPTURED.emit(capture);
            moltres.getPokemon().setCurrentHealth(0);
            require(ledger.get(altar.getUUID()).state() == EncounterStore.State.CAPTURED, "Duplicate/late events rewrote capture");
            moltres.discard();
            otherPokemon.discard();
            // The next attempt intentionally reaches disk I/O. Expire the new
            // per-player cooldown in this fixture before simulating write failure.
            ledger.advanceOnline(first.getUUID(), ledger.remainingMillis(altar.getUUID(), first.getUUID()));
            var ledgerFile = f.level.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                    .resolve("aventura/encounters-v1.json");
            var backup = ledgerFile.resolveSibling("write-failure-" + UUID.randomUUID() + ".json");
            java.nio.file.Files.move(ledgerFile, backup);
            try {
                java.nio.file.Files.createDirectory(ledgerFile);
                java.nio.file.Files.writeString(ledgerFile.resolve("prevent-replacement"), "write-failure fixture");
                f.click(altar, first, InteractionHand.MAIN_HAND);
                require(f.score(first, "av.result") == -7 && first.getMainHandItem().getCount() == 1,
                        "Failed ledger write consumed the relic or reported success");
                require(f.pokemon(altarPos).isEmpty(), "Failed ledger write left an unregistered Pokemon");
            } finally {
                java.nio.file.Files.deleteIfExists(ledgerFile.resolve("prevent-replacement"));
                java.nio.file.Files.deleteIfExists(ledgerFile);
                java.nio.file.Files.move(backup, ledgerFile);
            }
            f.click(altar, first, InteractionHand.MAIN_HAND);
            require(f.pokemon(altarPos).size() == 1 && first.getMainHandItem().isEmpty(),
                    "Recovered storage could not complete a new ritual");
            var recovered = f.pokemon(altarPos).getFirst();
            com.cobblemon.mod.common.Cobblemon.INSTANCE.getStorage().getParty(first).add(recovered.getPokemon());
            require(first.getUUID().equals(recovered.getPokemon().getOwnerUUID()), "Test recovery target has no real owner");
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents.ENTITY_LOAD.invoker().onLoad(recovered, f.level);
            require(ledger.get(altar.getUUID()).state() == EncounterStore.State.CAPTURED
                    && first.getUUID().equals(ledger.get(altar.getUUID()).resolvedBy()), "Entity-load reconciliation lost captured ownership");
            f.command(first, altarPos, "function aventura:admin/disable_pilot_extension");
            System.out.println("[Aventura GameTest] altar integration, persistent active guard, capture/faint listeners, duplicate events, failed-write rollback, retry and entity-load reconciliation passed");
        } catch (Throwable failure) { context.fail(failure.toString()); return; }
        context.succeed();
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 200)
    public void iceCaveActualTemplateSpawnsAboveItsIntactPad(GameTestHelper context) {
        try (Fixture f = new Fixture(context)) {
            BlockPos origin = new BlockPos(18000, 80, 18000);
            var template = f.level.getServer().getStructureTemplateManager()
                    .get(Identifier.parse("aventura:ice_cave")).orElseThrow();
            var size = template.getSize();
            for (int x = origin.getX() >> 4; x <= (origin.getX() + size.getX()) >> 4; x++)
                for (int z = origin.getZ() >> 4; z <= (origin.getZ() + size.getZ()) >> 4; z++) f.level.getChunk(x, z);
            require(template.placeInWorld(f.level, origin, origin, new StructurePlaceSettings(),
                    f.level.getRandom(), 2), "Actual Ice Cave template could not be placed");
            var bounds = new AABB(origin).expandTowards(size.getX(), size.getY(), size.getZ());
            var root = f.level.getEntitiesOfClass(Interaction.class, bounds,
                    e -> e.entityTags().contains("aventura.articuno")).getFirst();
            var player = f.player("icepad");
            player.setPos(root.position().add(0, 0, -3));
            f.sites.add(root.position());
            BlockPos altar = root.blockPosition();
            require(f.level.getBlockState(altar.below()).is(Blocks.CRYING_OBSIDIAN), "Imported altar floor missing");
            require(f.level.getBlockState(altar.offset(-2, 0, -2)).is(Blocks.SEA_LANTERN), "Imported altar lantern missing");
            root.entityTags().add("aventura.test_ice_original");
            f.command(player, root.position(), "scoreboard players set @e[tag=aventura.test_ice_original,limit=1] av.puzzle 4");
            BlockPos obstacle = altar.above(3);
            f.level.setBlock(obstacle, Blocks.STONE.defaultBlockState(), 3);
            f.click(root, player, InteractionHand.MAIN_HAND);
            require(f.pokemon(root.position()).isEmpty(), "Real obstacle above the Ice Cave altar was ignored");
            f.level.setBlock(obstacle, Blocks.AIR.defaultBlockState(), 3);
            f.click(root, player, InteractionHand.MAIN_HAND);
            var birds = f.pokemon(root.position()).stream()
                    .filter(p -> p.getPokemon().getSpecies().getName().equals("Articuno")).toList();
            require(birds.size() == 1, "Intact Ice Cave altar rejected Articuno: " + f.messages);
            require(Math.abs(birds.getFirst().getY() - (root.getY() + 2)) < 0.01,
                    "Articuno did not spawn in the cleared column above the raised pad");
            require(f.level.getBlockState(altar.below()).is(Blocks.CRYING_OBSIDIAN)
                    && f.level.getBlockState(altar.offset(-2, 0, -2)).is(Blocks.SEA_LANTERN),
                    "Invoking Articuno damaged the template's floor or lanterns");
            f.level.getEntitiesOfClass(Interaction.class, bounds).forEach(Interaction::discard);
            System.out.println("[Aventura GameTest] actual Ice Cave template preserves pad/lanterns, rejects real obstacle and spawns Articuno");
        } catch (Throwable failure) { context.fail(failure.toString()); return; }
        context.succeed();
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 400)
    public void mesaPeakActualTemplateRestoresAutomaticSummitEncounter(GameTestHelper context) {
        try (Fixture f = new Fixture(context)) {
            var template = f.level.getServer().getStructureTemplateManager()
                    .get(Identifier.parse("aventura:mesa_peak")).orElseThrow();
            for (Rotation rotation : Rotation.values()) {
                BlockPos origin = new BlockPos(20000 + rotation.ordinal() * 256, 80, 20000);
                for (int x = (origin.getX()-128)>>4; x <= (origin.getX()+128)>>4; x++)
                    for (int z = (origin.getZ()-128)>>4; z <= (origin.getZ()+128)>>4; z++) f.level.getChunk(x,z);
                require(template.placeInWorld(f.level, origin, origin, new StructurePlaceSettings().setRotation(rotation),
                        f.level.getRandom(), 2), "Actual Mesa Peak template could not be placed");
                var bounds = new AABB(origin).inflate(130);
                var root = f.level.getEntitiesOfClass(Interaction.class, bounds,
                        e -> e.entityTags().contains("aventura.moltres")).getFirst();
                var player = f.player("mesaauto");
                Vec3 summit = root.position();
                UUID uuid = root.getUUID();
                require(f.level.getBlockState(root.blockPosition().below()).is(Blocks.TERRACOTTA), "New summit must not have a click pedestal");
                BlockPos delta = new BlockPos(1,0,0).rotate(rotation);
                Vec3 spawn = summit.add(delta.getX(),0,delta.getZ());
                f.sites.add(spawn);
                // Model a saved r3 anchor. Migration must keep the same ledger identity.
                root.entityTags().remove("aventura.moltres.surface_v1");
                root.entityTags().remove("aventura.bird.natural_v1");
                root.setPos(summit.add(0,-65,0));
                root.entityTags().add("aventura.test_mesa_original");
                player.setPos(summit.add(0,-30,0));
                f.command(player,summit,"scoreboard players set @e[tag=aventura.test_mesa_original,limit=1] av.puzzle 4");
                f.command(player,summit,"function aventura:tick");
                require(root.getUUID().equals(uuid) && root.position().distanceTo(summit)<0.01
                        && f.score(root,"av.puzzle")==4 && f.pokemonNear(spawn,3).isEmpty(), "Migration lost progress or spawned from underground");
                require(f.level.getBlockState(root.blockPosition().below()).is(Blocks.TERRACOTTA), "Legacy pedestal not restored to summit material");
                f.click(root,player,InteractionHand.MAIN_HAND);
                require(f.pokemonNear(spawn,3).isEmpty(), "Click bypassed the original summit proximity");
                BlockPos approach = new BlockPos(2,0,-2).rotate(rotation);
                player.setPos(summit.add(approach.getX(),0,approach.getZ()));
                f.command(player,summit,"scoreboard players set @e[tag=aventura.test_mesa_original,limit=1] av.puzzle 3");
                f.command(player,summit,"scoreboard players set @e[tag=aventura.test_mesa_original,limit=1] av.auto 0");
                f.command(player,summit,"function aventura:tick");
                require(f.pokemonNear(spawn,3).isEmpty(), "Incomplete offerings started Moltres");
                f.command(player,summit,"scoreboard players set @e[tag=aventura.test_mesa_original,limit=1] av.puzzle 4");
                BlockPos obstacle = BlockPos.containing(spawn);
                f.level.setBlock(obstacle,Blocks.STONE.defaultBlockState(),3);
                f.command(player,summit,"function aventura:tick");
                require(f.pokemonNear(spawn,3).isEmpty(), "Automatic Moltres ignored an obstruction");
                f.level.setBlock(obstacle,Blocks.AIR.defaultBlockState(),3);
                f.command(player,summit,"scoreboard players set @e[tag=aventura.test_mesa_original,limit=1] av.auto 0");
                f.command(player,summit,"function aventura:tick");
                var birds=f.pokemonNear(spawn,3);
                require(birds.size()==1 && birds.getFirst().getPokemon().getSpecies().getName().equals("Moltres")
                        && birds.getFirst().position().distanceTo(spawn)<0.01, "Automatic summit spawn failed: "+rotation+" "+f.messages);
                require(f.level.noCollision(birds.getFirst(),birds.getFirst().getBoundingBox()), "Moltres intersects the original ornaments");
                for(int t=0;t<45;t++) f.command(player,summit,"function aventura:tick");
                require(f.pokemonNear(spawn,3).size()==1,"Standing at the summit duplicated Moltres");
                var store=AventuraMod.storeFor(f.level.getServer());
                require(store.resolve(birds.getFirst().getPokemon().getUuid(),EncounterStore.State.DEFEATED,null),"Could not resolve Moltres");
                birds.getFirst().discard();
                f.command(player,summit,"scoreboard players set @e[tag=aventura.test_mesa_original,limit=1] av.busy 0");
                f.command(player,summit,"scoreboard players set @e[tag=aventura.test_mesa_original,limit=1] av.auto 0");
                f.command(player,summit,"function aventura:tick");
                require(f.pokemonNear(spawn,3).isEmpty(),"Automatic trigger bypassed the online cooldown");
                f.level.getEntitiesOfClass(Interaction.class,bounds).forEach(Interaction::discard);
            }
            System.out.println("[Aventura GameTest] Moltres four rotations: original summit height, safe footprint, automatic proximity, migration, offerings, obstruction, deduplication and cooldown passed");
        } catch(Throwable failure){context.fail(failure.toString());return;}
        context.succeed();
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 400)
    public void rocketLegacyPedestalsMigrateWithoutTouchingChangedFloors(GameTestHelper context) {
        try (Fixture f = new Fixture(context)) {
            Vec3 site = context.absoluteVec(new Vec3(15.5, 6, 15.5));
            f.clearSite(site);
            var player = f.player("hq-migration");
            for (int i=0; i<3; i++) {
                Vec3 p=site.add(i*4,0,0);
                f.command(player,p,"summon minecraft:interaction ~ ~ ~ {Tags:[\"aventura.altar\",\"aventura.guardian\",\"aventura.guardian.blastoise\"],width:1.5f,height:1.3f,response:1b}");
                var root=f.onlyAltar(p);
                var base=BlockPos.containing(p);
                f.level.setBlock(base.above(),i==2 ? Blocks.STONE.defaultBlockState() :
                        net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:red_terracotta")).defaultBlockState(),3);
                if (i==0) f.level.setBlock(base.below(),Blocks.CRYING_OBSIDIAN.defaultBlockState(),3);
                f.command(player,p,"execute as @e[type=minecraft:interaction,tag=aventura.guardian,sort=nearest,limit=1] at @s run function aventura:guardian/migrate_floor");
                require(f.level.getBlockState(base.above()).is(i==2 ? Blocks.STONE : Blocks.CRYING_OBSIDIAN),
                        "HQ migration changed the wrong floor or failed to expose its pedestal");
                require(root.getBoundingBox().maxY > base.getY()+2,"HQ marker remains below the floor");
                require(root.entityTags().contains("aventura.guardian.floor_v2"),"HQ migration was not marked complete");
                root.discard();
            }
            context.succeed();
        } catch(Throwable failure) { context.fail(failure.toString()); }
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 400)
    public void rocketActualTemplatePreservesSpawnFloorsAndAquaticGuardian(GameTestHelper context) {
        try (Fixture f = new Fixture(context)) {
            BlockPos origin = new BlockPos(30000, 80, 30000);
            var template = f.level.getServer().getStructureTemplateManager()
                    .get(Identifier.parse("aventura:team_rocket_hq")).orElseThrow();
            var size = template.getSize();
            for (int x = origin.getX() >> 4; x <= (origin.getX() + size.getX()) >> 4; x++)
                for (int z = origin.getZ() >> 4; z <= (origin.getZ() + size.getZ()) >> 4; z++) f.level.getChunk(x, z);
            require(template.placeInWorld(f.level, origin, origin, new StructurePlaceSettings(), f.level.getRandom(), 2),
                    "Actual HQ template could not be placed");
            var bounds = new AABB(origin).expandTowards(size.getX(), size.getY(), size.getZ());
            var player = f.player("hq-real");
            for (String species : List.of("blastoise", "charizard", "venusaur", "mewtwo")) {
                String tag = species.equals("mewtwo") ? "aventura.mewtwo" : "aventura.guardian." + species;
                var root = f.level.getEntitiesOfClass(Interaction.class, bounds,
                        e -> e.entityTags().contains(tag)).getFirst();
                int height = species.equals("mewtwo") ? 0 : 2;
                Vec3 spawn = root.position().add(0, height, 0);
                BlockPos floor = BlockPos.containing(spawn).below();
                var floorBefore = f.level.getBlockState(floor);
                require(!floorBefore.isAir(), "HQ regression fixture has no spawn floor: " + species);
                if (!species.equals("mewtwo")) {
                    require(floorBefore.is(Blocks.CRYING_OBSIDIAN), "Guardian altar is not visible at floor level: " + species);
                    require(root.getBoundingBox().maxY > floor.getY()+1, "Guardian interaction does not reach above the floor: " + species);
                }
                if (species.equals("blastoise")) require(f.level.getBlockState(BlockPos.containing(spawn)).is(Blocks.WATER),
                        "Blastoise fixture lost its native pool");
                player.setPos(root.position());
                f.sites.add(spawn);
                f.click(root, player, InteractionHand.MAIN_HAND);
                var targets = f.pokemonNear(spawn, 2).stream()
                        .filter(p -> p.getPokemon().getSpecies().getName().equalsIgnoreCase(species)).toList();
                require(targets.size() == 1 && Math.abs(targets.getFirst().getY() - spawn.y) < 0.01,
                        "Intact HQ refused " + species + ": " + f.messages);
                require(f.level.getBlockState(floor).equals(floorBefore), "HQ ritual changed its spawn floor: " + species);
                require(AventuraMod.storeFor(f.level.getServer()).resolve(targets.getFirst().getPokemon().getUuid(),
                        EncounterStore.State.DEFEATED, null), "Could not resolve native HQ encounter " + species);
                targets.getFirst().discard();
            }
            f.level.getEntitiesOfClass(Interaction.class, bounds).forEach(Interaction::discard);
            System.out.println("[Aventura GameTest] actual HQ template: aquatic Blastoise, Charizard, Venusaur and gated Mewtwo spawn above intact floors");
        } catch (Throwable failure) { context.fail(failure.toString()); return; }
        context.succeed();
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 400)
    public void powerPlantActualPiecesRestoreAutomaticRoofEncounter(GameTestHelper context) {
        try (Fixture f = new Fixture(context)) {
            var manager = f.level.getServer().getStructureTemplateManager();
            var upper = manager.get(Identifier.parse("aventura:power_plant_upper")).orElseThrow();
            var lower = manager.get(Identifier.parse("aventura:power_plant_lower")).orElseThrow();
            for (Rotation rotation : Rotation.values()) {
                BlockPos origin = new BlockPos(26000 + rotation.ordinal() * 256, 80, 26000);
                for (int x = (origin.getX() - 64) >> 4; x <= (origin.getX() + 64) >> 4; x++)
                    for (int z = (origin.getZ() - 64) >> 4; z <= (origin.getZ() + 64) >> 4; z++) f.level.getChunk(x, z);
                var settings = new StructurePlaceSettings().setRotation(rotation);
                require(lower.placeInWorld(f.level, origin, origin, settings, f.level.getRandom(), 2)
                                && upper.placeInWorld(f.level, origin.above(6), origin.above(6), settings, f.level.getRandom(), 2),
                        "Power Plant pieces did not place: " + rotation);
                var bounds = new AABB(origin).inflate(65);
                var roots = f.level.getEntitiesOfClass(Interaction.class, bounds,
                        e -> e.entityTags().contains("aventura.zapdos"));
                require(roots.size() == 1, "Power Plant must have one main altar, got " + roots.size());
                var root = roots.getFirst();
                var player = f.player("zapdos");
                Vec3 target = root.position();
                UUID uuid = root.getUUID();
                require(root.getY() == origin.getY() + 7
                                && f.level.getBlockState(root.blockPosition().below()).is(Blocks.SMOOTH_STONE)
                                && f.level.getBlockState(root.blockPosition()).isAir()
                                && f.level.getBlockState(root.blockPosition().above()).isAir(),
                        "Natural Zapdos anchor changed its floor: " + rotation);
                BlockPos slab = root.blockPosition().above(10);
                require(f.level.getBlockState(slab).is(Blocks.ANDESITE_SLAB), "Upper floor fixture changed");
                root.entityTags().remove("aventura.zapdos.access_v1");
                root.entityTags().remove("aventura.bird.natural_v1");
                root.setPos(target.add(0, -2, 0));
                root.entityTags().add("aventura.test_zapdos_original");
                player.setPos(target.add(0, 0, 3));
                f.command(player, target, "scoreboard players set @e[tag=aventura.test_zapdos_original,limit=1] av.puzzle 4");
                f.command(player, target, "function aventura:tick");
                require(root.getUUID().equals(uuid) && root.position().distanceTo(target) < 0.01
                                && f.score(root, "av.puzzle") == 4,
                        "Zapdos migration lost identity, access or completed offerings");
                f.command(player, target, "function aventura:tick");
                require(root.position().distanceTo(target) < 0.01, "Zapdos migrated twice");
                Vec3 spawn = target.add(0, 11, 0);
                require(f.pokemonNear(spawn,3).isEmpty(), "Entrance player triggered the roof encounter");
                BlockPos approach = new BlockPos(0,11,18).rotate(rotation);
                player.setPos(target.add(approach.getX(),approach.getY(),approach.getZ()));
                f.sites.add(spawn);
                BlockPos obstacle = BlockPos.containing(spawn);
                require(f.level.getBlockState(obstacle).isAir(), "Zapdos natural spawn is not empty");
                f.level.setBlock(obstacle, Blocks.STONE.defaultBlockState(), 3);
                f.command(player,target,"scoreboard players set @e[tag=aventura.test_zapdos_original,limit=1] av.auto 0");
                f.command(player,target,"function aventura:tick");
                require(f.pokemonNear(spawn, 3).isEmpty(), "Zapdos ignored a real obstruction at its feet");
                f.level.setBlock(obstacle, Blocks.AIR.defaultBlockState(), 3);
                f.command(player,target,"scoreboard players set @e[tag=aventura.test_zapdos_original,limit=1] av.auto 0");
                f.command(player,target,"function aventura:tick");
                var birds = f.pokemonNear(spawn, 3);
                require(birds.size() == 1 && birds.getFirst().getPokemon().getSpecies().getName().equals("Zapdos")
                                && Math.abs(birds.getFirst().getY() - spawn.y) < 0.01,
                        "Assembled Power Plant did not summon Zapdos: " + rotation + " " + f.messages);
                require(f.level.noCollision(birds.getFirst(),birds.getFirst().getBoundingBox()), "Zapdos intersects the original roof");
                for(int t=0;t<45;t++) f.command(player,target,"function aventura:tick");
                require(f.pokemonNear(spawn,3).size()==1,"Roof proximity duplicated Zapdos");
                require(f.level.getBlockState(slab).is(Blocks.ANDESITE_SLAB), "Ritual destroyed the upper floor");
                birds.forEach(PokemonEntity::discard);
                f.level.getEntitiesOfClass(Interaction.class, bounds).forEach(Interaction::discard);
            }
            System.out.println("[Aventura GameTest] Power Plant four rotations: source roof height and rotated approach box, no entrance spawn, migration, obstruction, deduplication and automatic Zapdos passed");
        } catch (Throwable failure) { context.fail(failure.toString()); return; }
        context.succeed();
    }

    @GameTest(structure = "aventura_test:arena", maxTicks = 200)
    public void offeringVasesResistPlayersPistonsExplosionsAndWater(GameTestHelper context) {
        try (Fixture f = new Fixture(context)) {
            Vec3 site = context.absoluteVec(new Vec3(8.5, 6, 8.5));
            f.clearSite(site);
            var player = f.player("vase");
            player.setPos(site.add(0, 3, 3));
            f.command(player, site, "summon minecraft:interaction ~ ~ ~ {Tags:[\"aventura.altar\",\"aventura.puzzle\",\"aventura.puzzle.fire_stone\",\"aventura.puzzle.fire_stone.1\"],Invulnerable:1b,width:1.5f,height:1.3f,response:1b}");
            BlockPos base = BlockPos.containing(site), pot = base.above(3), ordinary = pot.east(2);
            f.level.setBlock(base.above(), Blocks.TERRACOTTA.defaultBlockState(), 3);
            f.level.setBlock(base.above(2), Blocks.TERRACOTTA.defaultBlockState(), 3);
            f.level.setBlock(pot, Blocks.FLOWER_POT.defaultBlockState(), 3);
            f.level.setBlock(ordinary.below(), Blocks.BEDROCK.defaultBlockState(), 3);
            f.level.setBlock(ordinary, Blocks.FLOWER_POT.defaultBlockState(), 3);
            require(OfferingProtection.isProtected(f.level, pot), "Ritual vase not protected; loaded markers: "
                    + f.altars(site).stream().map(e -> e.position() + " " + e.entityTags()).toList());
            require(OfferingProtection.isProtected(f.level, base.above(2)), "Vase support not protected");
            require(!OfferingProtection.isProtected(f.level, ordinary), "Ordinary vase was protected outside the ritual column");
            var socket = f.altars(site).getFirst();
            f.level.setBlock(pot, Blocks.AIR.defaultBlockState(), 3);
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents.ENTITY_LOAD.invoker().onLoad(socket, f.level);
            require(f.level.getBlockState(pot).is(Blocks.FLOWER_POT), "Previously broken vase was not restored on marker load");
            f.level.setBlock(pot, Blocks.DIAMOND_BLOCK.defaultBlockState(), 3);
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents.ENTITY_LOAD.invoker().onLoad(socket, f.level);
            require(f.level.getBlockState(pot).is(Blocks.DIAMOND_BLOCK), "Vase restoration overwrote a player's replacement block");
            f.level.setBlock(pot, Blocks.FLOWER_POT.defaultBlockState(), 3);
            for (var mode : List.of(net.minecraft.world.level.GameType.CREATIVE, net.minecraft.world.level.GameType.SURVIVAL)) {
                player.gameMode.changeGameModeForPlayer(mode);
                require(!player.gameMode.destroyBlock(pot) && !player.gameMode.destroyBlock(base.above(2)),
                        "Player could break ritual vase/support in " + mode);
            }
            player.gameMode.changeGameModeForPlayer(net.minecraft.world.level.GameType.CREATIVE);
            require(player.gameMode.destroyBlock(ordinary), "Ordinary flower pot was accidentally protected");
            f.level.setBlock(ordinary, Blocks.FLOWER_POT.defaultBlockState(), 3);
            var pistonPos = pot.west(2);
            f.level.setBlock(pistonPos, Blocks.PISTON.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING, net.minecraft.core.Direction.EAST), 3);
            f.level.setBlock(pot.west(), Blocks.STONE.defaultBlockState(), 3);
            require(!new net.minecraft.world.level.block.piston.PistonStructureResolver(f.level,
                    pistonPos, net.minecraft.core.Direction.EAST, true).resolve(), "Piston could push into protected vase");
            f.level.setBlock(pot.east(4), Blocks.PISTON.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING, net.minecraft.core.Direction.WEST), 3);
            f.level.setBlock(pot.east(3), Blocks.STONE.defaultBlockState(), 3);
            require(new net.minecraft.world.level.block.piston.PistonStructureResolver(f.level,
                    pot.east(4), net.minecraft.core.Direction.WEST, true).resolve(), "Ordinary piston movement was blocked");
            new net.minecraft.world.level.ServerExplosion(f.level, null, null, null, Vec3.atCenterOf(pot), 4,
                    false, net.minecraft.world.level.Explosion.BlockInteraction.DESTROY).explode();
            require(f.level.getBlockState(pot).is(Blocks.FLOWER_POT)
                    && f.level.getBlockState(base.above(2)).is(Blocks.TERRACOTTA), "Explosion destroyed ritual vase/support");
            require(f.level.getBlockState(ordinary).isAir(), "Explosion no longer affects ordinary nearby blocks");
            f.level.setBlock(ordinary, Blocks.FLOWER_POT.defaultBlockState(), 3);
            var spread = net.minecraft.world.level.material.FlowingFluid.class.getDeclaredMethod("spreadTo",
                    net.minecraft.world.level.LevelAccessor.class, BlockPos.class,
                    net.minecraft.world.level.block.state.BlockState.class, net.minecraft.core.Direction.class,
                    net.minecraft.world.level.material.FluidState.class);
            spread.setAccessible(true);
            for (var target : List.of(pot, ordinary)) spread.invoke(net.minecraft.world.level.material.Fluids.WATER,
                    f.level, target, f.level.getBlockState(target), net.minecraft.core.Direction.DOWN,
                    net.minecraft.world.level.material.Fluids.WATER.defaultFluidState());
            require(f.level.getBlockState(pot).is(Blocks.FLOWER_POT) && f.level.getBlockState(ordinary).is(Blocks.WATER),
                    "Water protection failed or escaped the ritual vase");
            Vec3 rootPos = site.add(6, 0, 0);
            f.clearSite(rootPos);
            f.command(player, rootPos, "summon minecraft:interaction ~ ~ ~ {Tags:[\"aventura.altar\",\"aventura.moltres\",\"aventura.moltres.surface_v1\"],Invulnerable:1b,width:1.5f,height:1.3f,response:1b}");
            var stone = f.level.registryAccess().lookupOrThrow(Registries.ITEM).getValue(Identifier.parse("cobblemon:fire_stone"));
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(stone));
            var click = net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.invoker().interact(player,
                    f.level, InteractionHand.MAIN_HAND, new net.minecraft.world.phys.BlockHitResult(
                            Vec3.atCenterOf(pot), net.minecraft.core.Direction.UP, pot, false));
            require(click == net.minecraft.world.InteractionResult.SUCCESS, "Protected vase rejected its valid offering");
            f.command(player, site, "function aventura:tick");
            require(player.getMainHandItem().isEmpty(), "Vase click did not dispatch the native offering");
            System.out.println("[Aventura GameTest] scoped vase/support protection: creative/survival, piston, blast, water; ordinary blocks unaffected and offering click accepted");
        } catch (Throwable failure) { context.fail(failure.toString()); return; }
        context.succeed();
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void requireImportedPuzzleSockets(Fixture fixture, String templateId, String stoneTag) {
        var template = fixture.level.getServer().getStructureTemplateManager()
                .get(Identifier.parse("aventura:" + templateId));
        require(template.isPresent(), "Puzzle structure template is missing: " + templateId);
        try {
            var field = template.orElseThrow().getClass().getDeclaredField("entityInfoList");
            field.setAccessible(true);
            List<?> entityInfos = (List<?>) field.get(template.orElseThrow());
            List<String> puzzleEntities = new ArrayList<>();
            for (Object entityInfo : entityInfos) {
                var rawEntity = (net.minecraft.nbt.CompoundTag) entityInfo.getClass().getField("nbt").get(entityInfo);
                String encoded = rawEntity.toString();
                if (encoded.contains("aventura.puzzle." + stoneTag + ".")) puzzleEntities.add(encoded);
            }
            require(puzzleEntities.size() == 4,
                    "Expected four imported " + stoneTag + " sockets in " + templateId + ", found " + puzzleEntities.size());
            for (int point = 1; point <= 4; point++) {
                String expectedTag = "aventura.puzzle." + stoneTag + "." + point;
                require(puzzleEntities.stream().anyMatch(entity -> entity.contains(expectedTag)),
                        "Imported structure " + templateId + " is missing source offering socket " + expectedTag);
            }
            String sourceMarkerTag = switch (stoneTag) {
                case "ice_stone" -> "ice";
                case "fire_stone" -> "fire";
                case "thunder_stone" -> "power";
                default -> throw new AssertionError("No source marker tag for " + stoneTag);
            };
            requireImportedSourceMarkers(fixture, templateId, sourceMarkerTag, 4);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Could not inspect imported offering sockets in " + templateId, error);
        }
    }

    private static void requireImportedRocketTriggers(Fixture fixture, String templateId) {
        var template = fixture.level.getServer().getStructureTemplateManager()
                .get(Identifier.parse("aventura:" + templateId));
        require(template.isPresent(), "Team Rocket HQ template is missing");
        try {
            var field = template.orElseThrow().getClass().getDeclaredField("entityInfoList");
            field.setAccessible(true);
            List<?> entityInfos = (List<?>) field.get(template.orElseThrow());
            List<String> entities = new ArrayList<>();
            for (Object entityInfo : entityInfos) {
                var rawEntity = (net.minecraft.nbt.CompoundTag) entityInfo.getClass().getField("nbt").get(entityInfo);
                entities.add(rawEntity.toString());
            }
            for (String guardian : List.of("blastoise", "charizard", "venusaur"))
                require(entities.stream().anyMatch(entity -> entity.contains("aventura.guardian." + guardian)),
                        "Team Rocket HQ is missing its source proximity trigger for " + guardian);
            for (String direction : List.of("up", "down"))
                require(entities.stream().anyMatch(entity -> entity.contains("aventura.teleport." + direction)),
                        "Team Rocket HQ is missing the source " + direction + " teleport button");
            requireImportedSourceMarkers(fixture, templateId, "hq", 1);
            requireImportedSourceMarkers(fixture, templateId, "netherite", 2);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Could not inspect Team Rocket HQ imported triggers", error);
        }
    }

    private static void requireImportedSourceMarkers(Fixture fixture, String templateId,
                                                     String markerTag, int expected) {
        var template = fixture.level.getServer().getStructureTemplateManager()
                .get(Identifier.parse("aventura:" + templateId));
        require(template.isPresent(), "Source marker template is missing: " + templateId);
        try {
            var field = template.orElseThrow().getClass().getDeclaredField("entityInfoList");
            field.setAccessible(true);
            List<?> entityInfos = (List<?>) field.get(template.orElseThrow());
            int found = 0;
            List<String> available = new ArrayList<>();
            for (Object entityInfo : entityInfos) {
                var rawEntity = (net.minecraft.nbt.CompoundTag) entityInfo.getClass().getField("nbt").get(entityInfo);
                if (available.size() < 8) available.add(rawEntity.toString());
                String encoded = rawEntity.toString();
                if (encoded.contains("id:\"minecraft:interaction\"")
                        && encoded.contains("aventura.source_marker." + markerTag)) found++;
            }
            require(found == expected,
                    "Expected " + expected + " loaded source " + markerTag + " marker interactions in "
                            + templateId + ", found " + found + " among " + entityInfos.size()
                            + " loaded entities; sample=" + available);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Could not inspect source markers in " + templateId, error);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ServerLevel level;
        final List<ServerPlayer> players = new ArrayList<>();
        final List<EmbeddedChannel> channels = new ArrayList<>();
        final List<Vec3> sites = new ArrayList<>();
        final List<String> messages = new ArrayList<>();
        Fixture(GameTestHelper context) { level = context.getLevel(); }

        ServerPlayer player(String name) {
            // Scoreboards key players by name; isolate repeated runs in the same test world.
            String uniqueName = name.substring(0, Math.min(6, name.length())) + UUID.randomUUID().toString().substring(0, 8);
            var profile = new GameProfile(UUID.randomUUID(), uniqueName);
            var cookie = CommonListenerCookie.createInitial(profile, false);
            var player = new ServerPlayer(level.getServer(), level, profile, cookie.clientInformation()) {
                @Override public void sendSystemMessage(net.minecraft.network.chat.Component message, boolean overlay) {
                    messages.add(message.getString());
                    System.out.println("[Aventura message] " + message.getString());
                    super.sendSystemMessage(message, overlay);
                }
            };
            var connection = new Connection(PacketFlow.SERVERBOUND);
            channels.add(new EmbeddedChannel(connection));
            level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
            players.add(player);
            return player;
        }

        void clearSite(Vec3 pos) {
            sites.add(pos);
            BlockPos center = BlockPos.containing(pos);
            for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) for (int y = -1; y <= 9; y++)
                level.setBlock(center.offset(x, y, z), Blocks.AIR.defaultBlockState(), 3);
        }

        void command(ServerPlayer player, Vec3 pos, String command) {
            CommandSourceStack source = player.createCommandSourceStack().withPosition(pos)
                    .withPermission(PermissionSet.ALL_PERMISSIONS);
            level.getServer().getCommands().performPrefixedCommand(source, command);
        }

        int loot(ServerPlayer player, Vec3 pos, String table) {
            int before = 0;
            for (int i = 0; i < player.getInventory().getContainerSize(); i++)
                before += player.getInventory().getItem(i).getCount();
            command(player, pos, "loot give @s loot " + table);
            int after = 0;
            for (int i = 0; i < player.getInventory().getContainerSize(); i++)
                after += player.getInventory().getItem(i).getCount();
            return after - before;
        }

        void giveRelic(ServerPlayer player) {
            player.getInventory().clearContent();
            command(player, player.position(), "function aventura:admin/relic");
            require(player.getMainHandItem().is(Items.BLAZE_POWDER), "Relic function did not provide a held item");
        }

        void click(Interaction altar, ServerPlayer player, InteractionHand hand) {
            altar.interact(player, hand, Vec3.ZERO);
            require(altar.getTarget() == player, "Click target is not registered in the level");
            var source = level.getServer().createCommandSourceStack()
                    .withPermission(net.minecraft.server.permissions.LevelBasedPermissionSet.GAMEMASTER);
            level.getServer().getCommands().performPrefixedCommand(source, "function aventura:tick");
            require(altar.getTarget() == null, "Tick did not consume the registered interaction");
        }

        int score(net.minecraft.world.scores.ScoreHolder holder, String objectiveName) {
            var board = level.getServer().getScoreboard();
            var objective = board.getObjective(objectiveName);
            require(objective != null, "Missing scoreboard objective " + objectiveName);
            var score = board.getPlayerScoreInfo(holder, objective);
            return score == null ? 0 : score.value();
        }

        List<Interaction> altars(Vec3 pos) {
            return level.getEntitiesOfClass(Interaction.class, new AABB(BlockPos.containing(pos)).inflate(4),
                    e -> e.entityTags().contains("aventura.altar"));
        }

        Interaction onlyAltar(Vec3 pos) {
            var list = altars(pos);
            require(list.size() == 1, "Expected exactly one clickable altar, got " + list.size());
            return list.getFirst();
        }

        List<PokemonEntity> pokemon(Vec3 pos) {
            return level.getEntitiesOfClass(PokemonEntity.class, new AABB(BlockPos.containing(pos)).inflate(12));
        }

        List<PokemonEntity> pokemonNear(Vec3 pos, double radius) {
            return level.getEntitiesOfClass(PokemonEntity.class,
                    new AABB(pos.x - radius, pos.y - radius, pos.z - radius,
                            pos.x + radius, pos.y + radius, pos.z + radius));
        }

        @Override public void close() {
            for (Vec3 pos : sites) {
                pokemon(pos).forEach(PokemonEntity::discard);
                altars(pos).forEach(Interaction::discard);

            }
            for (ServerPlayer player : players) {
                level.getServer().getPlayerList().remove(player);
                player.discard();
            }
            channels.forEach(EmbeddedChannel::close);
        }
    }
}
