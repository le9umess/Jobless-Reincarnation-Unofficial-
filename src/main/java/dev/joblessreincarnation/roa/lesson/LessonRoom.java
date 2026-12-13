package dev.joblessreincarnation.roa.lesson;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.roa.RoaActor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Local feet in the v1 city. The yard's two stone marks are (92,4,54) and (96,4,54). */
enum LessonRoom {
    STUDY(51, 49, 67, 61, 60, 56, 63, 56),
    COURT(85, 47, 103, 63, 96, 54, 92, 54);

    private final int minX, minZ, maxX, maxZ;
    private final int firstX, firstZ, secondX, secondZ;

    LessonRoom(int minX, int minZ, int maxX, int maxZ, int firstX, int firstZ, int secondX, int secondZ) {
        this.minX = minX;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxZ = maxZ;
        this.firstX = firstX;
        this.firstZ = firstZ;
        this.secondX = secondX;
        this.secondZ = secondZ;
    }

    boolean contains(BlockPos origin, Entity actor) {
        Vec3 delta = actor.position().subtract(Vec3.atLowerCornerOf(origin));
        return delta.x >= minX && delta.x < maxX && delta.z >= minZ && delta.z < maxZ
                && Math.abs(delta.y - 4) <= 1.5;
    }

    BlockPos mark(BlockPos origin, boolean eris) {
        return eris ? origin.offset(firstX, 4, firstZ) : origin.offset(secondX, 4, secondZ);
    }

    static boolean clear(ServerLevel world, RoaActor actor, BlockPos mark) {
        AABB body = actor.getDimensions(actor.getPose()).makeBoundingBox(Vec3.atBottomCenterOf(mark));
        return NpcLoadedChunks.ready(world, body) && world.isPositionEntityTicking(mark)
                && world.getWorldBorder().isWithinBounds(body)
                && world.getBlockState(mark.below()).isFaceSturdy(world, mark.below(), Direction.UP)
                && !world.containsAnyLiquid(body) && world.noCollision(actor, body)
                && world.getEntities(actor, body, e -> e.isAlive() && !e.isSpectator()
                        && (e instanceof LivingEntity || e.blocksBuilding)).isEmpty();
    }

    /** Check the player's space and the partner's reach before accepting a sparring contact. */
    static boolean clearLane(ServerPlayer player, RoaActor partner) {
        var from = player.getBoundingBox();
        var to = partner.getBoundingBox();
        var lane = from.minmax(to).inflate(.2, 0, .2);
        return player.serverLevel().getEntities(player, lane, e -> {
            if (e == partner || e.isSpectator() || !(e instanceof LivingEntity) || !e.isAlive()) return false;
            var obstacle = e.getBoundingBox();
            return obstacle.intersects(from) || obstacle.intersects(to)
                    || obstacle.inflate(.5).clip(from.getCenter(), to.getCenter()).isPresent();
        }).isEmpty();
    }
}
