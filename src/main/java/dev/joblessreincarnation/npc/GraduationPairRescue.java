package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Moves only the existing, identified pair to two independently ticking destinations in the same world. */
final class GraduationPairRescue {
    static final class Stall {
        private static final int ATTEMPTS = 400, RETRY = 100;
        @Nullable private Vec3 teacherOrigin, horseOrigin;
        private long lastTick = Long.MIN_VALUE, pausedTick = Long.MIN_VALUE;
        private int remaining = ATTEMPTS;
        private boolean sawFailure;

        /** Call only for a real attempted travel tick. A repeated observation can supply its actual failure. */
        boolean observe(long gameTick, Vec3 teacherFeet, Vec3 horseFeet, boolean failedAttempt) {
            if (!finite(teacherFeet) || !finite(horseFeet)) { reset(); return false; }
            if (gameTick < lastTick) reset();
            if (gameTick == pausedTick) return false;
            boolean newArea = teacherOrigin == null || teacherOrigin.distanceToSqr(teacherFeet) > 4
                    || horseOrigin.distanceToSqr(horseFeet) > 4;
            if (newArea) {
                teacherOrigin = teacherFeet;
                horseOrigin = horseFeet;
                remaining = ATTEMPTS;
                sawFailure = false;
            }
            if (newArea || gameTick != lastTick) {
                lastTick = gameTick;
                if (remaining > 0) remaining--;
            }
            sawFailure |= failedAttempt;
            if (remaining != 0 || !sawFailure) return false;
            remaining = RETRY;
            return true;
        }

        /** Gaps consume nothing; a second callback cannot re-arm the tick that just paused. */
        void pause() { pausedTick = lastTick; }

        void reset() {
            lastTick = pausedTick = Long.MIN_VALUE;
            teacherOrigin = horseOrigin = null;
            remaining = ATTEMPTS;
            sawFailure = false;
        }
    }

    static final class Prepared {
        private final ServerLevel world;
        private final UUID trip;
        private final RoxyTutorEntity tutor;
        private final CaravaggioEntity horse;
        private final Vec3 fromTutor, fromHorse, toTutor, toHorse;
        private final long tick;
        @Nullable private final GraduationField.Site field;
        @Nullable private final BooleanSupplier selectedAndSafe;
        private boolean used;

        private Prepared(ServerLevel world, UUID trip, RoxyTutorEntity tutor, CaravaggioEntity horse,
                Vec3 toTutor, Vec3 toHorse, @Nullable GraduationField.Site field, @Nullable BooleanSupplier selectedAndSafe) {
            this.world = world;
            this.trip = trip;
            this.tutor = tutor;
            this.horse = horse;
            this.toTutor = toTutor;
            this.toHorse = toHorse;
            this.field = field;
            this.selectedAndSafe = selectedAndSafe;
            fromTutor = tutor.position();
            fromHorse = horse.position();
            tick = world.getGameTime();
        }

        Vec3 teacherFeet() { return toTutor; }
        Vec3 horseFeet() { return toHorse; }
    }

    /** The director supplies its current Site and a read-only check against that same selection and stage. */
    static @Nullable Prepared prepareField(ServerLevel world, UUID trip, RoxyTutorEntity tutor, CaravaggioEntity horse,
            GraduationField.Site selected, BooleanSupplier selectedAndSafe) {
        if (world == null || trip == null || tutor == null || horse == null || selected == null || selectedAndSafe == null
                || !world.getServer().isSameThread()) return null;
        var p = new Prepared(world, trip, tutor, horse, selected.tetherPose(), Vec3.atBottomCenterOf(selected.horse()),
                selected, selectedAndSafe);
        return valid(p) ? p : null;
    }

    /** Real standing surfaces chosen near this trip's original home anchor and registered pasture. */
    static @Nullable Prepared prepareReturn(ServerLevel world, UUID trip, RoxyTutorEntity tutor, CaravaggioEntity horse,
            Vec3 tutorHomeFeet, Vec3 pastureFeet) {
        if (world == null || trip == null || tutor == null || horse == null || !world.getServer().isSameThread()
                || !finite(tutorHomeFeet) || !finite(pastureFeet)) return null;
        var p = new Prepared(world, trip, tutor, horse, tutorHomeFeet, pastureFeet, null, null);
        return valid(p) ? p : null;
    }

    /** Single use on the preparation tick. The return ledger reconciles the actual objects even on a failed commit. */
    static boolean move(@Nullable Prepared p) {
        if (p == null || !p.world.getServer().isSameThread() || p.used) return false;
        p.used = true;
        if (p.tick != p.world.getGameTime() || !valid(p)) return false;
        boolean returning = p.field == null;
        if (!ExcursionTravel.prepareRescue(p.world,p.trip,returning,p.tutor,p.horse,p.toTutor,p.toHorse)) return false;
        boolean arrived = false;
        try {
            place(p.tutor,p.toTutor);
            if (!p.tutor.position().equals(p.toTutor) || !p.horse.position().equals(p.fromHorse)
                    || !identified(p) || !landings(p,false)) return false;
            place(p.horse,p.toHorse);
            arrived = identified(p) && p.tutor.position().distanceToSqr(p.toTutor) < 1e-8
                    && p.horse.position().distanceToSqr(p.toHorse) < 1e-8
                    && ExcursionFeet.standing(p.tutor) && ExcursionFeet.standing(p.horse) && landings(p,false);
            return arrived;
        } catch (RuntimeException failure) {
            JoblessReincarnation.LOGGER.error("Graduation pair rescue failed for trip {}",p.trip,failure);
            return false;
        } finally {
            try {
                if (!arrived) {
                    restore(p,p.horse,p.fromHorse,p.toHorse);
                    restore(p,p.tutor,p.fromTutor,p.toTutor);
                }
            } finally {
                ExcursionTravel.observeRescue(p.world,p.trip,arrived);
            }
        }
    }

    private static void place(Mob actor, Vec3 feet) {
        ExcursionFeet.stop(actor);
        actor.moveTo(feet);
        actor.setDeltaMovement(Vec3.ZERO);
        actor.resetFallDistance();
        actor.setOnGround(true);
        actor.hasImpulse = true;
    }

    private static void restore(Prepared p, Mob actor, Vec3 from, Vec3 movedTo) {
        // A mod may remove or independently move an actor while its section changes. Do not
        // replace it or override that move. The ledger retains any outstanding return obligation.
        var data = ExcursionTravelData.existing(p.world);
        if (data==null || !p.trip.equals(data.session) || !actor.getUUID().equals(actor==p.tutor ? data.teacher : data.horse)
                || !original(p.world,actor) || actor.getLeashData() != null && actor.getLeashHolder() != p.tutor
                || actor == p.horse && p.horse.leaderId() >= 0 && p.horse.leaderId() != p.tutor.getId()
                || actor.position().distanceToSqr(movedTo) >= 1e-8 || actor.position().equals(from)) return;
        var box = actor.getDimensions(actor.getPose()).makeBoundingBox(from);
        if (ready(p.world,box) && canStand(p.world,actor,from,box,null)) place(actor,from);
    }

    private static boolean valid(Prepared p) {
        if (!p.world.getServer().isSameThread() || p.world.dimension() != Level.OVERWORLD
                || !p.tutor.position().equals(p.fromTutor) || !p.horse.position().equals(p.fromHorse) || !identified(p)) return false;
        return landings(p,true);
    }

    private static boolean landings(Prepared p, boolean checkSelection) {
        var teacherBox = p.tutor.getDimensions(p.tutor.getPose()).makeBoundingBox(p.toTutor);
        var horseBox = p.horse.getDimensions(p.horse.getPose()).makeBoundingBox(p.toHorse);
        if (teacherBox.intersects(horseBox) || !ready(p.world,teacherBox) || !ready(p.world,horseBox)) return false;
        if (p.field != null) {
            if ((checkSelection && !p.selectedAndSafe.getAsBoolean()) || !GraduationField.safeMark(p.world,p.field.centre(),teacherBox)
                    || !GraduationField.safeMark(p.world,p.field.centre(),horseBox)) return false;
        } else if (!returnMark(p.world,p.tutor,p.toTutor,teacherBox) || !returnMark(p.world,p.horse,p.toHorse,horseBox)) return false;
        return canStand(p.world,p.tutor,p.toTutor,teacherBox,p.horse) && canStand(p.world,p.horse,p.toHorse,horseBox,p.tutor);
    }

    private static boolean identified(Prepared p) {
        var data = ExcursionTravelData.existing(p.world);
        if (data == null || !data.readable() || !p.trip.equals(data.session) || data.teacherLost || data.tripHorseLost
                || !p.tutor.getUUID().equals(data.teacher) || !p.horse.getUUID().equals(data.horse)) return false;
        boolean outbound = p.field != null;
        return ExcursionTravel.protectsOutboundCrops(p.world,p.tutor) == outbound
                && ExcursionTravel.protectsOutboundCrops(p.world,p.horse) == outbound
                && original(p.world,p.tutor) && original(p.world,p.horse) && p.tutor.getLeashData() == null
                && (p.horse.getLeashData() == null || p.horse.getLeashHolder() == p.tutor)
                && (p.horse.leaderId() < 0 || p.horse.leaderId() == p.tutor.getId());
    }

    private static boolean original(ServerLevel world, Mob actor) {
        return actor.level() == world && actor.isAlive() && !actor.isRemoved() && !actor.isNoAi()
                && !actor.isPassenger() && !actor.isVehicle() && world.getEntity(actor.getUUID()) == actor
                && ready(world,actor.getBoundingBox());
    }

    /** The return search can try the next home or grass cell after a rejected candidate. */
    static boolean safeReturnFoot(ServerLevel world, Mob actor, Vec3 feet) {
        if (world == null || actor == null || !world.getServer().isSameThread() || world.dimension() != Level.OVERWORLD || !finite(feet)
                || !original(world,actor) || ExcursionTravel.protectsOutboundCrops(world,actor)) return false;
        var data=ExcursionTravelData.existing(world);
        if (data==null || !data.readable() || data.session==null || data.teacherLost || data.tripHorseLost) return false;
        UUID other;
        if (actor instanceof RoxyTutorEntity && actor.getUUID().equals(data.teacher)) other=data.horse;
        else if (actor instanceof CaravaggioEntity && actor.getUUID().equals(data.horse)) other=data.teacher;
        else return false;
        var box=actor.getDimensions(actor.getPose()).makeBoundingBox(feet);
        return ready(world,box) && returnMark(world,actor,feet,box)
                && canStand(world,actor,feet,box,other==null ? null : world.getEntity(other));
    }

    /** Reanchoring the original tutor is authoritative. A cold but valid new anchor remains her home. */
    static @Nullable BlockPos returnHome(ServerLevel world, ExcursionTravelData data, @Nullable RoxyTutorEntity tutor) {
        if (data == null) return null;
        if (tutor != null && tutor.level() == world && tutor.getUUID().equals(data.teacher)) {
            var anchor = tutor.getTutorAnchor();
            if (anchor != null && anchor.dimension().equals(world.dimension()) && !world.isOutsideBuildHeight(anchor.pos())
                    && world.getWorldBorder().isWithinBounds(anchor.pos())) return anchor.pos();
        }
        return data.home != null && !world.isOutsideBuildHeight(data.home) && world.getWorldBorder().isWithinBounds(data.home)
                ? data.home : null;
    }

    private static boolean returnMark(ServerLevel world, Mob actor, Vec3 feet, AABB box) {
        var data = ExcursionTravelData.existing(world);
        if (data == null || data.pasture == null) return false;
        boolean teacher=actor instanceof RoxyTutorEntity;
        BlockPos home = null;
        if (actor instanceof RoxyTutorEntity tutor) {
            var anchor=tutor.getTutorAnchor();
            home = returnHome(world,data,tutor);
            if (home == null || Math.abs(feet.y-home.getY()) > 1.45) return false;
            if (anchor != null && anchor.dimension().equals(world.dimension()) && home.equals(anchor.pos())) {
                if (!tutor.insideHome(feet)) return false;
            } else if (Vec3.atBottomCenterOf(home).distanceToSqr(feet) > RoxyTutorEntity.HOME_RADIUS * RoxyTutorEntity.HOME_RADIUS
                    || tutor.graduationJourney() != null && !tutor.graduationJourney().permitsHome(BlockPos.containing(feet))) return false;
        } else if (!(actor instanceof CaravaggioEntity)
                || Math.hypot(feet.x-data.pasture.getX()-.5,feet.z-data.pasture.getZ()-.5)>2.5
                || Math.abs(feet.y-data.pasture.getY())>1.45 || feet.y!=Math.floor(feet.y)
                || !world.getBlockState(BlockPos.containing(feet).below()).is(Blocks.GRASS_BLOCK)) return false;
        var plan = GraduationJourney.villagePlan(world);
        if (plan == null || !plan.id.equals(data.village)) return false;
        var layout = BuenaVillageLayout.load(world.getServer().getResourceManager(),world.getStructureManager(),plan.layoutVersion);
        if (touches(layout.mud,plan.originX,plan.originZ,box)) return false;
        for (var part : layout.parts) {
            if (part.kind() == BuenaVillageLayout.Kind.TREE || !plan.hasPart(part.key())) continue;
            var plot = part.rect();
            if (touches(plot,plan.originX,plan.originZ,box) && (!teacher || part.kind() != BuenaVillageLayout.Kind.BUILDING
                    || !plot.contains(home.getX()-plan.originX,home.getZ()-plan.originZ))) return false;
        }
        return true;
    }

    private static boolean touches(BuenaVillageLayout.Rect rect, int originX, int originZ, AABB box) {
        return box.minX < originX+rect.x1()+1 && box.maxX > originX+rect.x0()
                && box.minZ < originZ+rect.z1()+1 && box.maxZ > originZ+rect.z0();
    }

    private static boolean canStand(ServerLevel world, Mob actor, Vec3 feet, AABB box, @Nullable Entity companion) {
        var nominal = new Vec3(feet.x,Math.floor(feet.y+.5),feet.z);
        var surface = ExcursionFeet.surface(world,actor,nominal);
        if (surface == null || surface.distanceToSqr(feet) > 1e-8 || !GraduationField.clearBody(world,box)
                || !ExcursionFeet.cropFreeTravel(world,box,Vec3.ZERO)) return false;
        int groundY = (int)Math.floor(feet.y-1e-6);
        for (int x=(int)Math.floor(box.minX); x<=(int)Math.floor(Math.nextDown(box.maxX)); x++)
            for (int z=(int)Math.floor(box.minZ); z<=(int)Math.floor(Math.nextDown(box.maxZ)); z++) {
                double fx = (Math.max(box.minX,x)+Math.min(box.maxX,x+1))*.5-x;
                double fz = (Math.max(box.minZ,z)+Math.min(box.maxZ,z+1))*.5-z;
                boolean supported = false;
                for (int y=groundY; y>=groundY-1; y--) {
                    var at = new BlockPos(x,y,z);
                    if (world.isOutsideBuildHeight(at)) return false;
                    var block = world.getBlockState(at);
                    if (hazard(block) || block.is(Blocks.FARMLAND)) return false;
                    double top = block.getCollisionShape(world,at).max(Direction.Axis.Y,fx,fz);
                    if (top >= .5 && top <= 1 && y+top >= feet.y-1-1e-6) { supported=true; break; }
                }
                if (!supported) return false;
                for (int y=groundY+1; y<=(int)Math.floor(Math.nextDown(box.maxY)); y++)
                    if (hazard(world.getBlockState(new BlockPos(x,y,z)))) return false;
            }
        return world.getEntities((Entity)null,box,e -> e != actor && e != companion
                && (occupant(e) || !e.isSpectator() && actor.canCollideWith(e))).isEmpty();
    }

    private static boolean hazard(BlockState b) {
        return !b.getFluidState().isEmpty() || b.is(BlockTags.FIRE) || b.is(BlockTags.CROPS)
                || b.is(Blocks.MAGMA_BLOCK) || b.is(Blocks.CACTUS) || b.is(Blocks.CAMPFIRE) || b.is(Blocks.SOUL_CAMPFIRE)
                || b.is(Blocks.POWDER_SNOW) || b.is(Blocks.SWEET_BERRY_BUSH) || b.is(Blocks.WITHER_ROSE)
                || b.is(Blocks.COBWEB) || b.is(Blocks.POINTED_DRIPSTONE) || b.is(Blocks.NETHER_PORTAL)
                || b.is(Blocks.END_PORTAL) || b.is(Blocks.END_GATEWAY);
    }

    private static boolean occupant(Entity actor) {
        return !actor.isRemoved() && !actor.isSpectator() && (actor.blocksBuilding || actor instanceof LivingEntity || actor.canBeCollidedWith());
    }

    private static boolean ready(ServerLevel world, AABB box) {
        if (!NpcLoadedChunks.ready(world,box) || !world.getWorldBorder().isWithinBounds(box)
                || world.isOutsideBuildHeight((int)Math.floor(box.minY)-1)
                || world.isOutsideBuildHeight((int)Math.floor(Math.nextDown(box.maxY)))) return false;
        int firstX=(int)Math.floor(box.minX)>>4, lastX=(int)Math.floor(Math.nextDown(box.maxX))>>4;
        int firstZ=(int)Math.floor(box.minZ)>>4, lastZ=(int)Math.floor(Math.nextDown(box.maxZ))>>4;
        int y=(int)Math.floor(box.minY);
        for (int x=firstX;x<=lastX;x++) for (int z=firstZ;z<=lastZ;z++)
            if (!world.isPositionEntityTicking(new BlockPos(x<<4,y,z<<4))
                    || !world.areEntitiesLoaded(ChunkPos.asLong(x,z))) return false;
        return true;
    }

    private static boolean finite(Vec3 p) {
        return p != null && Double.isFinite(p.x) && Double.isFinite(p.y) && Double.isFinite(p.z);
    }

    private GraduationPairRescue() {}
}
