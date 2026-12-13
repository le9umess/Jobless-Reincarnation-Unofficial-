package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Physical ownership of the single teacher and horse. Only the outbound scene has a live director;
 * without it, the durable ledger means return the actors to the village. All mutations run on the server thread. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class ExcursionTravel {
    public enum Motion { MOVING, WAITING, ARRIVED, BLOCKED }
    enum RendezvousResult { NONE, REJOINED, UNABLE }
    private static final int RETURNS_AT_ONE_HORSE_STOP = 2;
    private static final double HORSE_PROGRESS_SQR = 4;
    private static final int RETURN_LIMIT = 12_000;
    private static final String RETURN_STAMP = "JR_GraduationAssistedHome", TRIP_STAMP = "JR_GraduationActualTrip";
    private static final int[] PASTURE_X = {85, 91, 84, 92}, PASTURE_Z = {174, 175, 173, 172};
    private static final int ENDPOINT_LEAD = 400, PROBE_INTERVAL = 6_000, PROBE_WINDOW = 120;
    private static final Map<ServerLevel, Trip> RUNTIME = new WeakHashMap<>();
    private static final Map<ServerLevel, ExcursionReturnTickets> STRAY = new WeakHashMap<>();
    private record ShelterStep(Vec3 tutor, Vec3 horse) {}
    private static final class Trip {
        final ExcursionTravelData data;
        final UUID id;
        final ExcursionWalker teacherWalk = new ExcursionWalker(), horseWalk = new ExcursionWalker();
        final ExcursionReturnTickets tickets;
        final GraduationPairRescue.Stall returnStall = new GraduationPairRescue.Stall();
        boolean returnWalkAttempt, returnWalkFailed, walkingIntoYard;
        long retryArrivalMailAt = Long.MIN_VALUE;
        @Nullable ExcursionTravelData.RescueBreak activeRescue, priorRescue;
        boolean rescuingHome, shelterShiftInFlight;
        boolean live, led, tied, waitHorse, positioned, homeHandedOff, rejoinTrail = true;
        boolean settlingForTree;
        @Nullable BlockPos pickupHorseCell, pickupMark;
        final Set<BlockPos> failedPickupMarks = new HashSet<>();
        BlockPos teacherTarget, horseTarget;
        BlockPos teacherVillageMark, horseVillageMark;
        BlockPos followerTarget;
        SharedWaypoint sharedWaypoint;
        TutorRendezvous tutorRendezvous;
        RendezvousNotice rendezvousNotice;
        final List<HorseStop> rendezvousStops = new ArrayList<>();
        @Nullable ExcursionPastureExit pastureExit;
        Vec3 followFrom;
        long followChecked;
        long followMissingTick = Long.MIN_VALUE, lastOutboundTick = Long.MIN_VALUE;
        int missingFollowTicks;
        boolean lastOutboundBlocked;
        long regroupedUntil;
        BlockPos returnMeeting;
        long nextMeetingCheck;
        int pastureRetry, naturalAttemptTicks;
        int lastPastureTick = Integer.MIN_VALUE, stillAtPasture;
        long probeUntil = Long.MIN_VALUE;
        boolean probeLeased;
        @Nullable RoxyTutorEntity teacherHeldForProbe;
        @Nullable ExcursionShelterWalk shelter;
        @Nullable ShelterStep pausedShelterStep;
        @Nullable MeadowVillageGround villageWalk;
        Trip(ExcursionTravelData data) {
            this.data = data;
            id = data.session;
            tickets = new ExcursionReturnTickets(id);
        }
    }

    private static @Nullable Trip trip(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD) return null;
        var data = ExcursionTravelData.existing(level);
        if (data != null && data.session == null && data.completedRescue != null && data.lastCompletionLookupTick != level.getGameTime()) {
            data.lastCompletionLookupTick = level.getGameTime();
            reconcileCompletedReturn(level,data);
        }
        var current = RUNTIME.get(level);
        if (current != null && (current.data != data || !current.id.equals(data.session))) {
            closeProbe(level,current);
            RUNTIME.remove(level);
            current = null;
        }
        if (current == null && data != null && data.session != null) {
            current = new Trip(data);
            RUNTIME.put(level, current);
        }
        return current;
    }
    public static boolean busy(ServerLevel level) { return trip(level) != null; }
    public static boolean returning(ServerLevel level) { var t = trip(level); return t != null && !t.live; }

    // Diary snapshots must leave trip recovery and chunk tickets to the travel director.
    static boolean observesBusy(ServerLevel level) {
        return recordedTrip(level) != null;
    }

    static boolean observesReturning(ServerLevel level) {
        var data = recordedTrip(level);
        return data != null && !hasLiveTrip(level, data);
    }

    static boolean observesLiveSession(ServerLevel level, UUID session) {
        var data = recordedTrip(level);
        return data != null && session.equals(data.session) && hasLiveTrip(level, data);
    }

    private static @Nullable ExcursionTravelData recordedTrip(ServerLevel level) {
        var data = level.dimension() == Level.OVERWORLD ? ExcursionTravelData.existing(level) : null;
        return data != null && data.session != null ? data : null;
    }

    private static boolean hasLiveTrip(ServerLevel level, ExcursionTravelData data) {
        var current = RUNTIME.get(level);
        return current != null && current.data == data && current.id.equals(data.session) && current.live;
    }

    /** Consult only the live director. Other pasture horses and persisted return walks keep their own rules. */
    static boolean protectsOutboundCrops(ServerLevel level, Mob actor) {
        Trip s = RUNTIME.get(level);
        if (s == null || !s.live || actor.level() != level) return false;
        return actor instanceof RoxyTutorEntity && !s.data.teacherLost && actor.getUUID().equals(s.data.teacher)
                || actor instanceof CaravaggioEntity && !s.data.tripHorseLost && actor.getUUID().equals(s.data.horse);
    }

    static @Nullable MeadowVillageGround villageWalk(ServerLevel level) {
        Trip s=RUNTIME.get(level);
        return s!=null && s.live && s.led ? s.villageWalk : null;
    }

    static boolean canWalkPrefix(ServerLevel world,BlockPos target) {
        Trip s=RUNTIME.get(world);
        if (s==null || !s.live || !s.led || s.tied || s.data.teacherLost || s.data.tripHorseLost) return false;
        return world.getEntity(s.data.teacher) instanceof RoxyTutorEntity tutor
                && world.getEntity(s.data.horse) instanceof CaravaggioEntity horse
                && ExcursionWalker.canReachFootstep(tutor,target) && ExcursionWalker.canReachFootstep(horse,target);
    }
    static boolean probingReturn(ServerLevel world) {
        var s = RUNTIME.get(world);
        return s != null && s.probeUntil != Long.MIN_VALUE;
    }
    public static @Nullable UUID sessionId(ServerLevel level) { var t = trip(level); return t == null ? null : t.id; }

    /** Only the forward request that received BLOCKED may consume this trip's physical reunion result. */
    static RendezvousResult takeRendezvousResult(ServerLevel world, UUID session, BlockPos oldWaypoint) {
        Trip s = trip(world);
        if (!active(s, session) || s.rendezvousNotice == null || !s.rendezvousNotice.waypoint.equals(oldWaypoint))
            return RendezvousResult.NONE;
        RendezvousResult result = s.rendezvousNotice.result;
        s.rendezvousNotice.result = RendezvousResult.NONE;
        return result;
    }
    public static boolean leadingOnReturn(ServerLevel level) {
        var s = trip(level);
        if (s == null || s.live || s.data.horseHome) return false;
        var h = horse(level);
        if (h == null || h.leaderId() < 0) return false;
        var t = teacher(level);
        return ExcursionReturnPace.withinLead(leadDistanceSquared(level,s,t,h)) && h.leaderId() == t.getId();
    }
    public static boolean isWaitingForHorse(ServerLevel level, UUID id) {
        var t = trip(level); return active(t,id) && t.waitHorse;
    }
    private static boolean active(@Nullable Trip t, UUID id) { return t != null && t.live && t.id.equals(id); }

    static boolean finishingHome(RoxyTutorEntity teacher) {
        if (!(teacher.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return false;
        var data = ExcursionTravelData.existing(level);
        return data != null && data.session != null && data.horseHome && teacher.getUUID().equals(data.teacher);
    }
    static boolean owesTeacherReturn(RoxyTutorEntity teacher) {
        if (!(teacher.level() instanceof ServerLevel level)) return false;
        var data = ExcursionTravelData.existing(level);
        return data != null && data.session != null && teacher.getUUID().equals(data.teacher);
    }
    private static @Nullable ExcursionTravelData horseTrip(CaravaggioEntity horse) {
        if (!(horse.level() instanceof ServerLevel level)) return null;
        var data = ExcursionTravelData.existing(level);
        return data != null && data.session != null && horse.getUUID().equals(data.horse)
                && (!data.horseHome || data.horseStep == 0) && !data.tripHorseLost ? data : null;
    }
    static boolean ownsHorseRoute(CaravaggioEntity horse) {
        return horseTrip(horse) != null;
    }
    static boolean controlsHorse(CaravaggioEntity horse) {
        var data = horseTrip(horse);
        return data != null && data.rest == 0;
    }
    private static @Nullable Entity find(ServerLevel overworld, @Nullable UUID id, @Nullable GlobalPos last) {
        if (id == null) return null;
        var level = last == null ? overworld : overworld.getServer().getLevel(last.dimension());
        Entity indexed = level == null ? null : level.getEntity(id);
        if (indexed != null && indexed.isAlive() && !indexed.isRemoved()) return indexed;
        for (ServerLevel other : overworld.getServer().getAllLevels()) {
            if (other == level) continue;
            Entity e = other.getEntity(id);
            if (e != null && e.isAlive() && !e.isRemoved()) return e;
        }
        return null;
    }
    public static @Nullable CaravaggioEntity horse(ServerLevel level) {
        var d = ExcursionTravelData.existing(level);
        return d != null && find(level.getServer().overworld(), d.horse, d.horseLast) instanceof CaravaggioEntity h ? h : null;
    }
    public static @Nullable RoxyTutorEntity teacher(ServerLevel level) {
        var d = ExcursionTravelData.existing(level);
        return d != null && find(level.getServer().overworld(), d.teacher, d.teacherLast) instanceof RoxyTutorEntity t ? t : null;
    }
    public static @Nullable CaravaggioEntity availableHorse(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD || busy(level)) return null;
        maintainHorse(level);
        var d = ExcursionTravelData.existing(level);
        var h = horse(level);
        var plan = GraduationJourney.villagePlan(level);
        return h != null && plan != null && plan.id.equals(d.village) && h.level() == level && d.pasture != null && ExcursionFeet.ticking(h) && h.onGround()
                && h.position().distanceToSqr(Vec3.atBottomCenterOf(d.pasture)) < 36 ? h : null;
    }
    private static void maintainHorse(ServerLevel level) {
        var d = ExcursionTravelData.existing(level);
        if (d != null && (!d.readable() || d.horse != null)) return;
        BuenaVillagePlan plan = GraduationJourney.villagePlan(level);
        if (plan == null) return;
        var village = BuenaVillageData.get(level);
        if (!GraduationJourney.plannedTutorId(plan).equals(village.residents().get("roxy_tutor"))) return;
        if (d != null && d.village != null && !plan.id.equals(d.village)) return;
        long day = Math.floorDiv(level.getDayTime(), 24_000);
        if (d != null && d.respawnDay != Long.MAX_VALUE && (day < d.respawnDay || Math.floorMod(level.getDayTime(),24_000) >= 3000)) return;
        BlockPos gate = new BlockPos(plan.originX + 88, plan.height(88,175)+1, plan.originZ + 175);
        if (!level.isPositionEntityTicking(gate)) return;
        CaravaggioEntity h = ModContent.CARAVAGGIO.get().create(level);
        if (h == null) return;
        BlockPos site = d == null ? null : d.pasture;
        if (site == null || !grazingGround(level, h, site)) {
            site = findPasture(level, h, plan);
        }
        if (site == null) return;
        if (d == null) d = ExcursionTravelData.get(level);
        UUID id = d.respawnDay == Long.MAX_VALUE ? plan.residentUuid("caravaggio")
                : UUID.nameUUIDFromBytes((plan.id + "/caravaggio/" + d.respawnDay).getBytes(StandardCharsets.UTF_8));
        Entity recovered = find(level,id,GlobalPos.of(level.dimension(),site));
        if (recovered != null && !(recovered instanceof CaravaggioEntity)) return;
        if (recovered instanceof CaravaggioEntity alreadyThere) h = alreadyThere;
        else {
            h.setUUID(id);
            h.pasture(site);
            h.moveTo(Vec3.atBottomCenterOf(site));
            h.setOnGround(true);
            if (!level.addFreshEntity(h)) return;
        }
        h.pasture(site);
        d.village = plan.id;
        d.pasture = site;
        d.horse = id;
        d.horseLast = GlobalPos.of(h.level().dimension(), ExcursionFeet.feet(h));
        d.respawnDay = Long.MAX_VALUE;
        d.setDirty();
    }
    private static @Nullable BlockPos findPasture(ServerLevel level, CaravaggioEntity horse, BuenaVillagePlan plan) {
        BlockPos fallback = null;
        for (int z : PASTURE_Z) {
            for (int x : PASTURE_X) {
                var planned = new BlockPos(plan.originX + x, plan.height(x, z) + 1, plan.originZ + z);
                if (grazingGround(level, horse, planned)) return planned;
                if (fallback == null && level.isPositionEntityTicking(planned)) {
                    fallback = measuredPasture(level, horse, planned);
                }
            }
        }
        return fallback;
    }

    /** On a graded slope the actual grass can lie just above or below the village plan. */
    private static @Nullable BlockPos measuredPasture(ServerLevel level, CaravaggioEntity horse, BlockPos planned) {
        BlockPos feet = GraduationField.surface(level, planned.getX(), planned.getZ());
        if (feet == null || feet.equals(planned) || Math.abs(feet.getY() - planned.getY()) > 2
                || !grazingGround(level, horse, feet)) return null;
        AABB body = horse.getDimensions(horse.getPose()).makeBoundingBox(Vec3.atBottomCenterOf(feet));
        int floorY = feet.getY() - 1;
        BlockPos first = BlockPos.containing(body.minX, floorY, body.minZ);
        BlockPos last = BlockPos.containing(Math.nextDown(body.maxX), floorY, Math.nextDown(body.maxZ));
        for (BlockPos underHoof : BlockPos.betweenClosed(first, last)) {
            if (!GraduationField.soil(level.getBlockState(underHoof))) return null;
        }
        return feet;
    }

    private static boolean grazingGround(ServerLevel level, CaravaggioEntity h, BlockPos point) {
        return level.isPositionEntityTicking(point) && ExcursionFeet.safe(h,point)
                && level.getBlockState(point.below()).is(Blocks.GRASS_BLOCK)
                && level.canSeeSky(point) && level.noCollision(h,h.getDimensions(h.getPose()).makeBoundingBox(Vec3.atBottomCenterOf(point)));
    }

    public static boolean begin(ServerLevel level, UUID id, RoxyTutorEntity t, CaravaggioEntity h) {
        if (h == null || !GraduationJourney.isVillageTutor(t) || t.level() != level || t.getTutorAnchor() == null
                || availableHorse(level) != h || !atDepartureGate(level,t) || !t.leaveExcursionVehicle() || !ExcursionFeet.ticking(t)
                || !ExcursionFeet.standing(h) || !ExcursionFeet.standing(t)) return false;
        var d = ExcursionTravelData.get(level);
        d.session = id;
        d.teacher = t.getUUID();
        d.home = t.getTutorAnchor().pos();
        d.yardRoad.addAll(t.graduationJourney().realVillageFootsteps());
        sample(d,t,h);
        if (d.trail.isEmpty()) d.trail.add(new ExcursionTravelData.Step(ExcursionFeet.feet(t),ExcursionFeet.feet(h)));
        var trip = new Trip(d);
        trip.live = true;
        var plan=GraduationJourney.villagePlan(level);
        if (plan!=null) trip.villageWalk=new MeadowVillageGround(plan,
                BuenaVillageLayout.load(level.getServer().getResourceManager(),level.getStructureManager(),plan.layoutVersion));
        closeStray(level);
        RUNTIME.put(level,trip);
        t.claimExcursionMovement();
        ExcursionFeet.stop(h);
        h.setEating(false);
        d.setDirty();
        return true;
    }
    private static boolean atDepartureGate(ServerLevel world, RoxyTutorEntity teacher) {
        if (!teacher.isPassenger()) return GraduationJourney.atGate(teacher);
        // Verify the actual gate before moving a boarded tutor to a neighbouring safe tile.
        var plan = GraduationJourney.villagePlan(world);
        var gate = plan == null ? null : GraduationJourney.gateFeet(teacher,plan);
        var vehicle = teacher.getVehicle();
        return gate != null && vehicle != null && vehicle.level() == world && teacher.getNavigation().isDone()
                && teacher.getBlockX() == BlockPos.containing(gate).getX()
                && teacher.getBlockZ() == BlockPos.containing(gate).getZ()
                && vehicle.position().distanceToSqr(gate) <= 2.25
                && Math.abs(teacher.getY() - gate.y) <= 2;
    }
    static boolean bindStudent(ServerLevel world, UUID id, UUID student) {
        var trip = trip(world);
        if (!active(trip, id) || student == null || trip.data.student != null && !trip.data.student.equals(student)) return false;
        trip.data.student = student;
        if (trip.data.completedRescue != null && !trip.data.completedRescue.trip().equals(id)) trip.data.completedRescue = null;
        var tutor = world.getEntity(trip.data.teacher);
        var horse = world.getEntity(trip.data.horse);
        if (tutor instanceof RoxyTutorEntity) tutor.getPersistentData().putUUID(TRIP_STAMP,id);
        if (horse instanceof CaravaggioEntity) horse.getPersistentData().putUUID(TRIP_STAMP,id);
        trip.data.setDirty();
        return true;
    }

    /** Called by the pair mover after preflight and before either original actor changes position. */
    static boolean prepareRescue(ServerLevel world, UUID id, boolean returning, RoxyTutorEntity tutor, CaravaggioEntity horse,
                                 Vec3 teacherFeet, Vec3 horseFeet) {
        Trip s = trip(world);
        if (s == null || !s.id.equals(id) || s.live == returning || tutor == null || horse == null
                || tutor != teacher(world) || horse != horse(world) || tutor.level() != world || horse.level() != world
                || s.data.teacherLost || s.data.tripHorseLost || !validRecordedFoot(world,teacherFeet) || !validRecordedFoot(world,horseFeet)) return false;
        var d = s.data;
        if (returning && !naturallyHotHomes(world, teacherFeet, horseFeet)) return false;
        var previous = returning ? d.returnBreak : d.outboundBreak;
        if (s.activeRescue != null || s.shelterShiftInFlight || returning && d.returnAssisted
                || !returning && (previous != null || d.shelterHorseBreak != null)
                || tutor.position().equals(teacherFeet) && horse.position().equals(horseFeet)) return false;
        var intent = new ExcursionTravelData.RescueBreak(tutor.position(), horse.position(), teacherFeet, horseFeet);
        int oldLandings = d.previousReturnLandings.size();
        if (returning) {
            if (previous != null && (!previous.teacherTo().equals(teacherFeet) || !previous.horseTo().equals(horseFeet)))
                d.rememberReturnLanding(previous);
            d.returnBreak = previous == null ? intent : new ExcursionTravelData.RescueBreak(
                    previous.teacherFrom(), previous.horseFrom(), teacherFeet, horseFeet);
        } else d.outboundBreak = intent;
        d.teacherLast = GlobalPos.of(world.dimension(), ExcursionFeet.feet(tutor));
        d.horseLast = GlobalPos.of(world.dimension(), ExcursionFeet.feet(horse));
        if (d.checkpoint(world)) {
            s.activeRescue = intent;
            s.priorRescue = previous;
            s.rescuingHome = returning;
            return true;
        }
        if (returning) d.returnBreak = previous; else d.outboundBreak = previous;
        d.previousReturnLandings.subList(oldLandings,d.previousReturnLandings.size()).clear();
        d.setDirty();
        return false;
    }

    /** A partially moved pair remains one return obligation, with both possible saved sections per original UUID. */
    static void observeRescue(ServerLevel world, UUID id) { observeRescue(world, id, false); }

    static void observeRescue(ServerLevel world, UUID id, boolean arrived) {
        Trip s = trip(world);
        if (s == null || !s.id.equals(id)) return;
        var d = s.data;
        var tutor = teacher(world);
        var horse = horse(world);
        if (tutor != null) d.teacherLast = GlobalPos.of(tutor.level().dimension(), ExcursionFeet.feet(tutor));
        if (horse != null) d.horseLast = GlobalPos.of(horse.level().dimension(), ExcursionFeet.feet(horse));
        var jump = s.activeRescue;
        if (jump != null && tutor != null && horse != null) {
            if (arrived && s.rescuingHome && tutor.position().distanceToSqr(jump.teacherTo()) < 1e-8
                    && horse.position().distanceToSqr(jump.horseTo()) < 1e-8) d.returnAssisted = true;
            else if (tutor.position().equals(jump.teacherFrom()) && horse.position().equals(jump.horseFrom())) {
                if (s.rescuingHome) d.returnBreak = s.priorRescue; else d.outboundBreak = s.priorRescue;
            }
        }
        s.activeRescue = s.priorRescue = null;
        d.setDirty();
        if (jump != null) d.checkpoint(world);
    }

    private static boolean validRecordedFoot(ServerLevel world, @Nullable Vec3 p) {
        return p != null && Double.isFinite(p.x) && Double.isFinite(p.y) && Double.isFinite(p.z)
                && !world.isOutsideBuildHeight(BlockPos.containing(p)) && world.getWorldBorder().isWithinBounds(BlockPos.containing(p));
    }

    static boolean prepareShelterHorseShift(ServerLevel world, UUID id, CaravaggioEntity horse, Vec3 target) {
        Trip s = trip(world);
        if (!active(s,id) || s.activeRescue != null || s.shelterShiftInFlight || s.data.shelterHorseBreak != null
                || s.data.tripHorseLost || horse == null || horse != horse(world) || horse.level() != world
                || !originalForFallback(horse,s.data.horse) || !validRecordedFoot(world,target) || horse.position().equals(target)) return false;
        s.data.shelterHorseBreak = new ExcursionTravelData.HorseBreak(horse.position(), target);
        s.data.horseLast = GlobalPos.of(world.dimension(), ExcursionFeet.feet(horse));
        if (s.data.checkpoint(world)) { s.shelterShiftInFlight = true; return true; }
        s.data.shelterHorseBreak = null;
        s.data.setDirty();
        return false;
    }

    static void observeShelterHorseShift(ServerLevel world, UUID id, boolean arrived) {
        Trip s = trip(world);
        if (s == null || !s.id.equals(id) || !s.shelterShiftInFlight) return;
        s.shelterShiftInFlight = false;
        var h = horse(world);
        var d = s.data;
        if (h != null) {
            d.horseLast = GlobalPos.of(h.level().dimension(), ExcursionFeet.feet(h));
            if (!arrived && h.position().equals(d.shelterHorseBreak.from())) d.shelterHorseBreak = null;
        }
        d.setDirty();
        d.checkpoint(world);
    }

    private static void sample(ExcursionTravelData d, @Nullable RoxyTutorEntity t, @Nullable CaravaggioEntity h) {
        if (t != null) d.teacherLast = GlobalPos.of(t.level().dimension(), ExcursionFeet.feet(t));
        if (h != null) d.horseLast = GlobalPos.of(h.level().dimension(), ExcursionFeet.feet(h));
        // After an assisted crossing these feet are evidence of the landing, never a walked link to the far bank.
        if (d.outboundBreak == null && d.returnBreak == null && d.shelterHorseBreak == null && t != null && h != null && t.level() == h.level()
                && t.level().dimension() == Level.OVERWORLD && ExcursionFeet.standing(t) && ExcursionFeet.standing(h)) {
            var next = new ExcursionTravelData.Step(ExcursionFeet.feet(t),ExcursionFeet.feet(h));
            if (d.trail.size() < 768 && (d.trail.isEmpty() || d.trail.getLast().teacher().distSqr(next.teacher()) >= 4
                    || d.trail.getLast().horse().distSqr(next.horse()) >= 4)) d.trail.add(next);
        }
        d.setDirty();
    }
    public static Motion pickup(ServerLevel level, UUID id) {
        var s = trip(level);
        if (!active(s,id)) return Motion.BLOCKED;
        var t = teacher(level); var h = horse(level);
        if (!ready(s,level,t,h)) return unavailable(s);
        if (s.led) return Motion.ARRIVED;
        h.setEating(false);
        ExcursionFeet.stop(h);
        BlockPos horseCell = ExcursionFeet.feet(h);
        if (!horseCell.equals(s.pickupHorseCell)) {
            s.pickupHorseCell = horseCell;
            s.pickupMark = null;
            s.failedPickupMarks.clear();
        }
        if (s.pickupMark == null) {
            s.pickupMark = adjacent(t, horseCell, s.failedPickupMarks);
            if (s.pickupMark == null) {
                return NpcLoadedChunks.ready(level, h.getBoundingBox().inflate(3, 0, 3))
                        ? Motion.BLOCKED : Motion.WAITING;
            }
        }
        Motion motion = s.teacherWalk.move(t, s.pickupMark, null);
        if (motion == Motion.ARRIVED && t.distanceToSqr(h) <= 12.25 && t.hasLineOfSight(h) && h.onGround()) {
            s.led = true;
            h.leader(t);
            s.pastureExit = ExcursionPastureExit.atPickup(h, s.data.pasture, s.villageWalk);
            sample(s.data,t,h);
            s.teacherWalk.reset();
            return Motion.ARRIVED;
        }
        if (motion != Motion.BLOCKED && motion != Motion.ARRIVED) return motion;
        // A standable road shoulder can still be unreachable from this side of the horse.
        s.failedPickupMarks.add(s.pickupMark);
        s.pickupMark = null;
        s.teacherWalk.reset();
        return s.failedPickupMarks.size() >= SIDES.length ? Motion.BLOCKED : Motion.MOVING;
    }
    private static @Nullable BlockPos adjacent(RoxyTutorEntity t, BlockPos horseCell, Set<BlockPos> attempted) {
        BlockPos best = null;
        double score = Double.POSITIVE_INFINITY;
        for (int[] offset : SIDES) {
            BlockPos pos = ExcursionWalker.floor(t, horseCell.offset(offset[0], 0, offset[1]));
            if (pos == null || attempted.contains(pos)) continue;
            double distance = t.position().distanceToSqr(Vec3.atBottomCenterOf(pos));
            if (distance < score) { best = pos; score = distance; }
        }
        return best;
    }
    private static final int[][] SIDES = {{2,0},{-2,0},{0,2},{0,-2},{1,1},{-1,1},{1,-1},{-1,-1}};
    private static boolean ready(Trip s,ServerLevel world,@Nullable RoxyTutorEntity t,@Nullable CaravaggioEntity h) {
        if (s.data.teacherLost || s.data.tripHorseLost || t == null || h == null || t.level() != world || h.level() != world
                || !ExcursionFeet.ticking(t) || !ExcursionFeet.ticking(h)) {
            if (t != null) ExcursionFeet.stop(t);
            if (h != null) { ExcursionFeet.stop(h); h.leader(null); }
            return false;
        }
        t.claimExcursionMovement();
        h.setEating(false);
        return true;
    }
    private static Motion unavailable(Trip s) { return s.data.teacherLost || s.data.tripHorseLost || s.data.horse == null ? Motion.BLOCKED : Motion.WAITING; }

    public static Motion walk(ServerLevel level, UUID id, BlockPos teacherFeet, BlockPos horseFeet) {
        return outward(level,id,teacherFeet,horseFeet);
    }

    /** A walk can stop a block short. Before an oak is planted, put both bodies on their surveyed marks. */
    static Motion walkToPlantingMarks(ServerLevel level, UUID id, GraduationField.Site site) {
        Trip s = trip(level);
        if (!active(s,id) || !s.led || s.tied || !site.plant()) return Motion.BLOCKED;
        if (!s.settlingForTree || !site.approach().equals(s.teacherTarget) || !site.horse().equals(s.horseTarget)) {
            Motion walk = outward(level, id, site.approach(), site.horse());
            if (walk != Motion.ARRIVED) return walk;
            s.settlingForTree = true;
        }

        s.positioned = false;
        var tutor = teacher(level);
        var horse = horse(level);
        if (!ready(s, level, tutor, horse)) return unavailable(s);
        sample(s.data, tutor, horse);
        if (s.data.trail.size() >= 767) return Motion.BLOCKED;
        Motion tutorMark = s.teacherWalk.pose(tutor, Vec3.atBottomCenterOf(site.approach()), .14, .7);
        Motion horseMark = s.horseWalk.pose(horse, Vec3.atBottomCenterOf(site.horse()), .14, .7);
        if (tutorMark == Motion.BLOCKED || horseMark == Motion.BLOCKED) {
            s.settlingForTree = false;
            s.lastOutboundBlocked = true;
            s.lastOutboundTick = level.getGameTime();
            return Motion.BLOCKED;
        }
        s.positioned = tutorMark == Motion.ARRIVED && horseMark == Motion.ARRIVED;
        if (s.positioned) return Motion.ARRIVED;
        return tutorMark == Motion.WAITING || horseMark == Motion.WAITING ? Motion.WAITING : Motion.MOVING;
    }

    /** For travelling through a short leg the horse only has to catch up on real, reachable ground. */
    public static Motion walkWaypoint(ServerLevel level, UUID id, BlockPos teacherFeet) {
        return outward(level,id,teacherFeet,null);
    }
    private static Motion outward(ServerLevel level, UUID id, BlockPos teacherFeet, @Nullable BlockPos horseFeet) {
        var s = trip(level);
        if (!active(s,id) || !s.led || s.tied) return Motion.BLOCKED;
        s.settlingForTree = false;
        var t = teacher(level); var h = horse(level);
        if (!ready(s,level,t,h)) {
            s.rendezvousNotice = null;
            return unavailable(s);
        }
        if (s.lastOutboundBlocked && s.lastOutboundTick == level.getGameTime()
                && teacherFeet.equals(s.teacherTarget) && java.util.Objects.equals(horseFeet,s.horseTarget)) return Motion.BLOCKED;
        s.rendezvousNotice = null;
        sample(s.data,t,h);
        if (s.data.trail.size() >= 767) return Motion.BLOCKED;
        long now=level.getGameTime();
        if (s.lastOutboundBlocked && (!teacherFeet.equals(s.teacherTarget) || now>s.lastOutboundTick+1)) {
            // A newly issued leg must receive a real walking attempt. Time spent surveying
            // from a stationary pair cannot exhaust that leg's follower rendezvous budget.
            s.followFrom=null; s.followChecked=0;
            s.missingFollowTicks=0; s.followMissingTick=Long.MIN_VALUE;
            s.waitHorse=false;
            s.teacherWalk.reset(); s.horseWalk.reset();
        }
        s.teacherTarget = teacherFeet.immutable(); s.horseTarget = horseFeet == null ? null : horseFeet.immutable();
        Motion progress = pair(s,t,h,teacherFeet,horseFeet);
        s.lastOutboundTick=now;
        s.lastOutboundBlocked=progress==Motion.BLOCKED;
        s.positioned = horseFeet != null && progress == Motion.ARRIVED;
        return progress;
    }
    private static Motion pair(Trip s, RoxyTutorEntity t, CaravaggioEntity h, BlockPos to, @Nullable BlockPos horseGoal) {
        h.setEating(false);
        double separation = t.distanceToSqr(h);
        h.leader(ExcursionReturnPace.withinLead(separation) ? t : null);
        boolean waypoint = horseGoal == null;
        if (s.pastureExit != null) {
            if (!waypoint || !s.pastureExit.active() && !s.pastureExit.atOriginalFeet(h)) {
                if (s.pastureExit.active()) halt(h);
                s.pastureExit = null;
            } else if (s.pastureExit.active()) return walkFromPasture(s, t, h, to);
        }
        if (s.tutorRendezvous != null) {
            if (waypoint && to.equals(s.tutorRendezvous.abandonedGoal)) return approachOriginalHorse(s, t, h);
            endTutorRendezvous(s, t, h, RendezvousResult.NONE);
        }
        boolean teacherAtStop = ExcursionFeet.near(t,to);
        Vec3 destination = Vec3.atBottomCenterOf(to);
        // On reversing direction the horse can be AHEAD of the teacher. Stopping the
        // teacher then, or sending a lagging horse to a distant final mark, deadlocks the pair.
        if (teacherAtStop || (t.level().getGameTime()<s.regroupedUntil && separation<=5.75*5.75)
                || h.position().distanceToSqr(destination) < t.position().distanceToSqr(destination)
                || separation <= 12.25) s.waitHorse = false;
        else if (separation > 25) s.waitHorse = true;
        if (s.waitHorse) ExcursionFeet.stop(t);
        Motion teacherStep = s.waitHorse ? Motion.WAITING : s.pastureExit != null
                ? s.pastureExit.observeMove(s.teacherWalk, t, h, to) : s.teacherWalk.move(t,to,h,horseGoal);
        if (!s.waitHorse && (teacherStep == Motion.WAITING || teacherStep == Motion.BLOCKED)) {
            ExcursionFeet.stop(h);
            if (teacherStep == Motion.BLOCKED) {
                var exit = tryPastureExit(s, t, h, to);
                if (exit != null) return exit;
            }
            return teacherStep;
        }
        BlockPos follow;
        if (waypoint && teacherStep == Motion.ARRIVED && ExcursionFeet.standing(h) && separation <= 16 && t.hasLineOfSight(h)) {
            ExcursionFeet.stop(h);
            return Motion.ARRIVED;
        }
        if (!s.waitHorse && !waypoint && (teacherAtStop || t.position().distanceToSqr(destination) < 12)) follow = horseGoal;
        else if (separation < 7 && teacherStep != Motion.ARRIVED) {
            ExcursionFeet.stop(h);
            return teacherStep == Motion.WAITING ? Motion.WAITING : Motion.MOVING;
        } else {
            long now=t.level().getGameTime();
            boolean recheck = s.followFrom == null || s.followFrom.distanceToSqr(t.position()) >= 1 || now >= s.followChecked
                    || s.sharedWaypoint != null && !to.equals(s.sharedWaypoint.goal());
            if (recheck) {
                Vec3 behind = new Vec3(h.getX()-t.getX(),0,h.getZ()-t.getZ()).normalize().scale(1.8);
                s.followerTarget=s.teacherWalk.followerCell(h,t,t.position().add(behind));
                s.sharedWaypoint=null;
                s.followFrom=t.position();
                s.followChecked=now+12;
            }
            follow=s.followerTarget;
            if (follow == null && waypoint && !s.waitHorse && separation <= 25
                    && t.hasLineOfSight(h) && ExcursionFeet.standing(t) && ExcursionFeet.standing(h)) {
                // Two nearby dry lanes can meet ahead even when the horse cannot stand beside the tutor here.
                if (recheck || s.sharedWaypoint == null && !t.getNavigation().isDone())
                    s.sharedWaypoint = sharedForwardWaypoint(t, to);
                if (s.sharedWaypoint != null) follow = s.sharedWaypoint.foot();
            }
            if (follow==null) {
                ExcursionFeet.stop(h);
                ExcursionFeet.stop(t);
                s.waitHorse = true;
                if (!meetingAreaTicking(t) || !meetingAreaTicking(h)) return Motion.WAITING;
                if (s.followMissingTick!=now) { s.followMissingTick=now; s.missingFollowTicks++; }
                if (s.missingFollowTicks <= 160) return Motion.WAITING;
                var exit = tryPastureExit(s, t, h, to);
                if (exit != null) return exit;
                if (!waypoint || !ExcursionFeet.standing(t) || !ExcursionFeet.standing(h)) return Motion.BLOCKED;
                if (separation <= 12.25 && t.hasLineOfSight(h)) return Motion.BLOCKED;
                if (separation <= 12.25 || separation > 5.5*5.5 || exhaustedAtHorse(s, h.position()))
                    return reportRendezvous(s, to, RendezvousResult.UNABLE);
                s.tutorRendezvous = new TutorRendezvous(s, t, h, to);
                return approachOriginalHorse(s, t, h);
            }
        }
        s.followMissingTick=Long.MIN_VALUE; s.missingFollowTicks=0;
        Motion horseStep = s.horseWalk.move(h,follow,null);
        if (s.waitHorse && regrouped(t,h,horseStep)) {
            // A wide horse can stop diagonally on a neighbouring voxel within the native
            // navigation tolerance. A completed physical rendezvous must release the lead.
            s.waitHorse=false;
            s.regroupedUntil=t.level().getGameTime()+12;
            s.followChecked=0;
            return Motion.MOVING;
        }
        if (horseStep == Motion.BLOCKED) return Motion.BLOCKED;
        if (teacherStep == Motion.ARRIVED && horseStep == Motion.ARRIVED) return Motion.ARRIVED;
        return teacherStep == Motion.WAITING || horseStep == Motion.WAITING ? Motion.WAITING : Motion.MOVING;
    }
    private static @Nullable Motion tryPastureExit(Trip trip, RoxyTutorEntity tutor, CaravaggioEntity horse, BlockPos goal) {
        if (trip.pastureExit == null) return null;
        if (!meetingAreaTicking(tutor) || !meetingAreaTicking(horse)) {
            halt(tutor); halt(horse);
            trip.pastureExit.forgetRefusal();
            trip.teacherWalk.reset();
            return Motion.WAITING;
        }
        if (trip.pastureExit.begin(tutor, horse, goal)) return walkFromPasture(trip, tutor, horse, goal);
        trip.pastureExit = null;
        return null;
    }

    private static Motion walkFromPasture(Trip trip, RoxyTutorEntity tutor, CaravaggioEntity horse, BlockPos goal) {
        halt(tutor);
        var step = trip.pastureExit.walk(trip.horseWalk, tutor, horse, goal);
        if (step == Motion.WAITING) { halt(horse); return step; }
        if (step != Motion.ARRIVED && step != Motion.BLOCKED) return step;
        halt(horse);
        trip.pastureExit = null;
        trip.teacherWalk.reset();
        trip.horseWalk.reset();
        trip.followFrom = null;
        trip.followerTarget = null;
        trip.sharedWaypoint = null;
        trip.followMissingTick = Long.MIN_VALUE;
        trip.missingFollowTicks = 0;
        trip.waitHorse = false;
        // The original waypoint is still owed. Replan it from the horse's actual new feet.
        return step == Motion.ARRIVED ? Motion.MOVING : Motion.BLOCKED;
    }

    private static final class RendezvousNotice {
        final BlockPos waypoint;
        RendezvousResult result;

        RendezvousNotice(BlockPos waypoint, RendezvousResult result) {
            this.waypoint = waypoint.immutable();
            this.result = result;
        }
    }

    private record HorseStop(Vec3 feet, RendezvousResult result) {}

    private static boolean exhaustedAtHorse(Trip s, Vec3 feet) {
        int returns = 0;
        for (HorseStop stop : s.rendezvousStops) {
            // Match the two-block scale of the stored footsteps, using only the grounded horse's actual position.
            if (stop.feet().distanceToSqr(feet) >= HORSE_PROGRESS_SQR) continue;
            if (stop.result() == RendezvousResult.UNABLE || ++returns >= RETURNS_AT_ONE_HORSE_STOP) return true;
        }
        return false;
    }

    private static Motion reportRendezvous(Trip s, BlockPos goal, RendezvousResult result) {
        s.rendezvousNotice = new RendezvousNotice(goal, result);
        s.followMissingTick = Long.MIN_VALUE;
        s.missingFollowTicks = 0;
        return Motion.BLOCKED;
    }

    /** The narrow tutor can sometimes retrace her own steps when the original horse cannot follow. */
    private static final class TutorRendezvous {
        final BlockPos abandonedGoal;
        final Vec3 horseAtStart, tutorAtStart;
        final List<BlockPos> marks = new ArrayList<>(SIDES.length);
        final ExcursionWalker walk = new ExcursionWalker();
        int next, settlingHorseTicks;
        long lastSettlingHorseTick = Long.MIN_VALUE;
        boolean walkRequested;
        @Nullable BlockPos target;

        TutorRendezvous(Trip trip, RoxyTutorEntity tutor, CaravaggioEntity horse, BlockPos goal) {
            abandonedGoal = goal.immutable();
            horseAtStart = horse.position();
            tutorAtStart = tutor.position();
            BlockPos horseCell = ExcursionFeet.feet(horse);
            var sides = new ArrayList<BlockPos>(SIDES.length);
            var chosen = new HashSet<BlockPos>();
            for (int i = 0; i < SIDES.length; i++) {
                BlockPos side = adjacent(tutor, horseCell, chosen);
                if (side == null) break;
                chosen.add(side);
                sides.add(side);
            }
            // A recent real tutor foot wins over another equally usable original pickup side.
            for (int i = trip.data.trail.size() - 1; i >= 0 && !sides.isEmpty(); i--) {
                BlockPos foot = trip.data.trail.get(i).teacher();
                if (sides.remove(foot)) marks.add(foot);
            }
            marks.addAll(sides);
        }
    }

    private static boolean meetingAreaTicking(Mob actor) {
        var world = (ServerLevel)actor.level();
        AABB area = actor.getBoundingBox().inflate(3, 0, 3);
        if (!NpcLoadedChunks.ready(world, area)) return false;
        int y = actor.getBlockY();
        return world.isPositionEntityTicking(BlockPos.containing(area.minX, y, area.minZ))
                && world.isPositionEntityTicking(BlockPos.containing(area.maxX, y, area.minZ))
                && world.isPositionEntityTicking(BlockPos.containing(area.minX, y, area.maxZ))
                && world.isPositionEntityTicking(BlockPos.containing(area.maxX, y, area.maxZ));
    }

    private static boolean meetingMarkClear(RoxyTutorEntity tutor, CaravaggioEntity horse, BlockPos mark) {
        var world = (ServerLevel)tutor.level();
        Vec3 feet = ExcursionFeet.surface(world, tutor, mark);
        return feet != null && feet.distanceToSqr(horse.position()) <= 12.25
                && !tutor.getDimensions(tutor.getPose()).makeBoundingBox(feet).intersects(horse.getBoundingBox())
                && !GraduationShelterGround.passageOccupied(world, tutor, horse, feet);
    }

    private static Motion approachOriginalHorse(Trip s, RoxyTutorEntity tutor, CaravaggioEntity horse) {
        TutorRendezvous visit = s.tutorRendezvous;
        ExcursionFeet.stop(horse);
        if (!meetingAreaTicking(tutor) || !meetingAreaTicking(horse)) {
            ExcursionFeet.stop(tutor);
            return Motion.WAITING;
        }
        if (visit.horseAtStart.distanceToSqr(horse.position()) >= HORSE_PROGRESS_SQR || tutor.distanceToSqr(horse) > 5.5*5.5) {
            endTutorRendezvous(s, tutor, horse, RendezvousResult.NONE);
            return Motion.WAITING;
        }
        if (!ExcursionFeet.standing(horse)) {
            // A collision nudge can clear vanilla's onGround bit for one tick above the same dry surface.
            Vec3 actual = new Vec3(horse.getX(),ExcursionFeet.feet(horse).getY(),horse.getZ());
            Vec3 support = ExcursionFeet.surface((ServerLevel)horse.level(),horse,actual);
            long now = horse.level().getGameTime();
            if (now != visit.lastSettlingHorseTick) {
                visit.lastSettlingHorseTick = now;
                visit.settlingHorseTicks++;
            }
            ExcursionFeet.stop(tutor);
            if (!horse.isPassenger() && support != null && Math.abs(support.y - horse.getY()) < .18 && visit.settlingHorseTicks <= 3)
                return Motion.WAITING;
            endTutorRendezvous(s, tutor, horse, RendezvousResult.NONE);
            return Motion.WAITING;
        }
        visit.settlingHorseTicks = 0;
        if (visit.target != null && !meetingMarkClear(tutor, horse, visit.target)) {
            ExcursionFeet.stop(tutor);
            visit.target = null;
        }
        while (visit.target == null && visit.next < visit.marks.size()) {
            BlockPos mark = visit.marks.get(visit.next++);
            if (meetingMarkClear(tutor, horse, mark) && ExcursionWalker.canReachFootstep(tutor, mark)) visit.target = mark;
        }
        if (visit.target == null) return endTutorRendezvous(s, tutor, horse, RendezvousResult.UNABLE);
        Vec3 mark = Vec3.atBottomCenterOf(visit.target);
        Motion walk = visit.walk.pose(tutor, mark, .14, .85);
        if (walk == Motion.MOVING && tutor.position().subtract(mark).horizontalDistanceSqr() > .14 * .14)
            visit.walkRequested = true;
        if (walk == Motion.BLOCKED) {
            visit.target = null;
            return visit.next == visit.marks.size()
                    ? endTutorRendezvous(s, tutor, horse, RendezvousResult.UNABLE) : Motion.MOVING;
        }
        if (walk != Motion.ARRIVED) return walk;
        if (tutor.distanceToSqr(horse) <= 12.25 && tutor.hasLineOfSight(horse) && ExcursionFeet.standing(tutor)) {
            if (visit.walkRequested && tutor.position().distanceToSqr(visit.tutorAtStart) > .0001)
                return endTutorRendezvous(s, tutor, horse, RendezvousResult.REJOINED);
            // If the horse closed the small gap itself, the original forward step is still usable.
            endTutorRendezvous(s, tutor, horse, RendezvousResult.NONE);
            return Motion.MOVING;
        }
        visit.target = null;
        return Motion.MOVING;
    }

    private static Motion endTutorRendezvous(Trip s, RoxyTutorEntity tutor, CaravaggioEntity horse, RendezvousResult result) {
        BlockPos oldWaypoint = s.tutorRendezvous.abandonedGoal;
        ExcursionFeet.stop(tutor);
        ExcursionFeet.stop(horse);
        s.teacherWalk.reset();
        s.horseWalk.reset();
        s.tutorRendezvous = null;
        s.followFrom = null;
        s.sharedWaypoint = null;
        s.followMissingTick = Long.MIN_VALUE;
        s.missingFollowTicks = 0;
        s.waitHorse = false;
        // The old forward waypoint was never reached. Only a completed physical decision belongs to the director.
        if (result == RendezvousResult.NONE) return Motion.BLOCKED;
        s.rendezvousStops.add(new HorseStop(horse.position(), result));
        return reportRendezvous(s, oldWaypoint, result);
    }

    private record SharedWaypoint(BlockPos goal, BlockPos foot) {}

    private static @Nullable SharedWaypoint sharedForwardWaypoint(RoxyTutorEntity tutor, BlockPos goal) {
        BlockPos foot = goal;
        var nav = tutor.getNavigation();
        var path = nav.getPath();
        if (!nav.isDone() && path != null && path.canReach()
                && path.getTarget().distSqr(goal) < tutor.position().distanceToSqr(Vec3.atBottomCenterOf(goal))) {
            foot = path.getTarget();
        }
        return canWalkPrefix((ServerLevel)tutor.level(), foot) ? new SharedWaypoint(goal.immutable(), foot.immutable()) : null;
    }

    static boolean regrouped(RoxyTutorEntity tutor, CaravaggioEntity horse, Motion horseStep) {
        return horseStep==Motion.ARRIVED && tutor.distanceToSqr(horse)<=5.5*5.5
                && ExcursionFeet.standing(horse) && tutor.hasLineOfSight(horse);
    }
    public static void pause(ServerLevel level, UUID id) {
        Trip s = trip(level);
        if (!active(s,id)) return;
        var t = teacher(level); var h = horse(level);
        if (t != null) ExcursionFeet.stop(t);
        if (h != null) {
            if (s.pastureExit != null && s.pastureExit.active()) halt(h);
            else ExcursionFeet.stop(h);
        }
        s.teacherWalk.reset(); s.horseWalk.reset();
    }
    public static boolean tie(ServerLevel level, UUID id) {
        Trip s = trip(level);
        if (!active(s,id) || !s.positioned) return false;
        var t = teacher(level); var h = horse(level);
        if (!ready(s,level,t,h) || !ExcursionFeet.near(t,s.teacherTarget) || !ExcursionFeet.near(h,s.horseTarget)
                || !t.getNavigation().isDone() || !h.getNavigation().isDone()) return false;
        s.tied = true;
        h.leader(null);
        return true;
    }
    /** Both original actors have to pass the same-tick move before the ordinary tether sequence can start. */
    static boolean positionForAssistedTether(ServerLevel level,UUID id,GraduationField.Site site,GraduationPairRescue.Prepared landing) {
        Trip s=trip(level);
        if (!active(s,id) || !s.led || s.tied || !GraduationPairRescue.move(landing)) return false;
        s.teacherWalk.reset();
        s.horseWalk.reset();
        s.teacherTarget=site.tetherFeet();
        s.horseTarget=site.horse();
        s.waitHorse=false;
        s.tutorRendezvous=null;
        s.rendezvousNotice=null;
        s.pastureExit=null;
        s.settlingForTree=false;
        s.positioned=true;
        return true;
    }

    /** First park the wide horse off the tutor's approach. The tutor then walks the last centimetres to the trunk. */
    static Motion stageTether(ServerLevel level, UUID id, GraduationField.Site site) {
        Trip s = trip(level);
        if (!active(s,id) || !s.positioned || s.tied) return Motion.BLOCKED;
        var t = teacher(level); var h = horse(level);
        if (!ready(s,level,t,h)) return unavailable(s);
        Motion park = s.horseWalk.pose(h,Vec3.atBottomCenterOf(site.horse()),.13,.85);
        if (park != Motion.ARRIVED) {
            ExcursionFeet.stop(t);
            return park;
        }
        face(h, h.position().relative(site.face().getOpposite(), 3).add(0,h.getEyeHeight(),0));
        Motion touch = s.teacherWalk.pose(t,site.tetherPose(),.033,.9);
        if (touch != Motion.ARRIVED) return touch;
        s.teacherTarget = site.tetherFeet();
        // The knot is slightly to the tutor's left, at the height of her reaching wrist.
        face(t, site.trunkFaceCentre());
        return tie(level,id) ? Motion.ARRIVED : Motion.BLOCKED;
    }

    static Motion holdTether(ServerLevel level, UUID id, GraduationField.Site site) {
        Trip s = trip(level);
        var t = teacher(level); var h = horse(level);
        if (!active(s,id) || !s.tied || !ready(s,level,t,h)) return Motion.BLOCKED;
        Motion horsePosition = holdHorse(s,h,site.horse());
        if (horsePosition != Motion.ARRIVED || !ExcursionFeet.standing(t)) {
            halt(t);
            return Motion.WAITING;
        }
        Motion contact = s.teacherWalk.pose(t,site.tetherPose(),.033,.9,.40);
        if (contact == Motion.ARRIVED) face(t,site.trunkFaceCentre());
        return contact;
    }

    private static boolean atTetherMark(CaravaggioEntity horse,BlockPos mark) {
        return horse.position().distanceToSqr(Vec3.atBottomCenterOf(mark)) <= .14 * .14;
    }

    static void faceTetherWhenParked(CaravaggioEntity horse,GraduationField.Site site) {
        if (atTetherMark(horse,site.horse()) && horse.getNavigation().isDone() && ExcursionFeet.standing(horse)
                && (!horse.getMoveControl().hasWanted() || horse.getMoveControl().getSpeedModifier() <= 0))
            face(horse,horse.position().relative(site.face().getOpposite(),3).add(0,horse.getEyeHeight(),0));
    }

    private static Motion holdHorse(Trip trip, CaravaggioEntity horse, BlockPos mark) {
        Vec3 target = Vec3.atBottomCenterOf(mark);
        if (!ExcursionFeet.standing(horse)) {
            halt(horse); // Preserve vertical velocity so a brief shove can land normally.
            return Motion.WAITING;
        }
        if (atTetherMark(horse,mark)) {
            trip.horseWalk.reachedPose();
            halt(horse);
            return Motion.ARRIVED;
        }
        return trip.horseWalk.pose(horse,target,.13,.85,.40);
    }

    static Motion takeDemonstrationMark(ServerLevel level, UUID id, GraduationField.Site site) {
        Trip s = trip(level);
        var t = teacher(level); var h = horse(level);
        if (!active(s,id) || !s.tied || !ready(s,level,t,h)) return Motion.BLOCKED;
        halt(h);
        Motion motion = s.teacherWalk.pose(t,Vec3.atBottomCenterOf(site.teacher()),.14,1.0);
        if (motion == Motion.ARRIVED) face(t, Vec3.atCenterOf(site.strike()));
        return motion;
    }

    static void face(Mob actor, Vec3 target) {
        double dx = target.x-actor.getX(), dz = target.z-actor.getZ();
        if (dx*dx + dz*dz < 1.0E-6) return;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        actor.setYRot(yaw);
        actor.setYHeadRot(yaw);
        actor.setYBodyRot(yaw);
        actor.getLookControl().setLookAt(target.x,target.y,target.z,90,25);
    }

    private static void halt(Mob actor) {
        ExcursionFeet.stop(actor);
        actor.setDeltaMovement(0,actor.getDeltaMovement().y,0);
    }

    static Motion approachHorse(ServerLevel level, UUID id, Direction flank) {
        Trip s = trip(level);
        if (!active(s,id) || !s.tied) return Motion.BLOCKED;
        var t = teacher(level); var h = horse(level);
        if (!ready(s,level,t,h)) return unavailable(s);
        return approachFlank(s,t,h,flank,.12);
    }

    private static final double HEALING_TOLERANCE = .05;

    private static Vec3 healingFlank(RoxyTutorEntity t, CaravaggioEntity h, Direction flank) {
        double clearance = (h.getBbWidth() + t.getBbWidth()) * .5 + .062;
        return new Vec3(h.getX(),ExcursionFeet.feet(h).getY(),h.getZ()).relative(flank,clearance);
    }

    /** The demonstration's exact contact area, or the straight final approach already within short-walk range. */
    static List<ServerPlayer> healingApproachPlayers(ServerLevel w, UUID id, GraduationField.Site site,
            RoxyTutorEntity tutor, CaravaggioEntity horse) {
        var trip = RUNTIME.get(w);
        if (!active(trip,id) || !trip.tied || !tutor.getUUID().equals(trip.data.teacher) || !horse.getUUID().equals(trip.data.horse)
                || !ExcursionFeet.ticking(tutor) || !ExcursionFeet.ticking(horse)
                || !ExcursionFeet.standing(tutor) || !ExcursionFeet.standing(horse)) return List.of();
        Vec3 mark = healingFlank(tutor,horse,site.face().getCounterClockWise());
        Vec3 end = ExcursionFeet.surface(w,tutor,mark);
        if (end == null || Math.abs(end.y-horse.getY()) > .35 || Math.abs(tutor.getY()-end.y) > .12) return List.of();
        Vec3 start = tutor.position(), travel = end.subtract(start);
        double length = travel.horizontalDistance();
        if (length > 8) return List.of();
        var size = tutor.getDimensions(tutor.getPose());
        AABB body = size.makeBoundingBox(start), destination = size.makeBoundingBox(end);
        Vec3 a = body.getCenter(), b = destination.getCenter();
        var blockers = w.getEntitiesOfClass(ServerPlayer.class,body.minmax(destination),player -> {
            if (!player.isAlive() || player.isRemoved() || player.isSpectator() || player.noPhysics
                    || !EntitySelector.pushableBy(tutor).test(player)) return false;
            var obstacle = player.getBoundingBox();
            // A legal, already-reached pose needs only its actual body clear. Otherwise use
            // the tutor's full moving width; even a narrow overlap can push her off the mark.
            if (length<=HEALING_TOLERANCE && Math.abs(tutor.getY()-end.y)<.12) return body.intersects(obstacle);
            if (destination.intersects(obstacle)) return true;
            if (length > 1.9 || (obstacle.getCenter().x-a.x)*travel.x + (obstacle.getCenter().z-a.z)*travel.z <= 0) return false;
            // In this range pose() actually walks the last segment directly. Test the swept body;
            // a player in the corner of its enclosing rectangle has not blocked the approach.
            var expanded = obstacle.inflate(body.getXsize()*.5,body.getYsize()*.5,body.getZsize()*.5);
            return expanded.contains(a) || expanded.clip(a,b).isPresent();
        });
        if (blockers.isEmpty()) return List.of();
        // Prove this passage is otherwise clear. New walls, missing soil and the horse itself
        // must retain their normal physical failure/replanning behaviour even with a player nearby.
        AABB previous = body;
        int samples = Math.max(1,(int)Math.ceil(length/.25));
        for (int i=1;i<=samples;i++) {
            AABB next = size.makeBoundingBox(start.lerp(end,(double)i/samples));
            AABB swept = previous.minmax(next);
            if (swept.intersects(horse.getBoundingBox()) || !GraduationField.safeMark(w,site.centre(),swept)) return List.of();
            previous = next;
        }
        return blockers;
    }

    static void pauseHealingApproach(RoxyTutorEntity tutor, CaravaggioEntity horse) {
        halt(tutor);
        halt(horse);
    }

    private static Motion approachFlank(Trip s, RoxyTutorEntity t, CaravaggioEntity h, Direction flank, double minimumSpeed) {
        halt(h);
        if (!ExcursionFeet.standing(t) || !ExcursionFeet.standing(h)) return Motion.WAITING;
        var pos = healingFlank(t,h,flank);
        Motion step = s.teacherWalk.pose(t,pos,HEALING_TOLERANCE,1.35,minimumSpeed);
        if (step == Motion.ARRIVED) {
            if (!ExcursionFeet.standing(h) || !t.hasLineOfSight(h) || Math.abs(t.getY() - h.getY()) > .35)
                return Motion.BLOCKED;
            face(t,h.position().add(0,.8,0));
        }
        return step;
    }

    static Motion holdHealing(ServerLevel level, UUID id, GraduationField.Site site) {
        Trip s = trip(level);
        var t = teacher(level); var h = horse(level);
        if (!active(s,id) || !s.tied || !ready(s,level,t,h)) return Motion.BLOCKED;
        Direction flank=site.face().getCounterClockWise();
        // The original horse can settle slightly off-centre on its own tethered patch. Keep the
        // tutor's live, real contact there. Otherwise let the horse turn and walk back to the mark.
        boolean liveContact=!atTetherMark(h,site.horse())
                && h.position().distanceToSqr(Vec3.atBottomCenterOf(site.horse()))<=.5*.5
                && ExcursionFeet.standing(h) && ExcursionFeet.standing(t) && t.hasLineOfSight(h)
                && Math.abs(t.getY()-h.getY())<=.35 && GraduationField.safeMark(level,site.centre(),h.getBoundingBox())
                && GraduationField.safeMark(level,site.centre(),t.getBoundingBox());
        if (liveContact) {
            Vec3 end=ExcursionFeet.surface(level,t,healingFlank(t,h,flank));
            liveContact=end!=null && Math.abs(end.y-t.getY())<.12
                    && Math.hypot(t.getX()-end.x,t.getZ()-end.z)<=HEALING_TOLERANCE
                    && GraduationField.safeMark(level,site.centre(),t.getDimensions(t.getPose()).makeBoundingBox(end));
        }
        if (!liveContact && holdHorse(s,h,site.horse()) != Motion.ARRIVED) {
            halt(t);
            return Motion.WAITING;
        }
        return approachFlank(s,t,h,flank,.40);
    }
    /** Untie at the actual knot, lead the same horse, then settle both actors inside the dome. */
    static Motion enterShelter(ServerLevel level, UUID id, GraduationField.Site site) {
        Trip s = trip(level);
        if (!active(s,id) || !s.led) return Motion.BLOCKED;
        var t = teacher(level); var h = horse(level);
        if (!ready(s,level,t,h)) return unavailable(s);
        long now = level.getGameTime();
        if (s.shelter == null) {
            if (!s.tied || !site.horse().equals(s.horseTarget)
                    || !GraduationShelterGround.valid(level,site,site.shelter())) return Motion.BLOCKED;
            s.shelter = new ExcursionShelterWalk(site,now);
        }
        var visit = s.shelter;
        if (!visit.site.equals(site)) return Motion.BLOCKED;
        if (visit.stage == ExcursionShelterWalk.Stage.INSIDE) return holdShelter(level,id,site);
        if (now - visit.entered - visit.occupiedTicks() >= 480 || s.data.trail.size() >= 767) return Motion.BLOCKED;
        var mark = site.shelter();
        Motion walk = Motion.MOVING;
        if (visit.stage == ExcursionShelterWalk.Stage.LEAD && s.pausedShelterStep == null) {
            // Pair assigns this tick's real navigation. A waiting horse has no forward step.
            if (visit.horseShifted) {
                halt(h);
                walk = s.teacherWalk.move(t, mark.teacherFeet(), null);
            } else {
                walk = pair(s,t,h,mark.teacherFeet(),mark.horseFeet());
            }
        }
        Motion space = shelterSpace(level,s,t,h,true);
        if (space != Motion.ARRIVED) return space;
        sample(s.data,t,h);
        switch (visit.stage) {
            case UNTIE -> {
                if (!s.tied || h.position().distanceToSqr(Vec3.atBottomCenterOf(site.horse())) > 4) return Motion.BLOCKED;
                Motion knot = holdTether(level,id,site);
                if (knot != Motion.ARRIVED) return knot;
                if (!GraduationShelterGround.valid(level,site,site.shelter())) return Motion.BLOCKED;
                s.tied = s.positioned = s.waitHorse = false;
                s.followFrom = null;
                s.followMissingTick = Long.MIN_VALUE; s.missingFollowTicks=0;
                s.regroupedUntil = 0;
                s.teacherWalk.reset(); s.horseWalk.reset();
                h.leader(t);
                visit.stage = ExcursionShelterWalk.Stage.LEAD;
                return Motion.MOVING;
            }
            case LEAD -> {
                if (walk != Motion.ARRIVED) return walk;
                visit.stage = ExcursionShelterWalk.Stage.SETTLE;
                return Motion.MOVING;
            }
            case SETTLE -> {
                Motion landed = settleShelter(s,t,h,site.shelter());
                if (landed == Motion.ARRIVED) {
                    h.leader(null);
                    visit.stage = ExcursionShelterWalk.Stage.INSIDE;
                }
                return landed;
            }
            default -> { return Motion.BLOCKED; }
        }
    }

    private static Motion shelterSpace(ServerLevel world, Trip trip, RoxyTutorEntity t, CaravaggioEntity h, boolean reserveDome) {
        var visit = trip.shelter;
        var mark = visit.site.shelter();
        if (!world.isPositionEntityTicking(mark.ground()) || !GraduationShelterGround.clear(world,visit.site,mark)) {
            halt(t); halt(h);
            return Motion.BLOCKED;
        }
        boolean leading = visit.stage == ExcursionShelterWalk.Stage.LEAD;
        ShelterStep step;
        if (leading) {
            // Halting clears vanilla navigation. Retain only the step that must clear to resume.
            step = trip.pausedShelterStep != null ? trip.pausedShelterStep : new ShelterStep(nextShelterFeet(t),nextShelterFeet(h));
        } else if (visit.stage == ExcursionShelterWalk.Stage.UNTIE) {
            step = new ShelterStep(visit.site.tetherPose(),Vec3.atBottomCenterOf(visit.site.horse()));
        } else {
            step = new ShelterStep(Vec3.atBottomCenterOf(mark.teacherFeet()),Vec3.atBottomCenterOf(mark.horseFeet()));
        }
        var dome = reserveDome ? GraduationShelterGround.constructionBlockers(world,mark,t,h) : List.<Entity>of();
        var tutorLane = GraduationShelterGround.passageBlockers(world,t,h,step.tutor());
        var horseLane = GraduationShelterGround.passageBlockers(world,h,t,step.horse());
        if (!dome.isEmpty() || !tutorLane.isEmpty() || !horseLane.isEmpty()) {
            if (leading) trip.pausedShelterStep = step;
            halt(t); halt(h);
            Set<ServerPlayer> players = new HashSet<>();
            for (var lane : List.of(dome, tutorLane, horseLane))
                for (Entity entity : lane) if (entity instanceof ServerPlayer player) players.add(player);
            boolean entering = visit.stage != ExcursionShelterWalk.Stage.INSIDE;
            if (entering || reserveDome && players.isEmpty()) {
                long now = world.getGameTime();
                if (now % 20 == 0 && !GraduationShelterGround.valid(world, visit.site, mark)) return Motion.BLOCKED;
                boolean onlyPlayerHorseLane = dome.isEmpty() && tutorLane.isEmpty()
                        && horseLane.stream().allMatch(ServerPlayer.class::isInstance);
                visit.waitForOccupants(now, players, t, onlyPlayerHorseLane);
                if (onlyPlayerHorseLane && visit.mayShiftHorse(now)) return shiftShelterHorse(world, trip, t, h);
                return Motion.WAITING;
            }
            return visit.waitForSpace(world.getGameTime());
        }
        trip.pausedShelterStep = null;
        visit.spaceCleared();
        return Motion.ARRIVED;
    }

    static int shelterWaitTicks(ServerLevel world, UUID id) {
        var s = RUNTIME.get(world);
        return active(s,id) && s.shelter != null ? s.shelter.occupiedTicks() : 0;
    }

    static boolean waitingForShelterOccupant(ServerLevel world, UUID id, long now) {
        var s = RUNTIME.get(world);
        return active(s,id) && s.shelter != null && s.shelter.waitingWithoutPlayer(now);
    }

    private static Motion shiftShelterHorse(ServerLevel world, Trip s, RoxyTutorEntity tutor, CaravaggioEntity horse) {
        var visit = s.shelter;
        var target = Vec3.atBottomCenterOf(visit.site.shelter().horseFeet());
        if (!s.led || s.tied || !horse.getUUID().equals(s.data.horse) || !tutor.getUUID().equals(s.data.teacher)
                || horse.position().distanceToSqr(target) < .14 * .14
                || !GraduationShelterGround.safeHorseShift(world, visit.site, tutor, horse)
                || !prepareShelterHorseShift(world, s.id, horse, target)) return Motion.WAITING;
        Vec3 from = horse.position();
        boolean arrived = false;
        try {
            halt(horse);
            horse.moveTo(target);
            horse.setDeltaMovement(Vec3.ZERO);
            horse.resetFallDistance();
            horse.setOnGround(true);
            horse.hasImpulse = true;
            arrived = world.getEntity(s.data.horse) == horse && horse.position().distanceToSqr(target) < 1e-8
                    && ExcursionFeet.standing(horse);
            if (arrived) {
                horse.leader(null);
                visit.horseShifted = true;
                JoblessReincarnation.LOGGER.info("Graduation assisted shelter horse trip={} horse={} from={} to={}",
                        s.id, horse.getUUID(), from, horse.position());
                s.pausedShelterStep = null;
                s.horseWalk.reset();
                s.teacherWalk.reset();
            }
            return arrived ? Motion.MOVING : Motion.BLOCKED;
        } catch (RuntimeException failure) {
            JoblessReincarnation.LOGGER.error("Could not place the original horse inside the graduation shelter for {}", s.id, failure);
            return Motion.BLOCKED;
        } finally {
            observeShelterHorseShift(world, s.id, arrived);
        }
    }

    private static Vec3 nextShelterFeet(Mob actor) {
        var path = actor.getNavigation().getPath();
        if (path != null && !path.isDone()) return path.getEntityPosAtNode(actor,path.getNextNodeIndex());
        var move = actor.getMoveControl();
        return move.hasWanted() && move.getSpeedModifier() > 0
                ? new Vec3(move.getWantedX(),move.getWantedY(),move.getWantedZ()) : actor.position();
    }

    /** The last fraction of a block matters for containing the horse's entire body. */
    private static Motion settleShelter(Trip s, RoxyTutorEntity t, CaravaggioEntity h, GraduationField.Shelter mark) {
        Vec3 teacherFeet = Vec3.atBottomCenterOf(mark.teacherFeet()), horseFeet = Vec3.atBottomCenterOf(mark.horseFeet());
        if (t.position().distanceToSqr(teacherFeet) > 2.5*2.5 || h.position().distanceToSqr(horseFeet) > 2.5*2.5) {
            halt(t); halt(h);
            return Motion.BLOCKED;
        }
        Motion teacher = s.teacherWalk.pose(t,teacherFeet,.14,1.0,.28);
        Motion horse = s.horseWalk.pose(h,horseFeet,.14,.85,.28);
        if (teacher == Motion.BLOCKED || horse == Motion.BLOCKED) return Motion.BLOCKED;
        if (teacher == Motion.ARRIVED && horse == Motion.ARRIVED) return Motion.ARRIVED;
        return teacher == Motion.WAITING || horse == Motion.WAITING ? Motion.WAITING : Motion.MOVING;
    }

    static Motion holdShelter(ServerLevel level, UUID id, GraduationField.Site site) {
        return holdShelter(level,id,site,true);
    }

    static Motion holdShelter(ServerLevel level, UUID id, GraduationField.Site site, boolean reserveDome) {
        Trip s = trip(level);
        if (!active(s,id) || s.shelter == null || !s.shelter.site.equals(site)
                || s.shelter.stage != ExcursionShelterWalk.Stage.INSIDE) return Motion.BLOCKED;
        var t = teacher(level); var h = horse(level);
        if (!ready(s,level,t,h)) return unavailable(s);
        Motion space = shelterSpace(level,s,t,h,reserveDome);
        if (space != Motion.ARRIVED) return space;
        h.leader(null);
        return settleShelter(s,t,h,site.shelter());
    }

    /** The parked horse stays at its mark. Record the tutor's own footsteps for the village return. */
    static Motion exitShelter(ServerLevel level, UUID id, GraduationField.Site site, ServerPlayer student, boolean clever) {
        Trip s = trip(level);
        if (!active(s,id) || s.shelter == null || !s.shelter.site.equals(site) || student.serverLevel() != level)
            return Motion.BLOCKED;
        var visit = s.shelter;
        var t = teacher(level); var h = horse(level);
        if (!ready(s,level,t,h)) return unavailable(s);
        if (visit.stage == ExcursionShelterWalk.Stage.INSIDE) {
            if (!GraduationShelterGround.clear(level,site,site.shelter())) return Motion.BLOCKED;
            Motion inside = settleShelter(s,t,h,site.shelter());
            if (inside != Motion.ARRIVED) return inside;
            visit.exiting = level.getGameTime();
            visit.goal = visit.exitGoal(level,t,h,student,clever);
            visit.stage = ExcursionShelterWalk.Stage.EXIT;
        }
        if (visit.stage != ExcursionShelterWalk.Stage.EXIT && visit.stage != ExcursionShelterWalk.Stage.GREET
                && visit.stage != ExcursionShelterWalk.Stage.OUTSIDE) return Motion.BLOCKED;
        if (h.position().distanceToSqr(Vec3.atBottomCenterOf(site.shelter().horseFeet())) > 2.5*2.5
                || level.getGameTime() - visit.exiting >= 320 || s.data.trail.size() >= 767) return Motion.BLOCKED;
        h.leader(null);
        Motion parked = holdHorse(s,h,site.shelter().horseFeet());
        if (parked != Motion.ARRIVED) {
            halt(t);
            return parked;
        }
        sample(s.data,t,h);
        if (visit.stage == ExcursionShelterWalk.Stage.OUTSIDE) {
            halt(t);
            face(t,student.getEyePosition());
            return ExcursionFeet.standing(t) ? Motion.ARRIVED : Motion.WAITING;
        }
        if (visit.stage == ExcursionShelterWalk.Stage.GREET) {
            if (t.distanceToSqr(student) <= 9 && t.hasLineOfSight(student) && ExcursionFeet.standing(t)) {
                halt(t);
                face(t,student.getEyePosition());
                visit.stage = ExcursionShelterWalk.Stage.OUTSIDE;
                return Motion.ARRIVED;
            }
            if (visit.goal == null || visit.studentAt == null || student.blockPosition().distSqr(visit.studentAt) > 4) {
                visit.goal = visit.greetingGoal(level,t,student);
                visit.studentAt = student.blockPosition();
            }
        }
        if (visit.goal == null) return Motion.BLOCKED;
        Motion step = s.teacherWalk.pose(t,Vec3.atBottomCenterOf(visit.goal),.22,clever ? 1.5 : 1.0);
        if (step != Motion.ARRIVED) return step;
        if (visit.stage == ExcursionShelterWalk.Stage.EXIT && !clever) {
            visit.stage = ExcursionShelterWalk.Stage.OUTSIDE;
            face(t,student.getEyePosition());
            return Motion.ARRIVED;
        }
        visit.stage = ExcursionShelterWalk.Stage.GREET;
        visit.goal = null;
        return Motion.MOVING;
    }

    public static void beginReturn(ServerLevel level, UUID id) {
        Trip s = trip(level);
        if (!active(s,id)) return;
        var t = teacher(level); var h = s.data.tripHorseLost ? null : horse(level);
        sample(s.data,t,h);
        s.live = s.tied = s.waitHorse = s.positioned = false;
        s.returnStall.reset();
        s.shelter = null;
        s.pastureExit = null;
        s.teacherWalk.reset(); s.horseWalk.reset();
        if (t != null) ExcursionFeet.stop(t);
        if (h != null) {
            ExcursionFeet.stop(h);
            if (!s.led && h.level() == level && atVillageReturnMark(h,s.data.pasture,true)) {
                // Pickup never happened. The return clock still verifies the original horse
                // is settled on grass before handing it back to its ordinary pasture goal.
                s.data.teacherStep = s.data.horseStep = -1;
                halt(h);
                h.leader(null);
                s.data.setDirty();
            } else h.leader(s.led && ExcursionReturnPace.withinLead(leadDistanceSquared(level,s,t,h)) ? t : null);
        }
    }

    @SubscribeEvent public static void clock(ServerTickEvent.Post event) {
        ServerLevel world = event.getServer().overworld();
        if (!event.getServer().tickRateManager().runsNormally()) {
            var paused = RUNTIME.get(world);
            if (paused != null && (paused.probeUntil != Long.MIN_VALUE || world.players().isEmpty())) closeProbe(world,paused);
            if (world.players().isEmpty()) closeStray(world);
            return;
        }
        if (world.getGameTime()%20 == 0 && !world.players().isEmpty()) maintainHorse(world);
        var s = trip(world);
        if (s == null) recoverForeignHorse(world);
        else {
            closeStray(world);
            if (!s.live) returnTick(world,s);
            else {
                var horse = horse(world);
                if (horse != null && horse.leaderId() >= 0) {
                    var tutor = teacher(world);
                    if (!s.led || s.tied || !ExcursionReturnPace.withinLead(leadDistanceSquared(world,s,tutor,horse))
                            || horse.leaderId() != tutor.getId()) horse.leader(null);
                }
            }
        }
    }
    private static void returnTick(ServerLevel world, Trip s) {
        s.returnWalkAttempt = s.returnWalkFailed = false;
        walkReturnTick(world, s);
        if (RUNTIME.get(world) == s) checkReturnRescue(world, s);
    }

    private static void walkReturnTick(ServerLevel world, Trip s) {
        var d = s.data;
        var t = d.teacherLost ? null : teacher(world); var h = d.tripHorseLost ? null : horse(world);
        if (d.repairFromCompleted && (d.completedRescue == null || !repairIdentities(world,d,d.completedRescue,t,h))) {
            closeProbe(world,s);
            d.completedRescue = null;
            d.clearTrip();
            d.checkpoint(world);
            RUNTIME.remove(world,s);
            return;
        }
        if (t != null && t.isPassenger()) t.leaveExcursionVehicle();
        if (t != null) d.teacherLast = GlobalPos.of(t.level().dimension(), ExcursionFeet.feet(t));
        if (h != null) d.horseLast = GlobalPos.of(h.level().dimension(), ExcursionFeet.feet(h));
        if (d.returnAssisted && t != null && h != null && t.level() == world && h.level() == world
                && GraduationPairRescue.safeReturnFoot(world,t,t.position()) && ExcursionFeet.standing(t) && atVillageReturnMark(h,d.pasture,true)) {
            finish(world,s,t,h);
            return;
        }
        double gap = leadDistanceSquared(world,s,t,h);
        boolean linked = ExcursionReturnPace.withinLead(gap);
        // These checks also cover the early returns while an actor is unavailable or resting.
        if (h != null && h.leaderId() >= 0 && (!linked || h.leaderId() != t.getId())) h.leader(null);
        if (!linked && s.returnMeeting != null) {
            if (h != null && h.level() == world) ExcursionFeet.stop(h);
            s.returnMeeting = null;
            s.nextMeetingCheck = 0;
            s.horseWalk.reset();
        }
        if (world.players().isEmpty()) {
            closeProbe(world,s);
            if (t != null) ExcursionFeet.stop(t);
            if (h != null) { ExcursionFeet.stop(h); h.leader(null); }
            return;
        }
        if (d.returnTicks >= RETURN_LIMIT && cappedProbe(world,s,t,h)) return;
        if (d.rest > 0) { d.rest--; d.setDirty(); return; }
        boolean finalLeasedTick = d.returnTicks < RETURN_LIMIT && ++d.returnTicks == RETURN_LIMIT;
        boolean exhausted = d.returnTicks >= RETURN_LIMIT;
        if (finalLeasedTick) {
            s.tickets.close(world);
            d.nextProbeAt = world.getGameTime() + PROBE_INTERVAL;
            // No probe here. On already ticking ground the existing fallback checks each actor
            // that would actually move; a watched horse already standing at pasture stays put.
            if (fallback(world,s,t,h)) return;
        }
        if (exhausted && (finalLeasedTick || ++s.naturalAttemptTicks > 240)) {
            // The normal walking budget stays exhausted. Between probes only naturally
            // simulated actors can keep walking.
            s.naturalAttemptTicks = 0;
            d.rest = 240;
            s.waitHorse = false;
            s.rejoinTrail = true;
            s.homeHandedOff = false;
            s.returnMeeting = null;
            s.nextMeetingCheck = 0;
            if (t != null) t.releaseExcursionMovement();
            if (h != null) { h.leader(null); ExcursionFeet.stop(h); }
            s.teacherWalk.reset(); s.horseWalk.reset();
            d.setDirty();
            return;
        }
        d.setDirty();
        if (d.teacherStep == -2) d.teacherStep=d.trail.size()-1;
        if (d.horseStep == -2) d.horseStep=d.trail.size()-1;
        if (d.teacherLost) d.teacherStep=-1;
        if (d.tripHorseLost) d.horseStep=-1;
        if (s.rejoinTrail && (d.teacherLost || t!=null) && (d.tripHorseLost || h!=null)) {
            if (t!=null) d.teacherStep=rejoin(d,t,d.teacherStep,true);
            if (h!=null) d.horseStep=rejoin(d,h,d.horseStep,false);
            s.rejoinTrail=false;
        }
        if (!d.horseHome && t!=null && d.teacherStep>=0 && t.insideHome(t.position()) && ExcursionFeet.standing(t)) d.teacherStep=-1;
        boolean pastureReady = false;
        if (!d.horseHome && h != null && h.level() == world && ExcursionFeet.ticking(h)) {
            if (atVillageReturnMark(h,d.pasture,true)) {
                d.horseStep = -1;
                pastureReady = settledAtPasture(s,h);
            } else {
                s.stillAtPasture = 0;
                if (d.horseStep == -1) d.horseStep = 0;
            }
        }
        List<GlobalPos> centres = new ArrayList<>();
        var teacherFoot = d.teacherLost || d.teacherLast == null || d.teacherLast.dimension() != world.dimension()
                ? null : t == null ? rescueLookup(world,d,true,d.returnTicks / 100L) : d.teacherLast;
        boolean foreignHorse = d.horseLast != null && d.horseLast.dimension() != world.dimension() && !d.tripHorseLost;
        boolean findForeign = foreignHorse && !exhausted && foreignLookupWindow(world);
        var horseFoot = d.horseHome && d.horseStep != 0 && h != null || d.tripHorseLost || d.horse == null || foreignHorse && !findForeign
                ? null : h == null ? rescueLookup(world,d,false,d.returnTicks / 100L) : d.horseLast;
        if (!d.horseHome) {
            if (d.teacherStep>=0) centres.add(GlobalPos.of(world.dimension(),recorded(d,d.teacherStep,true)));
            if (d.horseStep>=0 && !foreignHorse) centres.add(GlobalPos.of(world.dimension(),recorded(d,d.horseStep,false)));
            if (findForeign) centres.add(GlobalPos.of(world.dimension(),d.pasture));
        } else if (!d.teacherLost) {
            if (d.horseStep == 0) centres.add(GlobalPos.of(world.dimension(), d.pasture));
            centres.add(GlobalPos.of(world.dimension(), nextVillageStep(d)));
            centres.add(GlobalPos.of(world.dimension(), d.home));
        }
        if (!exhausted && d.returnTicks >= RETURN_LIMIT - ENDPOINT_LEAD) {
            centres.clear();
            if (!d.teacherLost) centres.add(GlobalPos.of(world.dimension(),teacherHome(d,t)));
            if (!d.horseHome && !d.tripHorseLost) centres.add(GlobalPos.of(world.dimension(),d.pasture));
            // Prove the endpoints even on a tick where both old and new feet occupy all four slots.
            if (world.getGameTime()%5 == 0) s.tickets.preprove(world,centres);
        }
        if (!exhausted && world.getGameTime()%5 == 0) s.tickets.refresh(world,teacherFoot,horseFoot,centres);
        if (foreignHorse) {
            // The same short foreign lookup window as an idle horse. Use the trip's existing
            // ticket owner so the overall cap is shared. Never renew a foreign lease all trip.
            if (findForeign && tryReturnForeign(world,d,h)) {
                d.horseStep = -1;
                s.tickets.releaseActor(world,1,teacherFoot,null);
            } else h = null;
        }
        if (d.horseHome) {
            if (d.teacherLost) { finish(world,s,t,h); return; }
            if (t == null || t.level() != world || !ExcursionFeet.ticking(t)) return;
            var home = GraduationPairRescue.returnHome(world,d,t);
            var anchor = t.getTutorAnchor();
            if (home != null && (anchor == null || anchor.dimension() != world.dimension() || !anchor.pos().equals(home))) {
                if (GraduationPairRescue.safeReturnFoot(world,t,t.position()) && ExcursionFeet.standing(t)) {
                    finish(world,s,t,h);
                } else if (!t.isConversing() && !t.isGreeting() && world.isPositionEntityTicking(home)) {
                    t.claimExcursionMovement();
                    var attempt = s.teacherWalk.move(t,home,null);
                    recordReturnAttempt(s,attempt);
                    if (attempt == Motion.ARRIVED) s.returnWalkFailed = true;
                }
                return;
            }
            if (!s.homeHandedOff) {
                t.releaseExcursionMovement();
                t.graduationJourney().resumeFromPasture();
                s.homeHandedOff = true;
            }
            boolean arrived = t.getTutorAnchor() != null && t.onGround() && t.insideHome(t.position()) && !t.graduationJourney().away();
            if (arrived) finish(world,s,t,h);
            else if (!t.isConversing() && !t.isGreeting()) {
                boolean walking = t.graduationJourney().away();
                s.returnWalkAttempt = walking || s.walkingIntoYard;
                s.returnWalkFailed = s.walkingIntoYard && !walking;
                s.walkingIntoYard = walking;
            }
            return;
        }
        if (!d.teacherLost && (t == null || t.level() != world || !ExcursionFeet.ticking(t))) return;
        if (!d.tripHorseLost && !foreignHorse && d.horse != null && (h == null || h.level() != world || !ExcursionFeet.ticking(h))) return;
        if (t != null) t.claimExcursionMovement();
        if (h != null) h.setEating(false);
        // Each actor retraces its OWN actual footsteps. Do not send a broad horse to the
        // teacher's current corner; after a witnessed timeout they may even be far apart.
        if (h != null) h.leader(linked ? t : null);
        Vec3 direction = linked && d.teacherStep >= 0 && d.horseStep >= 0 ? returnDirection(d,t) : null;
        double ahead = direction == null ? -3 : h.position().subtract(t.position()).dot(direction);
        var pace = ExcursionReturnPace.decide(gap,ahead,d.teacherStep,d.horseStep);
        s.waitHorse = pace == ExcursionReturnPace.WAIT_FOR_HORSE;
        if (!s.waitHorse && h != null && s.returnMeeting != null) finishMeeting(s,h);
        if (t!=null && d.teacherStep>=0) {
            if (s.waitHorse) halt(t);
            else d.teacherStep=takeStep(s,t,s.teacherWalk,d.teacherStep,true);
        }
        if (h!=null && d.horseStep>=0) {
            if (pace == ExcursionReturnPace.WAIT_FOR_TEACHER) halt(h);
            else if (!s.waitHorse || !linked || !approachWaitingTeacher(s,t,h,gap,ahead,direction))
                d.horseStep=takeStep(s,h,s.horseWalk,d.horseStep,false);
        }
        if (d.teacherStep<0 && d.horseStep<0 && (d.tripHorseLost || pastureReady)) {
            d.horseHome = true;
            if (h != null) { h.leader(null); h.pasture(d.pasture); halt(h); }
        }
        d.setDirty();
    }

    private static double leadDistanceSquared(ServerLevel world, Trip s, @Nullable RoxyTutorEntity t, @Nullable CaravaggioEntity h) {
        var d = s.data;
        if (t == null || h == null || d.horseHome || d.teacherLost || d.tripHorseLost
                || !s.id.equals(d.session) || !t.getUUID().equals(d.teacher) || !h.getUUID().equals(d.horse)
                || t.level() != world || h.level() != world || !ExcursionFeet.ticking(t) || !ExcursionFeet.ticking(h))
            return Double.POSITIVE_INFINITY;
        return t.distanceToSqr(h);
    }
    private static @Nullable Vec3 returnDirection(ExcursionTravelData d, RoxyTutorEntity t) {
        for (int i = d.teacherStep; i >= 0; i--) {
            var delta = Vec3.atBottomCenterOf(recorded(d,i,true)).subtract(t.position()).multiply(1,0,1);
            if (delta.horizontalDistanceSqr() >= 4) return delta.normalize();
        }
        return null;
    }

    /** Normally the horse catches up on its own footprints. At a reversal it may already be in
     * front and its next footprint may lead farther away from the waiting teacher. In that case
     * approach a nearby, horse-width checked cell behind her without consuming unwalked steps. */
    private static boolean approachWaitingTeacher(Trip s, RoxyTutorEntity t, CaravaggioEntity h,
                                                 double gap, double ahead, @Nullable Vec3 direction) {
        long now = h.level().getGameTime();
        if (s.returnMeeting == null) {
            if (direction == null || ahead < -2 || now < s.nextMeetingCheck) return false;
            int next = nextFootstep(s.data,h,s.data.horseStep,false);
            if (Vec3.atBottomCenterOf(recorded(s.data,next,false)).distanceToSqr(t.position()) < gap) return false;
            s.nextMeetingCheck = now + 12;
            s.returnMeeting = s.horseWalk.followerCell(h,t,t.position().subtract(direction.scale(2)));
            if (s.returnMeeting == null) return false;
            ExcursionFeet.stop(h);
            s.horseWalk.reset();
        } else if (now >= s.nextMeetingCheck) {
            s.nextMeetingCheck = now + 12;
            if (Vec3.atBottomCenterOf(s.returnMeeting).distanceToSqr(t.position()) > 16
                    || !((ServerLevel)h.level()).isPositionEntityTicking(s.returnMeeting)
                    || !ExcursionFeet.safe(h,s.returnMeeting)) {
                finishMeeting(s,h);
                return false;
            }
        }
        var motion = s.horseWalk.move(h,s.returnMeeting,null);
        recordReturnAttempt(s, motion);
        if (motion == Motion.BLOCKED || motion == Motion.ARRIVED) {
            finishMeeting(s,h);
            s.nextMeetingCheck = now + 12;
            return false;
        }
        return true;
    }
    private static void finishMeeting(Trip s, CaravaggioEntity h) {
        ExcursionFeet.stop(h);
        s.horseWalk.reset();
        s.returnMeeting = null;
        // Keep the durable cursor. takeStep will consume only footsteps the horse actually reaches.
    }

    private static BlockPos recorded(ExcursionTravelData d,int index,boolean teacher) {
        if (!teacher && index==0) return d.pasture;
        var step=d.trail.get(index);
        return teacher ? step.teacher() : step.horse();
    }
    private static int rejoin(ExcursionTravelData d,Mob actor,int index,boolean teacher) {
        if (index<0) return index;
        double best=actor.position().distanceToSqr(Vec3.atBottomCenterOf(recorded(d,index,teacher)));
        int match=index;
        for (int i=index-1;i>=0;i--) {
            double distance=actor.position().distanceToSqr(Vec3.atBottomCenterOf(recorded(d,i,teacher)));
            if (distance<best && distance<=16) { match=i; best=distance; }
        }
        return match;
    }
    private static int nextFootstep(ExcursionTravelData d,Mob actor,int index,boolean teacher) {
        if (index>0 && ExcursionFeet.standing(actor))
            while (index>0 && actor.position().distanceToSqr(Vec3.atBottomCenterOf(recorded(d,index,teacher)))<=1.75*1.75)
                index--;
        return index;
    }
    private static int takeStep(Trip trip,Mob actor,ExcursionWalker walker,int index,boolean teacher) {
        var d=trip.data;
        index=nextFootstep(d,actor,index,teacher);
        BlockPos goal=recorded(d,index,teacher);
        if (index==0) {
            if (atVillageReturnMark(actor,goal,!teacher)) {
                ExcursionFeet.stop(actor);
                walker.reset();
                return -1;
            }
            var alternative=teacher ? trip.teacherVillageMark : trip.horseVillageMark;
            Motion progress=walker.move(actor,alternative==null ? goal : alternative,null);
            recordReturnAttempt(trip, progress);
            if (progress == Motion.ARRIVED && !atVillageReturnMark(actor,goal,!teacher)) trip.returnWalkFailed = true;
            if (progress==Motion.ARRIVED || progress==Motion.BLOCKED && actor.level().getGameTime()%20==0) {
                // A path can finish on the wrong side of the destination tile (e.g. farmland
                // beside grass). Only the actual safe village/grass test above can release it.
                BlockPos replacement=villageAlternative(actor,goal,!teacher,trip.pastureRetry++);
                if (teacher) trip.teacherVillageMark=replacement; else trip.horseVillageMark=replacement;
                walker.reset();
            }
            return 0;
        }
        Motion motion=walker.move(actor,goal,null);
        recordReturnAttempt(trip, motion);
        if (motion==Motion.ARRIVED) { walker.reset(); return index-1; }
        if (motion==Motion.BLOCKED && actor.level().getGameTime()%20==0) {
            for (int i=Math.max(0,index-5); i<index;i++) {
                if (ExcursionWalker.canReachFootstep(actor,recorded(d,i,teacher))) { walker.reset(); return i; }
            }
            walker.reset();
        }
        return index;
    }

    private static void recordReturnAttempt(Trip trip, Motion motion) {
        if (motion != Motion.WAITING) trip.returnWalkAttempt = true;
        if (motion == Motion.BLOCKED) trip.returnWalkFailed = true;
    }

    private static @Nullable BlockPos villageAlternative(Mob actor,BlockPos original,boolean grazing,int probe) {
        for (int i=0;i<SIDES.length;i++) {
            int[] offset=SIDES[Math.floorMod(probe+i,SIDES.length)];
            BlockPos target=ExcursionWalker.floor(actor,original.offset(offset[0],0,offset[1]));
            if (target==null || Math.abs(target.getY()-original.getY())>1 || ExcursionFeet.near(actor,target)) continue;
            if (!grazing || actor.level().getBlockState(target.below()).is(Blocks.GRASS_BLOCK)) return target;
        }
        return null;
    }

    /** Village handoff is a safe local area. A full-height step or the native wide-node
     * stopping tolerance at the very edge is not a reason to retry the historical centre.
     * This is never used for the tree tether, healing proximity, or the courtyard home test. */
    static boolean atVillageReturnMark(Mob actor,BlockPos recorded,boolean grazing) {
        if (Math.abs(actor.getY()-recorded.getY())>1.45
                || Math.hypot(actor.getX()-recorded.getX()-.5,actor.getZ()-recorded.getZ()-.5)>2.5
                || !ExcursionFeet.standing(actor)) return false;
        if (!grazing) return true;
        var feet = ExcursionFeet.feet(actor);
        // A wide horse climbing from adjacent farmland can cross the X/Z boundary
        // while its actual feet are still 1/16 below the full grass surface.
        return Math.abs(actor.getY() - feet.getY()) < .001 && actor.level().getBlockState(feet.below()).is(Blocks.GRASS_BLOCK);
    }

    private static BlockPos nextVillageStep(ExcursionTravelData d) {
        if (d.yardRoad.isEmpty() || d.teacherLast == null) return d.home;
        int nearest = 0;
        for (int i=1; i<d.yardRoad.size(); i++)
            if (d.yardRoad.get(i).distSqr(d.teacherLast.pos()) < d.yardRoad.get(nearest).distSqr(d.teacherLast.pos())) nearest = i;
        // Prefer the next distinct chunk actually traversed in S1 over many nearby footsteps
        // in the current chunk, so S1 can plan its next local leg even with a distant observer.
        BlockPos here = d.teacherLast.pos();
        var chunk = new net.minecraft.world.level.ChunkPos(here);
        for (int i=nearest; i>=0; i--)
            if (!new net.minecraft.world.level.ChunkPos(d.yardRoad.get(i)).equals(chunk)) return d.yardRoad.get(i);
        return d.home;
    }

    private static boolean naturallyHotHomes(ServerLevel world, Vec3 tutorHome, Vec3 horsePasture) {
        return naturallySimulated(world, BlockPos.containing(tutorHome)) && naturallySimulated(world, BlockPos.containing(horsePasture));
    }

    private static boolean naturallySimulated(ServerLevel world, BlockPos feet) {
        ChunkPos chunk = new ChunkPos(feet);
        if (!world.isPositionEntityTicking(feet) || !world.areEntitiesLoaded(chunk.toLong())) return false;
        if (world.getForcedChunks().contains(chunk.toLong()) || world.getChunkSource().chunkMap.getDistanceManager().shouldForceTicks(chunk.toLong())) return true;
        int spawnRadius = world.getGameRules().getInt(net.minecraft.world.level.GameRules.RULE_SPAWN_CHUNK_RADIUS);
        if (spawnRadius > 0 && chunk.getChessboardDistance(new ChunkPos(world.getLevelData().getSpawnPos())) < spawnRadius) return true;
        int distance = world.getServer().getPlayerList().getSimulationDistance();
        boolean spectators = world.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_SPECTATORSGENERATECHUNKS);
        return world.players().stream().anyMatch(p -> !p.isRemoved() && (!p.isSpectator() || spectators)
                && chunk.getChessboardDistance(p.chunkPosition()) <= distance);
    }

    private static void checkReturnRescue(ServerLevel world, Trip s) {
        var d = s.data;
        var tutor = d.teacherLost ? null : teacher(world);
        var horse = d.tripHorseLost ? null : horse(world);
        if (!s.returnWalkAttempt || tutor == null || horse == null || tutor.isConversing() || tutor.isGreeting()
                || !returnStallSource(world,tutor,d.teacher) || !returnStallSource(world,horse,d.horse)
                || tutor.getLeashData() != null || horse.getLeashData() != null && horse.getLeashHolder() != tutor
                || horse.leaderId() >= 0 && horse.leaderId() != tutor.getId()) {
            s.returnStall.pause();
            return;
        }
        if (!s.returnStall.observe(world.getGameTime(), tutor.position(), horse.position(), s.returnWalkFailed)) return;
        BlockPos homeAnchor = GraduationPairRescue.returnHome(world, d, tutor);
        if (homeAnchor == null || !naturallySimulated(world, homeAnchor) || !naturallySimulated(world, d.pasture)) return;
        var homes = assistedVillageSites(world, tutor, homeAnchor, true);
        var pasture = assistedVillageSites(world, horse, d.pasture, false);
        GraduationPairRescue.Prepared plan = null;
        for (Vec3 home : homes) {
            var teacherBody = tutor.getDimensions(tutor.getPose()).makeBoundingBox(home);
            for (Vec3 grass : pasture) {
                if (teacherBody.intersects(horse.getDimensions(horse.getPose()).makeBoundingBox(grass))) continue;
                plan = GraduationPairRescue.prepareReturn(world, s.id, tutor, horse, home, grass);
                if (plan != null) break;
            }
            if (plan != null) break;
        }
        if (plan == null || !GraduationPairRescue.move(plan)) return;
        if (!GraduationPairRescue.safeReturnFoot(world,tutor,tutor.position()) || !ExcursionFeet.standing(tutor)
                || !atVillageReturnMark(horse, d.pasture, true)) return;
        tutor.releaseExcursionMovement();
        tutor.graduationJourney().resumeFromPasture();
        horse.leader(null);
        horse.pasture(d.pasture);
        d.horseStep = -1;
        d.horseHome = true;
        finish(world, s, tutor, horse);
    }

    static boolean returnStallSource(ServerLevel world, Mob actor, UUID original) {
        if (actor.level() != world || actor.isNoAi() || !originalForFallback(actor,original)) return false;
        if (ExcursionFeet.standing(actor)) return true;
        if (!meetingAreaTicking(actor)) return false;
        // These are origins for a stalled return only. Both destination footprints must still pass the dry landing checks.
        if (actor.onClimbable()) return true;
        AABB body = actor.getBoundingBox().deflate(.001);
        BlockPos first = BlockPos.containing(body.minX,body.minY,body.minZ);
        BlockPos last = BlockPos.containing(Math.nextDown(body.maxX),Math.nextDown(body.maxY),Math.nextDown(body.maxZ));
        for (BlockPos at : BlockPos.betweenClosed(first,last)) {
            var state = world.getBlockState(at);
            // Vanilla horses cannot climb; a flank can still be caught against the ladder or vine.
            if (state.is(net.minecraft.tags.BlockTags.CLIMBABLE)) {
                for (AABB part : state.getShape(world,at).toAabbs())
                    if (body.intersects(part.move(at))) return true;
            }
            if (state.is(Blocks.POWDER_SNOW)) return true;
            var fluid = state.getFluidState();
            if ((actor.isInWater() && fluid.is(net.minecraft.tags.FluidTags.WATER) || actor.isInLava() && fluid.is(net.minecraft.tags.FluidTags.LAVA))
                    && at.getY()+fluid.getHeight(world,at) > body.minY) return true;
        }
        return false;
    }

    private static List<Vec3> assistedVillageSites(ServerLevel world, Mob actor, BlockPos centre, boolean tutor) {
        List<Vec3> sites = new ArrayList<>();
        boolean atAnchor = tutor || atVillageReturnMark(actor,centre,true);
        if (atAnchor && naturallySimulated(world,actor.blockPosition()) && GraduationPairRescue.safeReturnFoot(world,actor,actor.position()))
            sites.add(actor.position());
        int reach = tutor ? 5 : 2;
        for (int radius = 0; radius <= reach; radius++) for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
            if (Math.max(Math.abs(dx), Math.abs(dz)) != radius || !tutor && dx*dx + dz*dz > 6.25) continue;
            BlockPos column = centre.offset(dx, 0, dz);
            for (int dy : new int[]{0, 1, -1}) {
                BlockPos at = column.above(dy);
                if (!naturallySimulated(world, at)) continue;
                Vec3 p = ExcursionFeet.surface(world, actor, at);
                if (p == null || !tutor && (!world.getBlockState(at.below()).is(Blocks.GRASS_BLOCK) || Math.abs(p.y-at.getY()) >= .001)) continue;
                if (!sites.contains(p) && GraduationPairRescue.safeReturnFoot(world,actor,p)) sites.add(p);
            }
        }
        return sites;
    }

    private static boolean fallback(ServerLevel world, Trip s, @Nullable RoxyTutorEntity t, @Nullable CaravaggioEntity h) {
        var d = s.data;
        if ((!d.teacherLost && (t == null || t.level()!=world || !originalForFallback(t,d.teacher)))
                || (!d.tripHorseLost && (h == null || !originalForFallback(h,d.horse)))) return false;
        BlockPos home = teacherHome(d,t);
        boolean moveTeacher=t!=null && !(t.insideHome(t.position()) && ExcursionFeet.standing(t));
        boolean moveHorse=h!=null && (h.level()!=world || !atVillageReturnMark(h,d.pasture,true));
        Vec3 teacherSite = moveTeacher ? unseenDestination(world,t,home,true) : null;
        var reserved = teacherSite == null ? null : t.getDimensions(t.getPose()).makeBoundingBox(teacherSite);
        Vec3 horseSite = moveHorse ? unseenDestination(world,h,d.pasture,false,reserved) : null;
        if (moveTeacher && teacherSite==null || moveHorse && horseSite==null) return false;
        if (moveHorse && !h.returnSameHorse(world,horseSite)) return false;
        if (moveTeacher) {
            t.releaseExcursionMovement();
            t.moveTo(teacherSite);
            t.setDeltaMovement(Vec3.ZERO);
            t.setOnGround(true);
            t.graduationJourney().resumeFromPasture();
        }
        if (h != null) {
            h.leader(null);
            h.pasture(d.pasture);
            d.horseLast = GlobalPos.of(h.level().dimension(),ExcursionFeet.feet(h));
        }
        d.horseStep = -1;
        d.horseHome = true;
        finish(world,s,t,h);
        return true;
    }
    private static BlockPos teacherHome(ExcursionTravelData d, @Nullable RoxyTutorEntity t) {
        return t == null || t.getTutorAnchor() == null ? d.home : t.getTutorAnchor().pos();
    }
    private static boolean originalForFallback(Mob actor, @Nullable UUID id) {
        return actor.level() instanceof ServerLevel level && actor.isAlive() && !actor.isRemoved() && !actor.isPassenger()
                && !actor.isVehicle() && actor.getUUID().equals(id) && level.getEntity(id) == actor
                && level.isPositionEntityTicking(actor.blockPosition());
    }

    private static boolean unobserved(ServerLevel world, ExcursionTravelData d, @Nullable RoxyTutorEntity t, @Nullable CaravaggioEntity h) {
        if (!d.teacherLost && (sourceSeen(world,d.teacherLast,t)
                || t == null && rescueSourceSeen(world,d,true) || seen(world,Vec3.atBottomCenterOf(teacherHome(d,t)),8))) return false;
        return d.tripHorseLost || d.horseHome && h != null && h.level() == world && atVillageReturnMark(h,d.pasture,true)
                || (!sourceSeen(world,d.horseLast,h) && !(h == null && rescueSourceSeen(world,d,false))
                && !seen(world,Vec3.atBottomCenterOf(d.pasture),8));
    }

    private static boolean rescueSourceSeen(ServerLevel world, ExcursionTravelData d, boolean tutor) {
        if (d.outboundBreak == null && d.returnBreak == null && d.shelterHorseBreak == null) return false;
        return d.searchFeet(world,tutor).stream().anyMatch(p -> sourceSeen(world,p,null));
    }

    private static @Nullable GlobalPos rescueLookup(ServerLevel world, ExcursionTravelData d, boolean tutor, long interval) {
        GlobalPos last = tutor ? d.teacherLast : d.horseLast;
        if (d.outboundBreak == null && d.returnBreak == null && d.shelterHorseBreak == null
                || last != null && last.dimension() != world.dimension()) return last;
        var candidates = d.searchFeet(world,tutor);
        if (candidates.isEmpty()) return last;
        // An indexed original wins immediately. Otherwise let the existing bounded leases check each possible section.
        int first = Math.floorMod(interval,candidates.size());
        for (int i = 0; i < candidates.size(); i++) {
            var next = candidates.get((first+i)%candidates.size());
            if (!sectionReady(world,next)) return next;
        }
        return candidates.get(first);
    }
    private static boolean sourceSeen(ServerLevel world, @Nullable GlobalPos last, @Nullable Mob actor) {
        if (last == null) return true;
        var level = world.getServer().getLevel(last.dimension());
        return level == null || seen(level,Vec3.atBottomCenterOf(last.pos()),1)
                || actor != null && seen((ServerLevel)actor.level(),actor.position());
    }

    private static void closeProbe(ServerLevel world, Trip s) {
        s.probeUntil = Long.MIN_VALUE;
        s.probeLeased = false;
        if (s.teacherHeldForProbe != null) {
            s.teacherHeldForProbe.releaseExcursionMovement();
            s.teacherHeldForProbe = null;
        }
        s.tickets.close(world);
    }

    /** At most one short, unseen lookup per saved cooldown. No asynchronous callback owns a lease. */
    private static boolean cappedProbe(ServerLevel world, Trip s, @Nullable RoxyTutorEntity t, @Nullable CaravaggioEntity h) {
        var d = s.data;
        long now = world.getGameTime();
        if (s.probeUntil == Long.MIN_VALUE) {
            if (s.tickets.count() != 0) s.tickets.close(world);
            if (d.nextProbeAt > now) {
                if (d.nextProbeAt - now > PROBE_INTERVAL) { d.nextProbeAt = now + PROBE_INTERVAL; d.setDirty(); }
                return false;
            }
            // Seeing either end skips this whole opportunity, including across a restart.
            d.nextProbeAt = now + PROBE_INTERVAL;
            d.setDirty();
            if (!unobserved(world,d,t,h)) return false;
            s.probeUntil = now + PROBE_WINDOW;
        } else if (now >= s.probeUntil || !unobserved(world,d,t,h)) {
            closeProbe(world,s);
            return true;
        }
        // A probe is for identification and endpoint checks, not ticket-assisted walking.
        if (t != null && t.level() == world) {
            if (!t.underExcursionControl()) {
                t.claimExcursionMovement();
                s.teacherHeldForProbe = t;
            }
            ExcursionFeet.stop(t);
        }
        if (h != null) ExcursionFeet.stop(h);
        List<GlobalPos> points = new ArrayList<>(4);
        long interval = Math.floorDiv(d.nextProbeAt, PROBE_INTERVAL);
        if (!d.teacherLost) {
            var hint = t == null ? rescueLookup(world,d,true,interval) : d.teacherLast;
            if (hint == null || hint.dimension()!=world.dimension()) { closeProbe(world,s); return true; }
            if (t == null && sectionReady(world,hint)) { closeProbe(world,s); return true; }
            points.add(hint);
            points.add(GlobalPos.of(world.dimension(),teacherHome(d,t)));
        }
        if (!d.tripHorseLost && (!d.horseHome || h == null || h.level() != world || !atVillageReturnMark(h,d.pasture,true))) {
            var hint = h == null ? rescueLookup(world,d,false,interval) : d.horseLast;
            if (d.horse == null || hint == null) { closeProbe(world,s); return true; }
            if (h == null && sectionReady(world,hint)) { closeProbe(world,s); return true; }
            points.add(hint);
            points.add(GlobalPos.of(world.dimension(),d.pasture));
        }
        if (points.isEmpty()) { finish(world,s,t,h); return true; }
        var proof = s.tickets.probe(world,points);
        if (proof == ExcursionChunkProofs.Status.ABSENT) { closeProbe(world,s); return true; }
        if (proof == ExcursionChunkProofs.Status.PENDING) return true;
        if (!s.probeLeased) {
            // A slow asynchronous proof holds no tickets. Give the actual first lease its
            // own single bounded interval for chunk and entity storage to become ready.
            s.probeLeased = true;
            s.probeUntil = now + PROBE_WINDOW;
        }
        for (var point : points) if (!sectionReady(world,point)) return true;
        // The sections are now actually resident. Missing UUIDs or unsafe sources/landings are
        // failed checks, not reasons to keep the player-independent leases alive.
        var loadedTeacher = d.teacherLost ? null : teacher(world);
        var loadedHorse = d.tripHorseLost ? null : horse(world);
        if (!unobserved(world,d,loadedTeacher,loadedHorse) || !fallback(world,s,loadedTeacher,loadedHorse)) closeProbe(world,s);
        return true;
    }
    private static boolean sectionReady(ServerLevel world, GlobalPos point) {
        var level = world.getServer().getLevel(point.dimension());
        return level != null && ExcursionReturnTickets.entityTicking(level,point)
                && level.areEntitiesLoaded(new ChunkPos(point.pos()).toLong());
    }
    static @Nullable Vec3 unseenDestination(ServerLevel world, Mob actor, BlockPos centre, boolean teacher) {
        return unseenDestination(world,actor,centre,teacher,null);
    }
    private static @Nullable Vec3 unseenDestination(ServerLevel world, Mob actor, BlockPos centre, boolean teacher,
                                                    @Nullable AABB reserved) {
        var original=(ServerLevel)actor.level();
        if (!ExcursionFeet.standing(actor) || actor.isVehicle()
                || !original.noCollision(actor,actor.getBoundingBox()) || seen(original,actor.position())) return null;
        for (int radius=0; radius<=5; radius++) for (int dx=-radius;dx<=radius;dx++) for (int dz=-radius;dz<=radius;dz++) {
            if (Math.max(Math.abs(dx),Math.abs(dz))!=radius) continue;
            var pos = centre.offset(dx,0,dz);
            if (!world.isPositionEntityTicking(pos) || (teacher && !((RoxyTutorEntity)actor).insideHome(Vec3.atBottomCenterOf(pos)))) continue;
            var point = ExcursionFeet.surface(world,actor,pos);
            if (point == null || seen(world,point) || !teacher && (Math.hypot(point.x-centre.getX()-.5, point.z-centre.getZ()-.5) > 2.5
                    || Math.abs(point.y-centre.getY()) > 1.45)) continue;
            var box = actor.getDimensions(actor.getPose()).makeBoundingBox(point);
            if ((reserved == null || !reserved.intersects(box)) && world.noCollision(actor,box)
                    && world.getEntities(actor,box,e -> e.isAlive() && !e.isSpectator()).isEmpty()
                    && (teacher || world.getBlockState(pos.below()).is(Blocks.GRASS_BLOCK))) return point;
        }
        return null;
    }
    private static boolean seen(ServerLevel world, Vec3 where) {
        return seen(world,where,0);
    }
    private static boolean seen(ServerLevel world, Vec3 where, double margin) {
        double range = Math.max(96,(world.getServer().getPlayerList().getViewDistance()+2)*16.0) + margin;
        return world.players().stream().anyMatch(p -> Math.hypot(p.getX()-where.x,p.getZ()-where.z) <= range);
    }
    private static boolean settledAtPasture(Trip s, CaravaggioEntity horse) {
        halt(horse);
        if (s.lastPastureTick != horse.tickCount) {
            s.stillAtPasture = s.lastPastureTick == horse.tickCount - 1 ? Math.min(3,s.stillAtPasture + 1) : 1;
            s.lastPastureTick = horse.tickCount;
        }
        return s.stillAtPasture >= 3;
    }
    private static void finish(ServerLevel world, Trip s, @Nullable RoxyTutorEntity t, @Nullable CaravaggioEntity h) {
        var d = s.data;
        if (!d.teacherLost && !d.tripHorseLost) {
            if (t == null || h == null || t.level() != world || h.level() != world
                    || !originalForFallback(t, d.teacher) || !originalForFallback(h, d.horse)) return;
            if (!atVillageReturnMark(h, d.pasture, true)) {
                s.stillAtPasture = 0;
                if (d.horseHome && h.withinGrazingRange(d.pasture)) {
                    // The original was already released. Correct a local graze or nudge on foot,
                    // while the tutor stays home and the lead stays off.
                    if (d.horseStep != 0) {
                        ExcursionFeet.stop(h);
                        s.horseWalk.reset();
                    }
                    d.horseStep = 0;
                    // Reclaiming the walk disables vanilla's grazing timer. Clear an existing
                    // eating pose too, or the horse can stay immobile throughout the correction.
                    h.setEating(false);
                    if (ExcursionFeet.ticking(h)) takeStep(s,h,s.horseWalk,0,false);
                } else {
                    d.horseHome = false;
                    d.horseStep = 0;
                    s.homeHandedOff = false;
                }
                d.setDirty();
                return;
            }
            if (d.horseHome && d.horseStep == 0 && !settledAtPasture(s,h)) return;
            BlockPos homeGoal = GraduationPairRescue.returnHome(world,d,t);
            var anchor = t.getTutorAnchor();
            boolean useCheckedFoot = d.returnAssisted || anchor == null || anchor.dimension() != world.dimension()
                    || !anchor.pos().equals(homeGoal);
            boolean home = useCheckedFoot ? GraduationPairRescue.safeReturnFoot(world,t,t.position()) : t.insideHome(t.position());
            if (!home || !ExcursionFeet.standing(t)) return;
            if (d.returnAssisted || d.repairFromCompleted) {
                t.getPersistentData().putUUID(RETURN_STAMP,s.id);
                h.getPersistentData().putUUID(RETURN_STAMP,s.id);
                if (d.returnAssisted) d.rememberAssistedReturn(world,homeGoal);
            }
            if (d.returnAssisted && d.student != null) {
                long now = world.getGameTime();
                if (now < s.retryArrivalMailAt && s.retryArrivalMailAt - now <= 100) return;
                if (!GraduationAssistNotices.returned(world, d.student, s.id)) {
                    s.retryArrivalMailAt = now + 100;
                    return;
                }
            }
        }
        if (t != null) t.releaseExcursionMovement();
        if (h != null) h.leader(null);
        closeProbe(world,s);
        boolean rescued = d.returnAssisted || d.repairFromCompleted;
        if (d.returnAssisted && t != null && h != null && !d.teacherLost && !d.tripHorseLost)
            JoblessReincarnation.LOGGER.info("Graduation assisted village return trip={} tutor={} at {} horse={} at {} anchor={} pasture={}",
                    s.id,t.getUUID(),t.position(),h.getUUID(),h.position(),teacherHome(d,t),d.pasture);
        s.data.clearTrip();
        if (rescued) d.checkpoint(world);
        RUNTIME.remove(world,s);
    }

    private static boolean laterTrip(@Nullable Entity actor, UUID trip) {
        return actor != null && actor.getPersistentData().hasUUID(TRIP_STAMP)
                && !trip.equals(actor.getPersistentData().getUUID(TRIP_STAMP));
    }

    private static boolean repairIdentities(ServerLevel world, ExcursionTravelData d, ExcursionTravelData.CompletedRescue r,
                                            @Nullable RoxyTutorEntity tutor, @Nullable CaravaggioEntity horse) {
        var village = BuenaVillageData.get(world);
        if (village == null || village.plan() == null || !r.village().equals(village.plan().id) || !r.village().equals(d.village)
                || !r.tutor().equals(village.residents().get("roxy_tutor")) || !r.horse().equals(d.horse) || !r.pasture().equals(d.pasture)
                || laterTrip(tutor,r.trip()) || laterTrip(horse,r.trip())) return false;
        if (tutor == null) return true;
        var anchor = tutor.getTutorAnchor();
        return anchor == null || anchor.dimension() == world.dimension() && anchor.pos().equals(r.home());
    }

    private static boolean staleAtRecordedFoot(@Nullable Mob actor, UUID id, UUID trip, List<BlockPos> feet) {
        if (actor == null || !actor.isAlive() || actor.isRemoved() || !actor.getUUID().equals(id)
                || actor.getPersistentData().hasUUID(RETURN_STAMP) && trip.equals(actor.getPersistentData().getUUID(RETURN_STAMP))) return false;
        return feet.contains(actor.blockPosition()) || feet.contains(ExcursionFeet.feet(actor));
    }

    private static boolean atCompletedHome(RoxyTutorEntity tutor, ExcursionTravelData.CompletedRescue r) {
        return tutor.insideHome(tutor.position()) || tutor.position().distanceToSqr(r.jump().teacherTo()) < .01 && ExcursionFeet.standing(tutor);
    }

    /** A saved entity can predate the world record which already retired its physically verified return. */
    private static void reconcileCompletedReturn(ServerLevel world, ExcursionTravelData d) {
        var r = d.completedRescue;
        var t = world.getEntity(r.tutor()) instanceof RoxyTutorEntity tutor ? tutor : null;
        var h = world.getEntity(r.horse()) instanceof CaravaggioEntity horse ? horse : null;
        boolean staleTutor = staleAtRecordedFoot(t,r.tutor(),r.trip(),r.tutorPositions()) && !atCompletedHome(t,r);
        boolean staleHorse = staleAtRecordedFoot(h,r.horse(),r.trip(),r.horsePositions()) && !atVillageReturnMark(h,r.pasture(),true);
        if ((!staleTutor && !staleHorse) || !repairIdentities(world,d,r,t,h)) return;
        if (t != null && !staleTutor && !atCompletedHome(t,r) || h != null && !staleHorse && !atVillageReturnMark(h,r.pasture(),true)) return;
        d.reopenAssistedReturn(world,r);
        if (t != null) d.teacherLast = GlobalPos.of(world.dimension(),ExcursionFeet.feet(t));
        if (h != null) d.horseLast = GlobalPos.of(world.dimension(),ExcursionFeet.feet(h));
        d.checkpoint(world);
    }

    private static void recoverForeignHorse(ServerLevel world) {
        var d = ExcursionTravelData.existing(world);
        // Recover an externally misplaced original by its last actual dimension and section, even
        // if that section has since unloaded. Release the short lookup window between retries.
        if (d == null || d.horse == null || d.horseLast == null || d.horseLast.dimension() == Level.OVERWORLD
                || d.pasture == null || !foreignLookupWindow(world)) {
            closeStray(world);
            return;
        }
        if (world.getGameTime()%5 != 0) return;
        var tickets = STRAY.computeIfAbsent(world,ignored -> new ExcursionReturnTickets(d.horse));
        tickets.refresh(world,null,d.horseLast,List.of(GlobalPos.of(world.dimension(),d.pasture)));
        if (tryReturnForeign(world,d,horse(world))) closeStray(world);
    }
    private static boolean foreignLookupWindow(ServerLevel world) {
        return !world.players().isEmpty() && Math.floorMod(world.getGameTime(),600L)<200;
    }
    private static boolean tryReturnForeign(ServerLevel world, ExcursionTravelData d, @Nullable CaravaggioEntity h) {
        if (h == null || h.level() == world || !originalForFallback(h,d.horse)) return false;
        var spot = unseenDestination(world,h,d.pasture,false);
        if (spot != null && h.returnSameHorse(world,spot)) {
            d.horseLast = GlobalPos.of(world.dimension(), ExcursionFeet.feet(h));
            d.setDirty();
            return true;
        }
        return false;
    }
    private static void closeStray(ServerLevel level) {
        var tickets = STRAY.remove(level);
        if (tickets != null) tickets.close(level);
    }
    @SubscribeEvent public static void left(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        Entity actor = event.getEntity();
        if (!(actor instanceof RoxyTutorEntity || actor instanceof CaravaggioEntity)) return;
        var d = ExcursionTravelData.existing(level);
        if (d == null) return;
        var reason = actor.getRemovalReason();
        boolean gone = reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED;
        var at = GlobalPos.of(level.dimension(),ExcursionFeet.feet((Mob)actor));
        if (actor instanceof CaravaggioEntity h && h.getUUID().equals(d.horse)) {
            d.horseLast = at;
            h.leader(null);
            if (gone) {
                if (d.session != null) d.tripHorseLost = true;
                d.horse = null;
                d.respawnDay = Math.floorDiv(level.getServer().overworld().getDayTime(),24_000)+1;
            }
            d.setDirty();
        } else if (actor.getUUID().equals(d.teacher)) {
            var companion = horse(level);
            if (companion != null && companion.level() == level && companion.leaderId() == actor.getId())
                companion.leader(null);
            d.teacherLast = at;
            if (gone) d.teacherLost = true;
            d.setDirty();
        } else return;
        if (reason == Entity.RemovalReason.CHANGED_DIMENSION || gone) {
            var world = level.getServer().overworld();
            boolean wasHorse = actor instanceof CaravaggioEntity;
            if (wasHorse) closeStray(world);
            var s = RUNTIME.get(world);
            if (s != null && s.data == d) {
                if (s.probeUntil != Long.MIN_VALUE) { closeProbe(world,s); return; }
                int otherStep = wasHorse ? d.teacherStep : d.horseStep;
                GlobalPos otherNext = otherStep >= 0 ? GlobalPos.of(world.dimension(),recorded(d,otherStep,wasHorse)) : null;
                if (wasHorse && d.horseHome && !d.teacherLost && d.teacherLast != null)
                    otherNext = GlobalPos.of(world.dimension(),nextVillageStep(d));
                s.tickets.releaseActor(world,wasHorse ? 1 : 0,wasHorse ? d.teacherLast : d.horseLast,otherNext);
            }
        }
    }
    static void horseAdded(CaravaggioEntity h) {
        if (!(h.level() instanceof ServerLevel level)) return;
        var d = ExcursionTravelData.existing(level);
        if (d != null && h.getUUID().equals(d.horse)) {
            d.horseLast = GlobalPos.of(level.dimension(), ExcursionFeet.feet(h));
            if (d.pasture != null) h.pasture(d.pasture);
            d.setDirty();
        }
    }
    static void teacherAdded(RoxyTutorEntity t) {
        if (!(t.level() instanceof ServerLevel level)) return;
        var d = ExcursionTravelData.existing(level);
        if (d != null && d.session != null && !d.teacherLost && t.getUUID().equals(d.teacher)) {
            d.teacherLast = GlobalPos.of(level.dimension(), ExcursionFeet.feet(t));
            if (!d.horseHome && d.rest == 0) t.claimExcursionMovement();
            d.setDirty();
        }
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void protect(PlayerInteractEvent.EntityInteract event) {
        if (event.getTarget() instanceof CaravaggioEntity) {
            event.setCancellationResult(InteractionResult.sidedSuccess(event.getLevel().isClientSide));
            event.setCanceled(true);
        }
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void protectSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (event.getTarget() instanceof CaravaggioEntity) {
            event.setCancellationResult(InteractionResult.sidedSuccess(event.getLevel().isClientSide));
            event.setCanceled(true);
        }
    }
    public static void unload(ServerLevel level) {
        closeStray(level);
        ExcursionChunkProofs.forget(level);
        Trip s = RUNTIME.remove(level);
        if (s != null) {
            closeProbe(level,s);
            var t = teacher(level); var h = horse(level);
            if (t != null) t.releaseExcursionMovement();
            if (h != null) h.leader(null);
        }
    }
    static int returnTicketCount(ServerLevel world) {
        Trip s = RUNTIME.get(world);
        var stray = STRAY.get(world);
        return (s == null ? 0 : s.tickets.count()) + (stray == null ? 0 : stray.count());
    }
    @SubscribeEvent public static void levelGone(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel world) {
            if (world.dimension() == Level.OVERWORLD) unload(world);
            else {
                var main = world.getServer().overworld();
                ExcursionChunkProofs.forget(world);
                var d = ExcursionTravelData.existing(main);
                if (d != null && d.horseLast != null && d.horseLast.dimension() == world.dimension()) {
                    closeStray(main);
                    var active = RUNTIME.get(main);
                    if (active != null) {
                        if (active.probeUntil != Long.MIN_VALUE) closeProbe(main,active);
                        else active.tickets.releaseActor(main,1,d.teacherLast,null);
                    }
                }
            }
        }
    }
    @SubscribeEvent public static void stopping(ServerStoppingEvent event) { unload(event.getServer().overworld()); }
    private ExcursionTravel() {}
}
