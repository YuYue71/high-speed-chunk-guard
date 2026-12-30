package tw.yuyue.chunkguard.mixin;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.chunkguard.Parking;

/**
 * A parked player's body (Parking.parked) skips the server's own movement step with no speed and no fall distance:
 * the packet handler puts a player back at its last spot every tick anyway, but a speed left to grow would build a
 * fall distance that hurts once the park ends (the same freeze as Origo's cruise). Runs for every living entity, so
 * Parking.parked answers from an empty-map check and a type check first.
 * Depends on: Parking.
 */
@Mixin(LivingEntity.class)
abstract class TravelMixin {
    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void chunkguard$hold(Vec3d input, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!Parking.parked(self)) return;
        self.setVelocity(Vec3d.ZERO);
        self.fallDistance = 0;
        ci.cancel();
    }
}
