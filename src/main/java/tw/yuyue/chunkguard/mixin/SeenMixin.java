package tw.yuyue.chunkguard.mixin;

import net.minecraft.entity.Entity;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.chunkguard.Parking;

/**
 * The spot other clients are told for a parked player and their riders: where the player's client is, in the movement
 * packets (getSyncedPos, which only those read) and in the packet that makes them appear. The body itself, and so
 * everything the server does with it, stays where it waits.
 * Runs for every entity, so Parking.seenAt answers from an empty-map check first.
 * Depends on: Parking.
 */
@Mixin(Entity.class)
abstract class SeenMixin {
    @Inject(method = "getSyncedPos", at = @At("HEAD"), cancellable = true)
    private void chunkguard$synced(CallbackInfoReturnable<Vec3d> cir) {
        Vec3d seen = Parking.seenAt((Entity) (Object) this);
        if (seen != null) cir.setReturnValue(seen);
    }

    @Inject(method = "createSpawnPacket", at = @At("HEAD"), cancellable = true)
    private void chunkguard$spawn(CallbackInfoReturnable<Packet<ClientPlayPacketListener>> cir) {
        Entity self = (Entity) (Object) this;
        Vec3d seen = Parking.seenAt(self);
        if (seen == null) return;
        cir.setReturnValue(new EntitySpawnS2CPacket(self.getId(), self.getUuid(), seen.x, seen.y, seen.z,
                self.getPitch(), self.getYaw(), self.getType(), 0, self.getVelocity(), self.getHeadYaw()));
    }
}
