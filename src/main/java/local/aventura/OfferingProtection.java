package local.aventura;

import java.util.function.Predicate;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Exact ritual vase columns only. No region claims, chunk forcing or new blocks. */
public final class OfferingProtection {
    private static Predicate<MinecraftServer> enabled = server -> false;

    public static void install(Predicate<MinecraftServer> policy) {
        enabled = policy;
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (!enabled.test(level.getServer()) || !(entity instanceof Interaction marker)
                    || !marker.entityTags().contains("aventura.puzzle.fire_stone")) return;
            var pot = marker.blockPosition().above(3);
            var state = Blocks.FLOWER_POT.defaultBlockState();
            if (level.getBlockState(pot).isAir() && state.canSurvive(level, pot))
                level.setBlock(pot, state, 3);
        });
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> {
            if (!isProtected(world, pos)) return true;
            player.sendOverlayMessage(Component.literal("Um selo antigo protege este lugar."));
            return false;
        });
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (!(world instanceof ServerLevel level)) return InteractionResult.PASS;
            var marker = markerAt(level, hit.getBlockPos());
            if (marker == null || !hit.getBlockPos().equals(marker.blockPosition().above(3))
                    || !(level.getBlockState(hit.getBlockPos()).getBlock() instanceof FlowerPotBlock))
                return InteractionResult.PASS;
            if (BuiltInRegistries.ITEM.getKey(player.getItemInHand(hand).getItem()).toString().equals("cobblemon:fire_stone")) {
                marker.interact(player, hand, Vec3.ZERO);
                return InteractionResult.SUCCESS;
            }
            if (!enabled.test(level.getServer())) return InteractionResult.PASS;
            var objective = level.getServer().getScoreboard().getObjective("av.puzzle");
            var score = objective == null ? null : level.getServer().getScoreboard().getPlayerScoreInfo(marker, objective);
            player.sendOverlayMessage(Component.literal(score != null && score.value() > 0
                    ? "O calor repousa no barro. A oferenda já foi acolhida."
                    : "O barro guarda um calor antigo, à espera de uma oferenda."));
            return InteractionResult.FAIL;
        });
    }

    public static boolean isProtected(LevelAccessor world, BlockPos pos) {
        return world instanceof ServerLevel level && enabled.test(level.getServer()) && markerAt(level, pos) != null;
    }

    private static Interaction markerAt(ServerLevel level, BlockPos pos) {
        for (var marker : level.getEntitiesOfClass(Interaction.class, new AABB(pos).inflate(0.1, 4, 0.1),
                e -> e.entityTags().contains("aventura.puzzle.fire_stone"))) {
            var base = marker.blockPosition();
            int dy = pos.getY() - base.getY();
            if (pos.getX() == base.getX() && pos.getZ() == base.getZ() && dy >= 1 && dy <= 3) return marker;
        }
        return null;
    }
}
