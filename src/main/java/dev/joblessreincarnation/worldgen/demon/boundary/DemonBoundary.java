package dev.joblessreincarnation.worldgen.demon.boundary;

import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Server-side checks shared by the movement and arrival entry points. */
public final class DemonBoundary {
    public static final String BLOCKED = "message.jobless_reincarnation.voyage.mist_blocked";
    private static final int NOTICE_INTERVAL = 60;
    private static final Map<ServerPlayer, Integer> LAST_NOTICE = new WeakHashMap<>();

    private DemonBoundary() {}

    public static boolean active(Level level) {
        return level instanceof ServerLevel server && server.dimension() == Level.OVERWORLD
                && server.getServer().isSameThread() && DemonWorlds.locked(server);
    }

    public static boolean carriesPlayer(Entity entity) {
        Entity root = entity.getRootVehicle();
        if (root instanceof ServerPlayer) return true;
        if (!root.isVehicle()) return false;
        for (Entity rider : root.getIndirectPassengers()) {
            if (rider instanceof ServerPlayer) return true;
        }
        return false;
    }

    public static boolean allowsMove(Entity entity, Vec3 delta, float yaw) {
        if (!active(entity.level())) return true;
        if (!finite(delta)) return false;
        return allowsMove((ServerLevel) entity.level(), entity, delta, yaw);
    }

    private static boolean allowsMove(ServerLevel level, Entity entity, Vec3 delta, float yaw) {
        if (!movesWithin(level, entity.getBoundingBox(), delta)) return false;
        boolean rotates = net.minecraft.util.Mth.wrapDegrees(entity.getYRot() - yaw) != 0;
        for (Entity rider : entity.getIndirectPassengers()) {
            AABB box = rider.getBoundingBox();
            if (!movesWithin(level, rotates ? turningEnvelope(entity, box) : box, delta)) return false;
        }
        return true;
    }

    private static boolean movesWithin(ServerLevel level, AABB box, Vec3 delta) {
        return DemonWorlds.permitsMove(level, box, box.move(delta));
    }

    static AABB turningEnvelope(Entity root, AABB rider) {
        double x = Math.max(Math.abs(rider.minX - root.getX()), Math.abs(rider.maxX - root.getX()));
        double z = Math.max(Math.abs(rider.minZ - root.getZ()), Math.abs(rider.maxZ - root.getZ()));
        double radius = Math.hypot(x, z);
        return new AABB(root.getX() - radius, rider.minY, root.getZ() - radius,
                root.getX() + radius, rider.maxY, root.getZ() + radius);
    }

    /** When a motion meets the boundary, preserve vertical movement and a legal sideways component. */
    public static Vec3 limitMove(Entity entity, Vec3 movement) {
        if (!carriesPlayer(entity) || !active(entity.level())) return movement;
        if (!finite(movement)) return Vec3.ZERO;
        ServerLevel level = (ServerLevel) entity.level();
        float yaw = entity.getYRot();
        Vec3 allowed = alongBoundary(movement, delta -> allowsMove(level, entity, delta, yaw));
        if (allowed != movement) notifyTraveler(entity);
        return allowed;
    }

    static Vec3 alongBoundary(Vec3 movement, java.util.function.Predicate<Vec3> permits) {
        if (permits.test(movement)) return movement;
        Vec3 alongX = new Vec3(movement.x(), movement.y(), 0);
        Vec3 alongZ = new Vec3(0, movement.y(), movement.z());
        Vec3 first = Math.abs(movement.x()) >= Math.abs(movement.z()) ? alongX : alongZ;
        Vec3 second = first == alongX ? alongZ : alongX;
        if (permits.test(first)) return first;
        if (permits.test(second)) return second;
        Vec3 vertical = new Vec3(0, movement.y(), 0);
        return permits.test(vertical) ? vertical : Vec3.ZERO;
    }

    /** Screen the destination, or the bounded area around a landing-point search, before reading it. */
    public static boolean allowsArrival(ServerLevel level, Entity entity, Vec3 feet, double searchRadius) {
        if (!active(level)) return true;
        if (!finite(feet)) return false;
        Vec3 delta = feet.subtract(entity.position());
        if (!DemonWorlds.permits(level, entity.getBoundingBox().move(delta).inflate(searchRadius, 0, searchRadius))) {
            return false;
        }
        for (Entity rider : entity.getIndirectPassengers()) {
            AABB box = turningEnvelope(entity, rider.getBoundingBox()).move(delta).inflate(searchRadius, 0, searchRadius);
            if (!DemonWorlds.permits(level, box)) return false;
        }
        return true;
    }

    public static void notifyTraveler(Entity entity) {
        Entity root = entity.getRootVehicle();
        if (root instanceof ServerPlayer player) notifyPlayer(player);
        for (Entity rider : root.getIndirectPassengers()) {
            if (rider instanceof ServerPlayer player) notifyPlayer(player);
        }
    }

    public static void notifyPlayer(ServerPlayer player) {
        if (player.connection == null || !player.connection.isAcceptingMessages()) return;
        int now = player.serverLevel().getServer().getTickCount();
        synchronized (LAST_NOTICE) {
            Integer previous = LAST_NOTICE.get(player);
            if (previous != null && now - previous < NOTICE_INTERVAL) return;
            LAST_NOTICE.put(player, now);
        }
        player.sendSystemMessage(Component.translatable(BLOCKED));
    }

    /** The recorded anchor is a coordinate only. Require an already loaded, clear standing space. */
    public static Optional<Vec3> loadedHome(ServerLevel level, ServerPlayer player) {
        return DemonWorlds.home(level).flatMap(pos -> standingPoint(level, player, pos, false));
    }

    private static Optional<Vec3> standingPoint(ServerLevel level, ServerPlayer player, BlockPos pos, boolean load) {
        Vec3 at = pos.getBottomCenter();
        AABB box = player.getDimensions(Pose.STANDING).makeBoundingBox(at);
        if (!level.getWorldBorder().isWithinBounds(pos) || level.isOutsideBuildHeight(pos)
                || level.isOutsideBuildHeight(pos.below()) || !DemonWorlds.permits(level, box)) return Optional.empty();
        if (!readyColumns(level, box.inflate(1, 0, 1), load)) return Optional.empty();
        return level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
                && !level.getBlockState(pos.below()).is(Blocks.MAGMA_BLOCK)
                && level.noCollision(player, box) && !level.containsAnyLiquid(box)
                && level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir()
                ? Optional.of(at) : Optional.empty();
    }

    private static BlockPos spawnColumn(ServerLevel level) {
        BlockPos stored = level.getLevelData().getSpawnPos();
        var border = level.getWorldBorder();
        return border.isWithinBounds(stored) ? stored
                : BlockPos.containing(border.getCenterX(), 0, border.getCenterZ());
    }

    private static double spawnSearchPadding(ServerLevel level) {
        return Math.max(1, level.getServer().getSpawnRadius(level)) + 2.0;
    }

    public static boolean allowsSpawnSearch(ServerLevel level, Entity entity) {
        return !active(level) || allowsSpawnSearchFrom(level, entity, spawnColumn(level));
    }

    public static boolean allowsSpawnSearchFrom(ServerLevel level, Entity entity, BlockPos start) {
        return allowsArrival(level, entity, start.getBottomCenter(), spawnSearchPadding(level));
    }

    /**
     * Used by construction and spawn packets. An unattached player may hold the raw column
     * until admission checks the saved position or an already loaded fallback.
     */
    public static BlockPos spawnWithoutLockRead(ServerLevel level) {
        if (!active(level)) return level.getSharedSpawnPos();
        BlockPos column = spawnColumn(level);
        double padding = spawnSearchPadding(level);
        AABB search = EntityType.PLAYER.getDimensions().makeBoundingBox(column.getBottomCenter()).inflate(padding, 0, padding);
        if (DemonWorlds.permits(level, search)) return level.getSharedSpawnPos();
        return DemonWorlds.home(level)
                .filter(pos -> level.getWorldBorder().isWithinBounds(pos) && DemonWorlds.permits(level, new AABB(pos)))
                .orElse(column);
    }

    public static boolean allowsSpawnChange(ServerLevel level, BlockPos position) {
        if (!active(level)) return true;
        var border = level.getWorldBorder();
        // Vanilla immediately adds a start ticket at the supplied point, not the border-centre fallback.
        int spawnChunks = level.getGameRules().getInt(GameRules.RULE_SPAWN_CHUNK_RADIUS);
        double ticketPadding = spawnChunks == 0 ? 0 : (spawnChunks + 13.0) * 16;
        double padding = Math.max(spawnSearchPadding(level), ticketPadding);
        return border.isWithinBounds(position) && DemonWorlds.permits(level, new AABB(position).inflate(padding, 0, padding));
    }

    public static boolean hasRespawnFallback(ServerPlayer player) {
        ServerLevel home = player.serverLevel().getServer().overworld();
        if (allowsSpawnSearch(home, player)) return true;
        // The vanilla keep-inventory probe preserves anchor charges. It can find a legal bed
        // even if the shared spawn and saved home cannot be used.
        DimensionTransition candidate = player.findRespawnPositionAndUseSpawnBlock(true, DimensionTransition.DO_NOTHING);
        return candidate != null && allowsArrival(candidate.newLevel(), player, candidate.pos(), 0);
    }

    public static boolean prepareBedSearch(ServerLevel level, BlockPos anchor, ServerPlayer player) {
        if (!DemonWorlds.locked(level)) return true;
        AABB search = player.getDimensions(Pose.STANDING).makeBoundingBox(anchor.getBottomCenter()).inflate(3, 0, 3);
        return level.getWorldBorder().isWithinBounds(anchor) && readyColumns(level, search, true);
    }

    private static boolean readyColumns(ServerLevel level, AABB search, boolean load) {
        if (!DemonWorlds.permits(level, search)) return false;
        int minX = SectionPos.blockToSectionCoord(search.minX);
        int minZ = SectionPos.blockToSectionCoord(search.minZ);
        int maxX = SectionPos.blockToSectionCoord(search.maxX);
        int maxZ = SectionPos.blockToSectionCoord(search.maxZ);
        if (maxX - minX > 1 || maxZ - minZ > 1) return false;
        boolean cold = false;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                cold |= level.getChunkSource().getChunkNow(x, z) == null;
            }
        }
        if (!cold) return true;
        if (!load) return false;
        int halo = ChunkLevel.RADIUS_AROUND_FULL_CHUNK;
        AABB required = new AABB((minX - halo) * 16.0, search.minY, (minZ - halo) * 16.0,
                (maxX + halo + 1) * 16.0, search.maxY, (maxZ + halo + 1) * 16.0);
        if (!DemonWorlds.permits(level, required)) return false;
        // FULL synchronous reads use vanilla short-lived UNKNOWN tickets, not a saved or region ticket.
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                level.getChunk(x, z);
            }
        }
        return true;
    }

    public static Optional<DimensionTransition> respawnFallback(ServerPlayer player, ServerLevel world,
            DimensionTransition.PostDimensionTransition post, boolean missingBed) {
        if (allowsSpawnSearch(world, player)) {
            return Optional.of(missingBed ? DimensionTransition.missingRespawnBlock(world, player, post)
                    : new DimensionTransition(world, player, post));
        }
        Optional<Vec3> at = DemonWorlds.home(world).flatMap(pos -> standingPoint(world, player, pos, true))
                .or(() -> standingPoint(world, player, world.getLevelData().getSpawnPos(), true));
        if (at.isEmpty() && player.level() == world) {
            at = standingPoint(world, player, player.blockPosition(), false);
        }
        return at.map(pos -> new DimensionTransition(world, pos, Vec3.ZERO,
                player.getYRot(), player.getXRot(), missingBed, post));
    }

    private static boolean finite(Vec3 position) {
        return Double.isFinite(position.x()) && Double.isFinite(position.y()) && Double.isFinite(position.z());
    }
}
