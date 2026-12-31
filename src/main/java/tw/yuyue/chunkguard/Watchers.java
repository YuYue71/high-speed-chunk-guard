package tw.yuyue.chunkguard;

import java.util.List;
import net.minecraft.server.network.ServerPlayerEntity;

/**
 * What TrackerMixin adds to vanilla's per-entity tracker (a package-private class, so Parking reaches it through
 * this). It lives outside the mixin package because classes there cannot be used from normal code.
 */
public interface Watchers {
    /** Works out again which of these players see the entity, telling each client whose answer changed. */
    void chunkguard$refresh(List<ServerPlayerEntity> players);
}
