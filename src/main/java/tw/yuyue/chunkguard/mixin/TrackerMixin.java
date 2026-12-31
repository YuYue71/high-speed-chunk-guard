package tw.yuyue.chunkguard.mixin;

import java.util.List;
import java.util.Set;
import net.minecraft.entity.Entity;
import net.minecraft.server.network.EntityTrackerEntry;
import net.minecraft.server.network.PlayerAssociatedNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.chunkguard.Parking;
import tw.yuyue.chunkguard.Watchers;

/**
 * Who sees an entity, in the two cases vanilla's answer (the distance between the bodies) is wrong for:
 * - a parked player and their riders are seen where the player's client is (Parking.seenAt), not where the bodies wait;
 * - players stacked on one another by vanilla's riding, whichever mod sat them there, and spectators looking through
 *   the eyes of one of them always keep the whole stack. Vanilla would drop it when a resume moves one body far in one
 *   step before the others follow, and the client then loses its seat or its camera.
 * Every other pair is left to vanilla, or to a mod that changes this method.
 * Depends on: Parking.
 */
@Mixin(targets = "net.minecraft.server.world.ThreadedAnvilChunkStorage$EntityTracker")
abstract class TrackerMixin implements Watchers {
    @Shadow @Final EntityTrackerEntry entry;
    @Shadow @Final Entity entity;
    @Shadow @Final private Set<PlayerAssociatedNetworkHandler> listeners;

    @Shadow private int getMaxTrackDistance() { throw new AssertionError(); }
    @Shadow public abstract void updateTrackedStatus(List<ServerPlayerEntity> players);

    @Override
    public void chunkguard$refresh(List<ServerPlayerEntity> players) {
        updateTrackedStatus(players);
    }

    @Inject(method = "updateTrackedStatus(Lnet/minecraft/server/network/ServerPlayerEntity;)V", at = @At("HEAD"),
            cancellable = true)
    private void chunkguard$track(ServerPlayerEntity watcher, CallbackInfo ci) {
        if (watcher == entity || !(entity.getRootVehicle() instanceof ServerPlayerEntity root)) return;
        boolean together = watcher.getCameraEntity().getRootVehicle() == root && watcher.getWorld() == entity.getWorld();
        Vec3d seen = Parking.seenAt(entity);
        if (!together && seen == null) return;
        ci.cancel();
        if (together || chunkguard$inView(watcher, seen)) {
            if (listeners.add(watcher.networkHandler)) entry.startTracking(watcher);
        } else if (listeners.remove(watcher.networkHandler)) {
            entry.stopTracking(watcher);
        }
    }

    /**
     * Vanilla's own rule, measured to the spot the entity is seen at. A watcher who is parked too (or rides or
     * spectates someone who is) looks from where their client is, so two flyers side by side see each other; the chunks
     * they were sent are those around their body, so these do not count then.
     */
    private boolean chunkguard$inView(ServerPlayerEntity watcher, Vec3d seen) {
        Vec3d parked = Parking.seenAt(watcher.getCameraEntity());
        Vec3d from = parked != null ? parked : watcher.getPos();
        int view = MathHelper.clamp(watcher.getViewDistance(), 2, watcher.server.getPlayerManager().getViewDistance());
        double reach = Math.min(getMaxTrackDistance(), view * 16);
        double dx = from.x - seen.x, dz = from.z - seen.z;
        if (dx * dx + dz * dz > reach * reach || !entity.canBeSpectated(watcher)) return false;
        int cx = MathHelper.floor(seen.x) >> 4, cz = MathHelper.floor(seen.z) >> 4;
        return parked != null || watcher.getChunkFilter().isWithinDistance(cx, cz)
                && !watcher.networkHandler.chunkDataSender.isInNextBatch(ChunkPos.toLong(cx, cz));
    }
}
