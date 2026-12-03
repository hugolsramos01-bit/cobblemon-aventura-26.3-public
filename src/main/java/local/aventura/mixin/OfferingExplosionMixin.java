package local.aventura.mixin;

import java.util.ArrayList;
import java.util.List;
import local.aventura.OfferingProtection;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerExplosion.class)
abstract class OfferingExplosionMixin {
    @Inject(method = "calculateExplodedPositions", at = @At("RETURN"), cancellable = true)
    private void aventura$keepVases(CallbackInfoReturnable<List<BlockPos>> cir) {
        var explosion = (ServerExplosion)(Object)this;
        var positions = new ArrayList<>(cir.getReturnValue());
        positions.removeIf(pos -> OfferingProtection.isProtected(explosion.level(), pos));
        cir.setReturnValue(positions);
    }
}
