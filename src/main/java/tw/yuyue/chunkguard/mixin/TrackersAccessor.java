package tw.yuyue.chunkguard.mixin;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.server.world.ThreadedAnvilChunkStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Vanilla's trackers by entity id; every value is a Watchers through TrackerMixin. */
@Mixin(ThreadedAnvilChunkStorage.class)
public interface TrackersAccessor {
    @Accessor("entityTrackers")
    Int2ObjectMap<?> chunkguard$trackers();
}
