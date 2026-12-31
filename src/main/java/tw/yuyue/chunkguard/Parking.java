package tw.yuyue.chunkguard;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityPose;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.registry.RegistryKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Util;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;
import net.minecraft.world.border.WorldBorder;
import tw.yuyue.chunkguard.mixin.TrackersAccessor;

/**
 * Parking: the server half of a hyperspeed cruise (ported from Origo's single player cruise, where the integrated
 * server parks the host's player). Every move packet of a gliding player goes through onMove: past
 * GuardConfig.startSpeed the player is parked, meaning their packets are dropped, so the server body waits where it
 * was and the server neither moves it along the path nor loads, generates or sends the chunks there; the client keeps
 * flying (in 1.20.4 the client never stops for missing chunks) and its packets only update where it says it is.
 * The park ends (resume) when the client is slower than GuardConfig.resumeSpeed, lands, is below the world slower
 * than GuardConfig.startSpeed (a fast one stays parked: let go there it flies on unparked, loading chunks at full speed
 * until it parks again; user test 2026-12-30: 3 s behind after a resume below the world at about 1900 b/s), the
 * body stops gliding (the elytra breaks or is taken off), no packet comes for SILENCE_MS, the player leaves, or the
 * guard is turned off. If the client's spot is within the build height and its chunks are not loaded yet, the
 * player stays parked while tickets load them in the background (requestResume, at most LOAD_WAIT_MS), around
 * the spot and a second ahead along the client's motion, since loading them at once stalls the whole server, and so
 * does vanilla's own move once packets flow again (Entity.move reads the block under the player, loading its chunk;
 * user test 2026-12-30: 2.6 s behind after a low resume in new terrain).
 * Then the body moves to the client's spot without a teleport packet (so the client feels nothing) and the chunk
 * tickets follow; if that spot is inside terrain the client flew through unseen, or below the world (a parked client
 * sees no terrain, so a dive goes through the ground; user decision 2026-12-30: the surface, not the void), the player
 * is teleported onto the surface instead, or back to the body when no free spot is found. A server teleport (a
 * command, a portal), death or a world change ends a park with no move: the server put the player somewhere itself.
 * Speeds come from the positions the client sends, per packet rather than per server tick (Track): a server catching
 * up after a stall runs many ticks at once, which read a fast client as slow (user test 2026-12-30: a park ended as
 * "slowed down" at over 450 b/s). Durations are real time for the same reason. A packet at exactly the last kept spot
 * is not a step: vanilla's interactItem sends the player's position before every item use, so a fast-click mod sends
 * dozens of them a tick (user test 2026-12-30: Tweakeroo's fast right click on fireworks, steps all 0, parks ended
 * as slowed down at once and the server fell 3 to 4 s behind). A client truly at rest sends no new spot, so its
 * park ends by SILENCE_MS instead.
 * Risk: the server trusts the client's end spot and skips every movement check in between (GuardConfig's file says
 * so); only for servers that already trust movement. A resume that waited LOAD_WAIT_MS in vain, and one on leaving
 * the game (which cannot wait), load the end chunks at once on the server thread: a stall, but one spot.
 * Others see a parked player where the client is, not where the body waits (user request 2026-12-31: a friend
 * spectating or riding a flyer should see the flight): the packets about the player, and about whoever rides them,
 * carry that spot (seenAt). The bodies of the riders and of spectators looking through the player's eyes wait with the
 * player's, so they load no chunks either, and a rider who gets off is back where the body waits. The body does not
 * move along for real because in unloaded chunks fireworks do not run and vanilla's block checks load chunks at once.
 * Depends on: GuardConfig, ChunkGuard (log), Watchers. Mixins: MoveMixin (onMove, onTeleport, onDisconnect),
 * TravelMixin (parked), SeenMixin and TrackerMixin (seenAt), TrackersAccessor (refreshWatchers).
 * Server thread only: MoveMixin's move hook runs after forceMainThread, its disconnect hook inside vanilla's
 * onDisconnected, and the tick and the commands run there. Fabric's own disconnect event is not used: it can fire
 * first on a network thread, where nothing here may be touched (user test 2026-12-30: a parked player left unresumed).
 */
public final class Parking {
    /** Steps (move packets) the speed is averaged over: half a second of the client's ticks. */
    private static final int WINDOW = 10;
    /** Steps needed before the speed can park or resume a player, so one jump is not enough. */
    private static final int MIN_SPAN = 4;
    /** Milliseconds without a move packet after which a park ends at the last spot. */
    private static final long SILENCE_MS = 5_000;
    /** Highest blocks above the surface searched for room when the end spot is inside terrain. */
    private static final int SURFACE_ROOM = 16;
    /** Most milliseconds a resume waits for the end spot's chunks to load in the background. */
    private static final long LOAD_WAIT_MS = 10_000;
    /** Loads the end spot's chunks for a resume; expires by itself once the player's own tickets are there. */
    private static final ChunkTicketType<ChunkPos> RESUME_TICKET =
            ChunkTicketType.create("highspeedchunkguard_resume", Comparator.comparingLong(ChunkPos::toLong), 300);
    /** Vanilla's limits for packet coordinates (ServerPlayNetworkHandler.clampHorizontal, clampVertical). */
    private static final double MAX_HORIZONTAL = 3.0E7, MAX_VERTICAL = 2.0E7;

    private static final Map<UUID, Track> TRACKS = new HashMap<>();
    private static final Map<UUID, Park> PARKED = new HashMap<>();

    private Parking() {}

    /**
     * The last WINDOW + 1 positions a client sent, one per move packet that changes its position. A vanilla client
     * sends one per tick of its own while it moves (a still one goes at most every 20 ticks, after under 0.0002 blocks,
     * too little to matter), so a step is a client tick whatever the server's tick rate does meanwhile.
     * Risk: a modded client that sends more than one position per tick reads faster than it is, so it parks sooner.
     */
    private static final class Track {
        private final double[] x = new double[WINDOW + 1], y = new double[WINDOW + 1], z = new double[WINDOW + 1];
        private int size;

        void add(double px, double py, double pz) {
            if (size == x.length) {
                System.arraycopy(x, 1, x, 0, size - 1);
                System.arraycopy(y, 1, y, 0, size - 1);
                System.arraycopy(z, 1, z, 0, size - 1);
                size--;
            }
            x[size] = px;
            y[size] = py;
            z[size] = pz;
            size++;
        }

        /** Whether a spot is exactly the last one kept: a repeat (see the class note), not a step. */
        boolean repeats(double px, double py, double pz) {
            return size > 0 && x[size - 1] == px && y[size - 1] == py && z[size - 1] == pz;
        }

        /** Steps covered by the positions kept. */
        int span() {
            return Math.max(0, size - 1);
        }

        /** Blocks per second along the kept path (20 steps a second), 0 with fewer than MIN_SPAN steps. */
        double speed() {
            if (span() < MIN_SPAN) return 0;
            double path = 0;
            for (int i = 1; i < size; i++) {
                double dx = x[i] - x[i - 1], dy = y[i] - y[i - 1], dz = z[i] - z[i - 1];
                path += Math.sqrt(dx * dx + dy * dy + dz * dz);
            }
            return path / span() * 20.0;
        }

        /**
         * Blocks per second as if the steps the window is still missing had been still: lets one huge step park at
         * once (a client this fast would otherwise cross thousands of blocks unparked before MIN_SPAN steps; user test
         * 2026-12-30, 76 s behind at about 20000 b/s), while a normal climb past startSpeed still needs MIN_SPAN steps.
         */
        double reach() {
            double path = 0;
            for (int i = 1; i < size; i++) {
                double dx = x[i] - x[i - 1], dy = y[i] - y[i - 1], dz = z[i] - z[i - 1];
                path += Math.sqrt(dx * dx + dy * dy + dz * dz);
            }
            return path / WINDOW * 20.0;
        }

        /** The kept steps in blocks, oldest first, for the log of a park that ends as slowed down. */
        String steps() {
            StringBuilder out = new StringBuilder();
            for (int i = 1; i < size; i++) {
                double dx = x[i] - x[i - 1], dy = y[i] - y[i - 1], dz = z[i] - z[i - 1];
                if (out.length() > 0) out.append(' ');
                out.append(Math.round(Math.sqrt(dx * dx + dy * dy + dz * dz)));
            }
            return out.toString();
        }

        /** The last step, the client's velocity per tick as far as the server can tell. */
        Vec3d lastStep() {
            if (size < 2) return Vec3d.ZERO;
            return new Vec3d(x[size - 1] - x[size - 2], y[size - 1] - y[size - 2], z[size - 1] - z[size - 2]);
        }
    }

    /** A parked player: the world it was parked in, the client's last spot and look, and when (ms) packets came. */
    private static final class Park {
        final RegistryKey<World> world;
        final Track track;
        final long since;
        final double bodyX, bodyZ;
        double x, y, z;
        float yaw, pitch;
        long lastPacket;
        double speed;
        /** Why the park is ending while it waits for the end chunks, null while it is not ending. */
        String ending;
        long endingSince;
        long requestedChunk = Long.MIN_VALUE;

        Park(ServerPlayerEntity player, Track track, long now) {
            this.world = player.getServerWorld().getRegistryKey();
            this.track = track;
            this.since = now;
            this.bodyX = player.getX();
            this.bodyZ = player.getZ();
            this.yaw = player.getYaw();
            this.pitch = player.getPitch();
            this.lastPacket = now;
        }
    }

    /**
     * MoveMixin, for each move packet on the server thread before vanilla handles it: returns true when the packet
     * must be dropped (the player is or just got parked). A packet with coordinates that are not finite is left to
     * vanilla, which disconnects for it; with a server teleport still unconfirmed vanilla ignores the move anyway.
     */
    public static boolean onMove(ServerPlayerEntity player, PlayerMoveC2SPacket packet, boolean teleportPending) {
        UUID id = player.getUuid();
        long now = Util.getMeasuringTimeMs();
        Park park = PARKED.get(id);
        if (park == null) {
            if (!GuardConfig.enabled || teleportPending || !mayPark(player)) {
                TRACKS.remove(id);
                return false;
            }
            if (!packet.changesPosition()) return false;
            double x = packet.getX(player.getX()), y = packet.getY(player.getY()), z = packet.getZ(player.getZ());
            if (!finite(x, y, z)) return false;
            Track track = TRACKS.computeIfAbsent(id, key -> new Track());
            if (track.repeats(x, y, z)) return false;
            track.add(x, y, z);
            double speed = Math.max(track.speed(), track.reach());
            if (speed < GuardConfig.startSpeed) return false;
            park = new Park(player, track, now);
            park.x = clamp(x, MAX_HORIZONTAL);
            park.y = clamp(y, MAX_VERTICAL);
            park.z = clamp(z, MAX_HORIZONTAL);
            park.speed = speed;
            TRACKS.remove(id);
            PARKED.put(id, park);
            if (GuardConfig.log) {
                ChunkGuard.LOG.info("{} parked at {} b/s near {} {} {} in {}", player.getName().getString(),
                        GuardConfig.fmt(Math.round(speed)), Math.round(player.getX()), Math.round(player.getY()),
                        Math.round(player.getZ()), park.world.getValue());
            }
            return true;
        }
        // A repeat is dropped like every parked packet but counts for nothing, not even against SILENCE_MS.
        if (packet.changesPosition() && !packet.isOnGround()) {
            double x = clamp(packet.getX(park.x), MAX_HORIZONTAL), y = clamp(packet.getY(park.y), MAX_VERTICAL),
                    z = clamp(packet.getZ(park.z), MAX_HORIZONTAL);
            if (park.track.repeats(x, y, z)) return true;
        }
        park.lastPacket = now;
        // Vanilla counts a move as activity; dropped, it would let the idle timeout kick a player who is flying.
        player.updateLastActionTime();
        if (packet.changesPosition()) {
            double x = packet.getX(park.x), y = packet.getY(park.y), z = packet.getZ(park.z);
            if (finite(x, y, z)) {
                park.x = clamp(x, MAX_HORIZONTAL);
                park.y = clamp(y, MAX_VERTICAL);
                park.z = clamp(z, MAX_HORIZONTAL);
                park.track.add(park.x, park.y, park.z);
                park.speed = park.track.speed();
            }
        }
        if (packet.changesLook()) {
            float yaw = packet.getYaw(park.yaw), pitch = packet.getPitch(park.pitch);
            if (Float.isFinite(yaw) && Float.isFinite(pitch)) {
                park.yaw = yaw;
                park.pitch = MathHelper.clamp(pitch, -90.0f, 90.0f);
                // Vanilla sends others the body's look, so it turns with the client; only its spot stays.
                player.setYaw(park.yaw);
                player.setPitch(park.pitch);
                player.setHeadYaw(park.yaw);
            }
        }
        String reason = null;
        if (packet.isOnGround()) reason = "landed";
        else if (park.track.span() >= MIN_SPAN && park.speed < GuardConfig.resumeSpeed) {
            // The steps are logged to tell a real slowdown from a client that stalls (user test 2026-12-30: parks
            // ended as slowed down within the same tick, again and again, while the client was far above the world).
            reason = "slowed down, steps " + park.track.steps();
        }
        else if (park.y < player.getServerWorld().getBottomY() && park.speed < GuardConfig.startSpeed) {
            reason = "fell below the world";
        }
        if (reason != null) requestResume(player, park, reason);
        else if (park.ending != null && park.speed >= GuardConfig.startSpeed) park.ending = null;
        return true;
    }

    /** MoveMixin, at the head of every server teleport of the player: a park ends where the server puts them. */
    public static void onTeleport(ServerPlayerEntity player) {
        UUID id = player.getUuid();
        TRACKS.remove(id);
        Park park = PARKED.remove(id);
        if (park != null && GuardConfig.log) {
            ChunkGuard.LOG.info("{} unparked by a server teleport", player.getName().getString());
        }
    }

    /**
     * MoveMixin, at the head of vanilla's onDisconnected, before PlayerManager.remove saves the player: a parked player
     * is resumed first, so the save has the real spot. Off the server thread (not expected) nothing is touched; the
     * tick then drops the park of the player who is gone, who comes back where the body waited.
     */
    public static void onDisconnect(ServerPlayerEntity player) {
        if (!player.server.isOnThread()) return;
        UUID id = player.getUuid();
        TRACKS.remove(id);
        Park park = PARKED.get(id);
        if (park != null) resume(player, park, "left the game", true);
    }

    /** Once per server tick: ends the parks whose player died, changed worlds, stopped gliding or went silent. */
    public static void tick(MinecraftServer server) {
        if (PARKED.isEmpty()) return;
        long now = Util.getMeasuringTimeMs();
        for (UUID id : new ArrayList<>(PARKED.keySet())) {
            Park park = PARKED.get(id);
            ServerPlayerEntity player = server.getPlayerManager().getPlayer(id);
            if (player == null || player.isRemoved() || !player.isAlive()
                    || player.getServerWorld().getRegistryKey() != park.world) {
                // Gone, dead or moved to another world by the server: nothing to move.
                PARKED.remove(id);
                if (GuardConfig.log) ChunkGuard.LOG.info("{} unparked: no longer in that world or alive", id);
            } else if (park.ending != null) {
                requestResume(player, park, park.ending);
            } else if (!GuardConfig.enabled) {
                requestResume(player, park, "the guard was turned off");
            } else if (!player.isFallFlying()) {
                requestResume(player, park, "stopped gliding");
            } else if (now - park.lastPacket > SILENCE_MS) {
                requestResume(player, park, "sent no movement for " + SILENCE_MS / 1000 + " s");
            }
            if (player != null && PARKED.containsKey(id)) refreshWatchers(player);
        }
    }

    /** TravelMixin: whether this entity is a parked player, whose body must neither glide nor gather fall distance. */
    public static boolean parked(Entity entity) {
        return !PARKED.isEmpty() && entity instanceof ServerPlayerEntity player && PARKED.containsKey(player.getUuid());
    }

    /**
     * SeenMixin and TrackerMixin: where others see this entity when that is not where it is, so the client's spot of a
     * parked player, and the same distance from it for whatever rides them; null for every other entity.
     */
    public static Vec3d seenAt(Entity entity) {
        if (PARKED.isEmpty() || !(entity.getRootVehicle() instanceof ServerPlayerEntity player)) return null;
        Park park = PARKED.get(player.getUuid());
        if (park == null) return null;
        Vec3d spot = new Vec3d(park.x, park.y, park.z);
        return entity == player ? spot : spot.add(entity.getPos().subtract(player.getPos()));
    }

    /**
     * Works out who sees a parked player and their riders once a tick: vanilla does it only when a body changes
     * sections, which a waiting one never does.
     */
    private static void refreshWatchers(ServerPlayerEntity player) {
        ServerWorld world = player.getServerWorld();
        Int2ObjectMap<?> trackers =
                ((TrackersAccessor) world.getChunkManager().threadedAnvilChunkStorage).chunkguard$trackers();
        player.streamSelfAndPassengers().forEach(entity -> {
            if (trackers.get(entity.getId()) instanceof Watchers watchers) watchers.chunkguard$refresh(world.getPlayers());
        });
    }

    /** /chunkguard status: one line per parked player. */
    public static List<String> describe(MinecraftServer server) {
        List<String> lines = new ArrayList<>();
        long now = Util.getMeasuringTimeMs();
        PARKED.forEach((id, park) -> {
            ServerPlayerEntity player = server.getPlayerManager().getPlayer(id);
            String name = player == null ? id.toString() : player.getName().getString();
            double away = Math.hypot(park.x - park.bodyX, park.z - park.bodyZ);
            lines.add(name + ": parked " + seconds(now - park.since) + " s, " + Math.round(away)
                    + " blocks from the body, " + Math.round(park.speed) + " b/s"
                    + (park.ending == null ? "" : ", ending (" + park.ending + "), waiting for the chunks there"));
        });
        return lines;
    }

    /** Whether the player may be parked now: gliding alone, alive, not exempt, in a world where parking is allowed. */
    private static boolean mayPark(ServerPlayerEntity player) {
        if (!player.isFallFlying() || player.hasVehicle() || !player.isAlive() || player.isSpectator()) return false;
        if (GuardConfig.exemptOps && player.hasPermissionLevel(2)) return false;
        return GuardConfig.ceilingDimensions || !player.getServerWorld().getDimension().hasCeiling();
    }

    /**
     * Ends a park once the client's spot can be checked without loading chunks on the server thread: at once when the
     * spot is above the build height or its chunks are loaded, else after a ticket has loaded them (this is called
     * again by each packet and each tick meanwhile, following the spot), or after LOAD_WAIT_MS regardless.
     */
    private static void requestResume(ServerPlayerEntity player, Park park, String reason) {
        long now = Util.getMeasuringTimeMs();
        if (park.ending == null) {
            park.ending = reason;
            park.endingSince = now;
        }
        ServerWorld world = player.getServerWorld();
        Box box = player.getDimensions(EntityPose.STANDING).getBoxAt(target(world, park));
        // Below the world the column's chunks are still needed: the player goes onto its surface.
        boolean above = box.minY >= world.getTopY();
        if (above || loaded(world, box) || now - park.endingSince >= LOAD_WAIT_MS) {
            long waited = now - park.endingSince;
            resume(player, park, park.ending + (waited >= 100 ? ", waited " + seconds(waited) + " s for the chunks" : ""),
                    false);
            return;
        }
        Vec3d at = box.getCenter();
        ChunkPos center = new ChunkPos(MathHelper.floor(at.x) >> 4, MathHelper.floor(at.z) >> 4);
        if (center.toLong() != park.requestedChunk) {
            // Radius 1: the box's chunk and its neighbours, which covers a box on a chunk edge. The client still moves
            // while it waits, so the chunk a second ahead is asked for too, or the wait could chase it chunk by chunk.
            world.getChunkManager().addTicket(RESUME_TICKET, center, 1, center);
            Vec3d ahead = at.add(park.track.lastStep().multiply(20.0));
            ChunkPos next = new ChunkPos(MathHelper.floor(ahead.x) >> 4, MathHelper.floor(ahead.z) >> 4);
            if (!next.equals(center)) world.getChunkManager().addTicket(RESUME_TICKET, next, 1, next);
            park.requestedChunk = center.toLong();
        }
    }

    /** The client's spot kept inside the world border. */
    private static Vec3d target(ServerWorld world, Park park) {
        WorldBorder border = world.getWorldBorder();
        double x = MathHelper.clamp(park.x, border.getBoundWest() + 0.5, border.getBoundEast() - 0.5);
        double z = MathHelper.clamp(park.z, border.getBoundNorth() + 0.5, border.getBoundSouth() - 0.5);
        return new Vec3d(x, park.y, z);
    }

    /** Whether every chunk under the box is loaded, so checking it needs no load. */
    private static boolean loaded(ServerWorld world, Box box) {
        int x0 = MathHelper.floor(box.minX) >> 4, x1 = MathHelper.floor(box.maxX) >> 4;
        int z0 = MathHelper.floor(box.minZ) >> 4, z1 = MathHelper.floor(box.maxZ) >> 4;
        for (int cx = x0; cx <= x1; cx++) {
            for (int cz = z0; cz <= z1; cz++) {
                if (!world.isChunkLoaded(cx, cz)) return false;
            }
        }
        return true;
    }

    /**
     * Ends a park: moves the body to the client's spot inside the world border, quietly when that spot is free,
     * by a teleport onto the surface when it is inside terrain or below the world, back to the body when no free spot
     * is found.
     * leaving: the player is disconnecting, so nothing may be sent; the body only takes the spot for the save, and
     * the chunk tickets stay for the removal that follows, which reads them from the old spot.
     */
    private static void resume(ServerPlayerEntity player, Park park, String reason, boolean leaving) {
        PARKED.remove(player.getUuid());
        ServerWorld world = player.getServerWorld();
        Vec3d target = target(world, park);
        double x = target.x, z = target.z;
        Vec3d spot = freeSpot(world, player, target);
        double away = Math.hypot(x - park.bodyX, z - park.bodyZ);
        player.fallDistance = 0;
        // Riders of a player who leaves get off here, where their own bodies are, not at the far spot being saved.
        if (leaving) player.removeAllPassengers();
        if (leaving) {
            if (spot != null) player.refreshPositionAndAngles(spot.x, spot.y, spot.z, park.yaw, park.pitch);
            else reason += ", no free spot there, kept where the body waited";
        } else if (spot == target) {
            // No teleport packet: the client is already there, so the next packet is a short move from here.
            player.refreshPositionAndAngles(x, park.y, z, park.yaw, park.pitch);
            player.setVelocity(park.track.lastStep());
            player.networkHandler.syncWithPlayerPosition();
        } else if (spot != null) {
            player.networkHandler.requestTeleport(spot.x, spot.y, spot.z, park.yaw, park.pitch);
            // "fell below the world" already says where; other reasons there get it added.
            if (target.y >= world.getBottomY()) reason += ", inside terrain";
            else if (!reason.startsWith("fell below the world")) reason += ", below the world";
            reason += ", moved onto the surface";
        } else {
            player.networkHandler.requestTeleport(player.getX(), player.getY(), player.getZ(), park.yaw, park.pitch);
            reason += ", no free spot there, sent back to where the body waited";
        }
        if (!leaving) {
            world.getChunkManager().updatePosition(player);
            // Riders come along at once; left to their next tick, others would lose sight of them for a moment.
            for (Entity rider : player.getPassengersDeep()) {
                rider.getVehicle().updatePassengerPosition(rider);
                if (rider instanceof ServerPlayerEntity other) world.getChunkManager().updatePosition(other);
            }
        }
        if (GuardConfig.log) {
            ChunkGuard.LOG.info("{} resumed after {} s, {} blocks from where they were parked ({})",
                    player.getName().getString(), seconds(Util.getMeasuringTimeMs() - park.since), Math.round(away),
                    reason);
        }
    }

    /** Milliseconds as seconds with one decimal, for the log and the status. */
    private static String seconds(long ms) {
        return String.format(Locale.ROOT, "%.1f", ms / 1000.0);
    }

    /**
     * Where the player can be at target: target itself (the same instance) when a standing player fits there or it is
     * above the build height, else a free spot above the surface of that column, else (with a ceiling, or no room
     * there) the nearest free spot up or down the column, else null. Below the world target is never kept (the void
     * is empty but kills) and the search only goes up from the bottom. Loads the chunks it looks at when
     * requestResume has not (it gave up waiting, or the player is leaving), which may generate them on the server
     * thread.
     */
    private static Vec3d freeSpot(ServerWorld world, ServerPlayerEntity player, Vec3d target) {
        Box box = player.getDimensions(EntityPose.STANDING).getBoxAt(target);
        if (box.minY >= world.getTopY()) return target;
        boolean below = target.y < world.getBottomY();
        loadUnder(world, box);
        if (!below && world.isSpaceEmpty(player, box)) return target;
        int bx = MathHelper.floor(target.x), bz = MathHelper.floor(target.z);
        if (!world.getDimension().hasCeiling()) {
            int surface = world.getTopY(Heightmap.Type.MOTION_BLOCKING, bx, bz);
            for (int y = Math.max(surface, MathHelper.floor(target.y)), end = y + SURFACE_ROOM; y <= end; y++) {
                Vec3d up = new Vec3d(target.x, y, target.z);
                if (fits(world, player, up)) return up;
            }
        }
        int from = below ? world.getBottomY() : MathHelper.floor(target.y);
        for (int y = from + 1; y < world.getTopY(); y++) {
            Vec3d up = new Vec3d(target.x, y, target.z);
            if (fits(world, player, up)) return up;
        }
        for (int y = from - 1; !below && y > world.getBottomY(); y--) {
            Vec3d down = new Vec3d(target.x, y, target.z);
            if (fits(world, player, down)) return down;
        }
        return null;
    }

    private static boolean fits(ServerWorld world, ServerPlayerEntity player, Vec3d at) {
        return world.isSpaceEmpty(player, player.getDimensions(EntityPose.STANDING).getBoxAt(at));
    }

    /** Loads the chunks under the box; the collision check alone would treat unloaded chunks as empty. */
    private static void loadUnder(ServerWorld world, Box box) {
        int x0 = MathHelper.floor(box.minX) >> 4, x1 = MathHelper.floor(box.maxX) >> 4;
        int z0 = MathHelper.floor(box.minZ) >> 4, z1 = MathHelper.floor(box.maxZ) >> 4;
        for (int cx = x0; cx <= x1; cx++) {
            for (int cz = z0; cz <= z1; cz++) world.getChunk(cx, cz);
        }
    }

    private static boolean finite(double x, double y, double z) {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
    }

    private static double clamp(double value, double limit) {
        return MathHelper.clamp(value, -limit, limit);
    }
}
