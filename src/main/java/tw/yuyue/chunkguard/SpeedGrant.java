package tw.yuyue.chunkguard;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;

/**
 * Speed grants (user decision 2026-12-31): tells clients that listen on CHANNEL (Origo 4.2.0 and later) how fast this
 * server lets them glide, GuardConfig.clientSpeedLimit, so a player needs no add-on to pass the client's own
 * multiplayer limit (Origo keeps under Mach 1, 314 b/s, below vanilla's "moved too quickly" check of about 340 b/s).
 * A grant only holds where Parking may park the player (the guard on, not an exempt operator, a world where parking
 * is allowed): a parked player's moves never reach vanilla's checks, so a fast client is not pulled back, and below
 * start-speed the client stays under that check as long as start-speed is under about 340 b/s (README says so).
 * Once per server tick each listening player's grant for where they are now is worked out and sent when it changed,
 * so a reload, a change of world, a respawn or a change of operator status reaches the client without events of
 * their own; a grant taken back is sent as 0. Clients that did not register the channel are skipped
 * (ServerPlayNetworking.canSend), so vanilla clients and older mods get nothing.
 * Wire format, version 1: a VarInt 1, then a double: blocks per second, +Infinity for no limit, 0 for none.
 * Depends on: Fabric networking API, GuardConfig, ChunkGuard (the log). Server thread only.
 */
public final class SpeedGrant {
    /** The channel, under this mod's id; Origo listens on the same identifier. */
    public static final Identifier CHANNEL = new Identifier("highspeedchunkguard", "speed_limit");
    private static final int VERSION = 1;

    /** The grant last sent to each online player by UUID; absent while none was sent since they joined. */
    private static final Map<UUID, Double> SENT = new HashMap<>();

    private SpeedGrant() {}

    /** Once per server tick: sends each listening player's grant when it differs from the last one sent. */
    static void tick(MinecraftServer server) {
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            if (!ServerPlayNetworking.canSend(player, CHANNEL)) continue;
            double grant = grant(player);
            Double last = SENT.get(player.getUuid());
            // Nothing granted and nothing sent yet: the client already keeps its own limit.
            if (last == null ? grant == 0 : last == grant) continue;
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeVarInt(VERSION);
            buf.writeDouble(grant);
            ServerPlayNetworking.send(player, CHANNEL, buf);
            SENT.put(player.getUuid(), grant);
            if (GuardConfig.log) {
                String name = player.getGameProfile().getName();
                if (grant == 0) ChunkGuard.LOG.info("Speed grant of {} taken back", name);
                else ChunkGuard.LOG.info("{} may glide at {}", name,
                        Double.isInfinite(grant) ? "any speed" : GuardConfig.fmt(grant) + " b/s");
            }
        }
    }

    /** The grant for the player where they are now: 0 for none, +Infinity for no limit, else blocks per second. */
    static double grant(ServerPlayerEntity player) {
        double limit = GuardConfig.clientSpeedLimit;
        if (!GuardConfig.enabled || limit == 0) return 0;
        if (GuardConfig.exemptOps && player.hasPermissionLevel(2)) return 0;
        if (!GuardConfig.ceilingDimensions && player.getServerWorld().getDimension().hasCeiling()) return 0;
        return limit < 0 ? Double.POSITIVE_INFINITY : limit;
    }

    /** A player joined or left: the next grant is worked out afresh, so a rejoin sends it again. */
    static void forget(ServerPlayerEntity player) {
        SENT.remove(player.getUuid());
    }
}
