package tw.yuyue.chunkguard;

import com.mojang.brigadier.context.CommandContext;
import java.util.List;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * High Speed Chunk Guard, a dedicated server mod: the entry point. Loads GuardConfig, runs Parking's checks and then
 * SpeedGrant's once per server tick and registers /chunkguard for operators: status (default) and reload. A parked
 * player who leaves is resumed by MoveMixin, not here (see Parking); SpeedGrant forgets a player on join and leave.
 * Depends on: Fabric API (lifecycle, connection and command events), GuardConfig, Parking, SpeedGrant.
 */
public final class ChunkGuard implements DedicatedServerModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("HighSpeedChunkGuard");

    @Override
    public void onInitializeServer() {
        for (String problem : GuardConfig.load()) LOG.warn("Config: {}", problem);
        ServerTickEvents.END_SERVER_TICK.register(Parking::tick);
        ServerTickEvents.END_SERVER_TICK.register(SpeedGrant::tick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> SpeedGrant.forget(handler.player));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> SpeedGrant.forget(handler.player));
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(
                CommandManager.literal("chunkguard")
                        .requires(source -> source.hasPermissionLevel(2))
                        .executes(ChunkGuard::status)
                        .then(CommandManager.literal("status").executes(ChunkGuard::status))
                        .then(CommandManager.literal("reload").executes(ChunkGuard::reload))));
    }

    /** /chunkguard reload: reads the file again; values that do not parse keep their defaults and are reported. */
    private static int reload(CommandContext<ServerCommandSource> context) {
        List<String> problems = GuardConfig.load();
        ServerCommandSource source = context.getSource();
        source.sendFeedback(() -> Text.literal("High Speed Chunk Guard reloaded: " + GuardConfig.summary()), true);
        for (String problem : problems) source.sendError(Text.literal(problem));
        return problems.isEmpty() ? 1 : 0;
    }

    /**
     * /chunkguard [status]: the settings in use, the chunks each world holds loaded now (the count vanilla's debug
     * screen shows for an integrated server as ServerChunkCache), and every parked player.
     */
    private static int status(CommandContext<ServerCommandSource> context) {
        ServerCommandSource source = context.getSource();
        source.sendFeedback(() -> Text.literal("High Speed Chunk Guard: " + GuardConfig.summary()), false);
        StringBuilder chunks = new StringBuilder("Loaded chunks:");
        for (ServerWorld world : source.getServer().getWorlds()) {
            chunks.append(' ').append(world.getRegistryKey().getValue().getPath()).append(' ')
                    .append(world.getChunkManager().getLoadedChunkCount());
        }
        source.sendFeedback(() -> Text.literal(chunks.toString()), false);
        List<String> lines = Parking.describe(source.getServer());
        if (lines.isEmpty()) source.sendFeedback(() -> Text.literal("No player is parked."), false);
        for (String line : lines) source.sendFeedback(() -> Text.literal(line), false);
        return lines.size();
    }
}
