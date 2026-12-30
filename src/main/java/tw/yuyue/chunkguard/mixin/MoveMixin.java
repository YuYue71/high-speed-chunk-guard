package tw.yuyue.chunkguard.mixin;

import java.util.Set;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.s2c.play.PositionFlag;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.chunkguard.Parking;

/**
 * The player's packet handler: every move packet goes through Parking.onMove right after forceMainThread, so on the
 * server thread and before vanilla validates or applies it; a parked player's packets stop there. Every server
 * teleport of the player (commands, portals, respawn, Parking's own landing) tells Parking.onTeleport first, and the
 * disconnect tells Parking.onDisconnect on the server thread, before vanilla's cleanUp saves the player.
 * Risk: running before vanilla's validity check, Parking.onMove must itself skip coordinates that are not finite.
 * Depends on: Parking.
 */
@Mixin(ServerPlayNetworkHandler.class)
abstract class MoveMixin {
    @Shadow public ServerPlayerEntity player;
    @Shadow @Nullable private Vec3d requestedTeleportPos;

    @Inject(method = "onPlayerMove", cancellable = true, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/server/world/ServerWorld;)V"))
    private void chunkguard$move(PlayerMoveC2SPacket packet, CallbackInfo ci) {
        if (Parking.onMove(player, packet, requestedTeleportPos != null)) ci.cancel();
    }

    @Inject(method = "requestTeleport(DDDFFLjava/util/Set;)V", at = @At("HEAD"))
    private void chunkguard$teleport(double x, double y, double z, float yaw, float pitch, Set<PositionFlag> flags,
                                     CallbackInfo ci) {
        Parking.onTeleport(player);
    }

    @Inject(method = "onDisconnected", at = @At("HEAD"))
    private void chunkguard$disconnect(Text reason, CallbackInfo ci) {
        Parking.onDisconnect(player);
    }
}
