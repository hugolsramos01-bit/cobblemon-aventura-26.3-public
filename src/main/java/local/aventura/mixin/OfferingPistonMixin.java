package local.aventura.mixin;

import local.aventura.OfferingProtection;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PistonStructureResolver.class)
abstract class OfferingPistonMixin {
    @Shadow @Final private Level level;
    @Inject(method = "resolve", at = @At("RETURN"), cancellable = true)
    private void aventura$keepVases(CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue()) return;
        var resolver = (PistonStructureResolver)(Object)this;
        if (resolver.getToPush().stream().anyMatch(pos -> OfferingProtection.isProtected(level, pos))
                || resolver.getToDestroy().stream().anyMatch(pos -> OfferingProtection.isProtected(level, pos)))
            cir.setReturnValue(false);
    }
}
