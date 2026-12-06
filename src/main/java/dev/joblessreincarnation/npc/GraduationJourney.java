package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A reversible journey by the existing village resident, with vanilla ground navigation for every step. */
public final class GraduationJourney extends Goal {
    // The yard's east opening is always passable in V01. Its south entrance has a fence gate.
    // Targets straddle the square's well, letting vanilla navigate its actual collision blocks.
    private static final int[][] STOPS = {
        {95,49}, {103,49}, {104,60}, {88,64}, {88,77}, {88,87}, {88,101},
        {88,114}, {88,127}, {88,140}, {88,153}, {88,166}, {88,175}
    };
    private static final int LAST = STOPS.length;
    private static final int LEG_RANGE = 20;
    private static final int STALL_TICKS = 32, MAX_RETRY_TICKS = 160;
    private static final int DELAY_TICKS = 400;
    private static final int RETURN_STALL_TICKS = 600, RETURN_COOLDOWN_TICKS = 240;
    private static final String ROAD_TAG = "JR_GraduationRoad";
    private static final String DEPARTED_TAG = "JR_GraduationDeparted";
    private static final Map<BuenaVillagePlan, BuenaVillageLayout> VERIFIED = new WeakHashMap<>();
    private static final Map<BuenaVillagePlan, UUID> TUTOR_IDS = new WeakHashMap<>();
    private static final Map<ResourceManager,Set<BuenaVillageLayout.Version>> BROKEN_LAYOUTS = new WeakHashMap<>();

    private final RoxyTutorEntity teacher;
    private final TutorHomeTargets homeTargets = new TutorHomeTargets();
    @Nullable private TutorCourtyard courtyard;
    private int nextYardCheck, withoutProgress;
    private double closestGate = Double.POSITIVE_INFINITY;
    private int returnIdle, returnRetryAt, furthestReturnLeg = -1;
    private double closestHome = Double.POSITIVE_INFINITY;
    private boolean usingOtherEntrance, enteredYard;
    private final Map<BlockPos, Integer> blocked = new LinkedHashMap<>();
    private final BlockPos.MutableBlockPos probePos = new BlockPos.MutableBlockPos();
    private BlockPos[] road = {};
    private final List<BlockPos> villageFootsteps = new ArrayList<>();
    private boolean away;
    private boolean outbound;
    private int reached = -1, target = -1;
    @Nullable private BlockPos targetBlock, nextNode;
    private Vec3 progressFrom = Vec3.ZERO;
    private int progressAt, retryAt, failures, probe;
    private int checkStandingAt;
    private double standingY = Double.NaN;
    private boolean departed;

    GraduationJourney(RoxyTutorEntity teacher) {
        this.teacher = teacher;
        setFlags(EnumSet.of(Flag.MOVE));
    }

    /** Vanilla normally decides the route. Only nodes where this journey actually stopped moving
     * are temporarily excluded from subsequent searches. A changed obstacle is tried again later. */
    static GroundPathNavigation navigation(RoxyTutorEntity teacher, Level level) {
        return new GroundPathNavigation(teacher, level) {
            @Override protected PathFinder createPathFinder(int maxVisitedNodes) {
                nodeEvaluator = new WalkNodeEvaluator() {
                    @Override public PathType getPathTypeOfMob(PathfindingContext context, int x, int y, int z, Mob mob) {
                        var journey = teacher.graduationJourney();
                        if (journey != null && !journey.blocked.isEmpty()
                            && journey.blocked.containsKey(journey.probePos.set(x,y,z))) return PathType.FENCE;
                        return super.getPathTypeOfMob(context, x,y,z, mob);
                    }
                };
                nodeEvaluator.setCanPassDoors(true);
                return new PathFinder(nodeEvaluator, maxVisitedNodes);
            }
        };
    }

    public static UUID plannedTutorId(BuenaVillagePlan plan) {
        return TUTOR_IDS.computeIfAbsent(plan, p -> p.residentUuid("roxy_tutor"));
    }

    @Nullable public static BuenaVillagePlan villagePlan(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD) return null;
        var data = BuenaVillageData.get(level);
        if (data == null || !data.eligible() || data.plan() == null) return null;
        var plan = data.plan();
        ResourceManager resources = level.getServer().getResourceManager();
        if (BROKEN_LAYOUTS.getOrDefault(resources,Set.of()).contains(plan.layoutVersion)) return null;
        BuenaVillageLayout layout;
        try {
            layout = BuenaVillageLayout.load(resources, level.getStructureManager(),plan.layoutVersion);
        } catch (IllegalStateException invalid) {
            BROKEN_LAYOUTS.computeIfAbsent(resources,unused -> EnumSet.noneOf(BuenaVillageLayout.Version.class)).add(plan.layoutVersion);
            JoblessReincarnation.LOGGER.warn("Graduation requires the saved {} village layout", plan.layoutVersion.key,invalid);
            return null;
        }
        if (VERIFIED.get(plan) != layout) {
            if (!plan.matches(layout)) return null;
            VERIFIED.put(plan, layout);
        }
        return plan;
    }

    @Nullable private static BuenaVillagePlan tutorPlan(RoxyTutorEntity teacher) {
        if (!(teacher.level() instanceof ServerLevel level) || !teacher.isAlive() || teacher.isRemoved()
            || level.getEntity(teacher.getUUID()) != teacher) return null;
        var plan = villagePlan(level);
        return plan != null && plannedTutorId(plan).equals(teacher.getUUID()) ? plan : null;
    }

    public static boolean isVillageTutor(RoxyTutorEntity teacher) { return tutorPlan(teacher) != null; }

    private static BlockPos roadPoint(BuenaVillagePlan plan, int index) {
        int[] local = STOPS[index];
        return new BlockPos(plan.originX + local[0], plan.height(local[0], local[1]) + 1, plan.originZ + local[1]);
    }

    private void identifyYard(BuenaVillagePlan plan) {
        var level = (ServerLevel)teacher.level();
        var layout = BuenaVillageLayout.load(level.getServer().getResourceManager(), level.getStructureManager(),plan.layoutVersion);
        var part = layout.byKey.get("greyrat_home");
        if (part != null && part.template().equals(layout.version.homeTemplate))
            courtyard = TutorCourtyard.fromPart(plan, part);
    }

    private boolean yardHome() {
        var anchor = teacher.getTutorAnchor();
        return courtyard != null && anchor != null && courtyard.houses(anchor.pos());
    }

    boolean permitsHome(BlockPos pos) { return !yardHome() || courtyard.contains(pos); }

    boolean permitsReturnPath(Path path) {
        return !yardHome() || courtyard.allowsReturnPath(teacher.blockPosition(), path);
    }

    /** A dirt path is 15/16 high. Use its actual supporting surface, and reject missing, flooded or obstructed ground. */
    @Nullable static Vec3 gateFeet(RoxyTutorEntity teacher, BuenaVillagePlan plan) {
        BlockPos nominal = roadPoint(plan, LAST - 1), ground = nominal.below();
        var level = teacher.level();
        var dimensions = teacher.getDimensions(teacher.getPose());
        Vec3 centre = Vec3.atBottomCenterOf(nominal);
        AABB box = dimensions.makeBoundingBox(centre);
        if (!NpcLoadedChunks.ready(level, box) || !level.getWorldBorder().isWithinBounds(box)
            || level.isOutsideBuildHeight(ground) || level.isOutsideBuildHeight(nominal.above())
            || !level.getFluidState(ground).isEmpty() || !level.getFluidState(nominal).isEmpty()
            || !level.getFluidState(nominal.above()).isEmpty()) return null;
        var shape = level.getBlockState(ground).getCollisionShape(level, ground);
        double top = shape.max(Direction.Axis.Y, 0.5, 0.5);
        if (top < 0.5 || top > 1.0) return null;
        Vec3 feet = centre.add(0, top - 1.0, 0);
        return level.getBlockCollisions(teacher, dimensions.makeBoundingBox(feet)).iterator().hasNext() ? null : feet;
    }

    private static boolean onGateSurface(RoxyTutorEntity teacher, BuenaVillagePlan plan) {
        if (!teacher.onGround() || teacher.isPassenger()) return false;
        BlockPos gate = roadPoint(plan, LAST - 1);
        if (teacher.getBlockX() != gate.getX() || teacher.getBlockZ() != gate.getZ()) return false;
        Vec3 feet = gateFeet(teacher, plan);
        if (feet == null) return false;
        if (Math.abs(teacher.getY() - feet.y) < 0.08) return true;
        if (teacher.getY() <= feet.y) return false;

        // On a one-block descent her centre can reach the gate while her heels still rest on the raised path.
        var level = teacher.level();
        AABB body = teacher.getBoundingBox();
        if (!NpcLoadedChunks.ready(level, body) || !level.getWorldBorder().isWithinBounds(body)
                || level.containsAnyLiquid(body) || level.getBlockCollisions(teacher, body).iterator().hasNext()) return false;
        AABB contact = new AABB(body.minX, body.minY - 1.0E-6, body.minZ, body.maxX, body.minY, body.maxZ);
        BlockPos support = level.findSupportingBlock(teacher, contact).orElse(null);
        if (support == null || support.getY() != gate.getY()) return false;
        int x = support.getX() - plan.originX, z = support.getZ() - plan.originZ;
        BuenaVillageLayout layout = VERIFIED.get(plan);
        if (layout == null || !layout.road(x, z) || plan.height(x, z) != support.getY()) return false;
        var road = level.getBlockState(support);
        return road.is(Blocks.DIRT_PATH) || road.is(Blocks.COARSE_DIRT);
    }

    /** Independent of the calendar. A listener can meet her only after the real walk has stopped. */
    public static boolean atGate(RoxyTutorEntity teacher) {
        if (!teacher.getNavigation().isDone()) return false;
        var plan = tutorPlan(teacher);
        return plan != null && onGateSurface(teacher, plan);
    }

    boolean away() { return away; }
    List<BlockPos> realVillageFootsteps() { return List.copyOf(villageFootsteps); }

    /** The gate walk has handed over. Keep the saved road and footsteps for the journey home. */
    void endGateLeg() {
        if (!outbound) return;
        outbound = departed = false;
        homeChanged();
    }

    void rejoinLevel(ServerLevel level) {
        if (!outbound) return;
        // Old saves could carry the gate receipt into the field. A removed tutor can also
        // reappear from such a save after the horse has already finished its return.
        var calendar = GraduationExamData.existing(level);
        if (ExcursionTravel.owesTeacherReturn(teacher) || calendar == null
                || !calendar.journeyShouldTravel(level.getDayTime())) endGateLeg();
    }

    void resumeFromPasture() {
        away = true;
        outbound = departed = false;
        homeChanged();
        teacher.clearRestriction();
    }

    boolean holdingGate() {
        return away && outbound && road.length == LAST && teacher.getNavigation().isDone() && teacher.onGround()
                && teacher.getBlockX() == road[LAST - 1].getX() && teacher.getBlockZ() == road[LAST - 1].getZ();
    }

    /** Starting an appointment goal alone is insufficient: she must have actually moved on its path.
     * Once she has, greetings, lessons and obstacle retries are still part of the same outward journey. */
    public static boolean departing(RoxyTutorEntity teacher) {
        if (!(teacher.level() instanceof ServerLevel level) || !level.isPositionEntityTicking(teacher.blockPosition())) return false;
        var journey = teacher.graduationJourney();
        return journey != null && journey.away && journey.outbound && journey.departed && !teacher.isNoAi()
                && !teacher.isPassenger() && !atGate(teacher);
    }

    public static boolean delayed(RoxyTutorEntity teacher) {
        var journey = teacher.graduationJourney();
        return journey != null && journey.withoutProgress >= DELAY_TICKS && departing(teacher);
    }

    private void observeProgress() {
        if (!outbound || !departed || road.length != LAST) return;
        BlockPos gate = road[LAST - 1];
        double remaining = Math.hypot(teacher.getX() - gate.getX() - 0.5, teacher.getZ() - gate.getZ() - 0.5);
        if (remaining < closestGate - 0.5) {
            closestGate = remaining;
            withoutProgress = 0;
        } else if (withoutProgress < DELAY_TICKS) withoutProgress++;
    }

    void afterTick() {
        if (!away || !outbound) return;
        if (teacher.onGround()) {
            BlockPos feet = ExcursionFeet.feet(teacher);
            if (villageFootsteps.size() < 96 && (villageFootsteps.isEmpty() || villageFootsteps.getLast().distSqr(feet) >= 16))
                villageFootsteps.add(feet);
        }
        if (teacher.getNavigation().isInProgress()) {
            if (Math.hypot(teacher.getX() - teacher.xo, teacher.getZ() - teacher.zo) > 0.015)
                departed = true;
        } else if (road.length == LAST && teacher.getBlockX() == road[LAST - 1].getX()
                && teacher.getBlockZ() == road[LAST - 1].getZ()) {
            GraduationExam.reachedGate(teacher);
        }
    }

    void saveRoad(CompoundTag tag) {
        if (!away) {
            if (returnRetryAt > teacher.tickCount) tag.putInt("JR_GraduationReturnCooldown", returnRetryAt - teacher.tickCount);
            return;
        }
        if (!villageFootsteps.isEmpty()) tag.putLongArray("JR_VillageFootsteps", villageFootsteps.stream().mapToLong(BlockPos::asLong).toArray());
        if (!outbound) {
            tag.putInt("JR_GraduationReturnIdle", returnIdle);
            tag.putInt("JR_GraduationReturnLeg", furthestReturnLeg);
            tag.putBoolean("JR_GraduationReturnEntered", enteredYard);
            tag.putBoolean("JR_GraduationReturnDetour", usingOtherEntrance);
            if (Double.isFinite(closestHome)) tag.putDouble("JR_GraduationHomeDistance", closestHome);
        }
        if (outbound && departed) {
            tag.putBoolean(DEPARTED_TAG, true);
            tag.putInt("JR_GraduationNoProgress", withoutProgress);
            if (Double.isFinite(closestGate)) tag.putDouble("JR_GraduationRemaining", closestGate);
        }
        if (road.length != LAST) return;
        long[] positions = new long[LAST];
        for (int i = 0; i < LAST; i++) positions[i] = road[i].asLong();
        tag.putLongArray(ROAD_TAG, positions);
    }

    void restore(boolean travelling, CompoundTag tag) {
        away = travelling;
        villageFootsteps.clear();
        long[] footsteps = tag.getLongArray("JR_VillageFootsteps");
        if (travelling && footsteps.length <= 96) for (long value : footsteps) villageFootsteps.add(BlockPos.of(value));
        departed = outbound = travelling && tag.getBoolean(DEPARTED_TAG);
        road = new BlockPos[0];
        courtyard = null;
        nextYardCheck = 0;
        if (travelling) {
            long[] positions = tag.getLongArray(ROAD_TAG);
            if (positions.length == LAST) {
                road = new BlockPos[LAST];
                for (int i = 0; i < LAST; i++) road[i] = BlockPos.of(positions[i]);
                courtyard = TutorCourtyard.fromRoad(road[0], road[1]);
            }
        }
        homeChanged();
        returnRetryAt = teacher.tickCount + Math.clamp(tag.getInt("JR_GraduationReturnCooldown"), 0, RETURN_COOLDOWN_TICKS);
        if (travelling && !outbound && tag.contains("JR_GraduationHomeDistance")) {
            double saved = tag.getDouble("JR_GraduationHomeDistance");
            if (Double.isFinite(saved) && saved >= 0) closestHome = saved;
            returnIdle = Math.clamp(tag.getInt("JR_GraduationReturnIdle"), 0, RETURN_STALL_TICKS);
            furthestReturnLeg = Math.clamp(tag.getInt("JR_GraduationReturnLeg"), -1, LAST);
            enteredYard = tag.getBoolean("JR_GraduationReturnEntered");
            usingOtherEntrance = tag.getBoolean("JR_GraduationReturnDetour");
        }
        if (departed && tag.contains("JR_GraduationRemaining")) {
            withoutProgress = Math.clamp(tag.getInt("JR_GraduationNoProgress"), 0, DELAY_TICKS);
            double saved = tag.getDouble("JR_GraduationRemaining");
            if (Double.isFinite(saved) && saved >= 0) closestGate = saved;
        }
    }

    void homeChanged() {
        reached = -1;
        clearTarget();
        failures = probe = retryAt = 0;
        withoutProgress = 0;
        closestGate = Double.POSITIVE_INFINITY;
        returnIdle = 0;
        closestHome = Double.POSITIVE_INFINITY;
        furthestReturnLeg = -1;
        enteredYard = usingOtherEntrance = false;
        homeTargets.reset();
        standingY = Double.NaN;
        blocked.clear();
    }

    @Override public boolean canUse() {
        if (teacher.getTutorAnchor() == null || teacher.isPassenger()) return false;
        if (away || (teacher.level().dimension() == Level.OVERWORLD && GraduationExam.shouldWaitAtGate(teacher))) return true;
        if (teacher.tickCount < returnRetryAt) return false;
        // Also recover older saves where the previous trip ended in the field just across the fence.
        if (courtyard == null && teacher.tickCount >= nextYardCheck) {
            nextYardCheck = teacher.tickCount + 100;
            var plan = tutorPlan(teacher);
            if (plan != null) identifyYard(plan);
        }
        return yardHome() && !courtyard.contains(teacher.blockPosition());
    }

    @Override public boolean canContinueToUse() {
        return away && teacher.getTutorAnchor() != null && !teacher.isPassenger();
    }

    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override public void start() {
        away = true;
        returnRetryAt = 0;
        teacher.clearRestriction();
        teacher.stopWalking();
    }

    @Override public void stop() {
        // A conversation, greeting or float goal has taken over. It may resume from a different place.
        clearTarget();
        teacher.stopWalking();
    }

    @Override public void tick() {
        // Vanilla can tick a still-running WrappedGoal once more before its cleanup pass.
        // A fresh appointment must enter through start() and release the home restriction again.
        if (!away) return;
        var home = teacher.getTutorAnchor();
        if (home == null) {
            finish();
            return;
        }
        if (teacher.underExcursionControl()) return;
        boolean goingOut = !ExcursionTravel.finishingHome(teacher) && GraduationExam.shouldWaitAtGate(teacher);
        if (goingOut != outbound) {
            outbound = goingOut;
            if (goingOut) villageFootsteps.clear();
            departed = false;
            homeChanged();
            teacher.stopWalking();
        }
        // Keep the absolute road from departure for the return, including after a datapack
        // invalidates the plan and the travelling entity is subsequently saved and reloaded.
        if (road.length == 0) {
            var plan = tutorPlan(teacher);
            if (plan != null) {
                identifyYard(plan);
                road = new BlockPos[LAST];
                for (int i = 0; i < LAST; i++) road[i] = roadPoint(plan, i);
                if (courtyard != null) {
                    road[0] = courtyard.feet(23, 27);
                    road[1] = courtyard.feet(31, 27);
                    road[2] = courtyard.feet(32, 38);
                }
            }
        }
        if (teacher.isConversing() || teacher.isGreeting() || IcicleLesson.isDemonstrating(teacher)) {
            stop();
            return;
        }
        if (!outbound && teacher.insideHome(teacher.position()) && teacher.onGround() && !teacher.isInLiquid()
                && (closeTo(home.pos()) || (target == road.length && targetBlock != null && closeTo(targetBlock)))) {
            finish();
            return;
        }
        if (!outbound && returnStalled(home.pos())) {
            // Yield MOVE while still outside. Ordinary home AI can use a newly opened path
            // during the cooldown; a genuine appointment may start immediately.
            finish();
            returnRetryAt = teacher.tickCount + RETURN_COOLDOWN_TICKS;
            return;
        }
        if (outbound && road.length == LAST && teacher.getBlockX() == road[LAST - 1].getX()
                && teacher.getBlockZ() == road[LAST - 1].getZ()) {
            boolean stillStanding = holdingGate() && teacher.tickCount < checkStandingAt
                    && Math.abs(teacher.getY() - standingY) < 0.08;
            if (!stillStanding) {
                var plan = tutorPlan(teacher);
                stillStanding = plan != null && onGateSurface(teacher, plan);
                standingY = stillStanding ? teacher.getY() : Double.NaN;
                checkStandingAt = teacher.tickCount + 20;
            }
            if (stillStanding) {
                withoutProgress = 0;
                teacher.stopWalking();
                teacher.setDeltaMovement(0, teacher.getDeltaMovement().y, 0);
                clearTarget();
                return;
            }
        }
        observeProgress();
        if (targetBlock != null && monitorLeg()) return;
        if (teacher.tickCount < retryAt) return;
        blocked.values().removeIf(expires -> expires <= teacher.tickCount);
        List<Leg> candidates = nextLegs(home.pos());
        if (!candidates.isEmpty()) {
            Leg leg = candidates.get(probe % candidates.size());
            Set<BlockPos> targets;
            if (!leg.alternatives) targets = Set.of(leg.pos);
            else if (!outbound && leg.index == road.length) targets = homeTargets.next(teacher, home.pos());
            else if (!outbound && yardHome() && leg.index == road.length - 2) targets = eastApproachTargets();
            else targets = nearbyStops(leg.pos);
            // The Set overload searches a getChunkNow-only PathNavigationRegion. The gate always
            // requires its exact node and cannot silently be reinterpreted as a spot on a roof.
            Path path = targets.isEmpty() ? null : teacher.getNavigation().createPath(targets, 0);
            if (path != null && path.canReach() && teacher.pathLoaded(path) && (outbound || permitsReturnPath(path))
                    && teacher.getNavigation().moveTo(path, 1.0)) {
                target = leg.index;
                targetBlock = path.getTarget();
                progressAt = teacher.tickCount;
                progressFrom = teacher.position();
                return;
            }
        }
        failed();
    }

    /** Record genuine displacement: vanilla can return a complete path to a flowering azalea
     * and keep reporting a live next node while the tutor's collision box cannot pass it. */
    private boolean monitorLeg() {
        Path path = teacher.getNavigation().getPath();
        if (path != null && !path.isDone()) {
            nextNode = path.getNextNodePos();
            if (Math.hypot(teacher.getX() - progressFrom.x, teacher.getZ() - progressFrom.z) > 0.35) {
                progressAt = teacher.tickCount;
                progressFrom = teacher.position();
            }
            if (teacher.tickCount - progressAt < STALL_TICKS) return true;
        } else if (target != LAST && closeTo(targetBlock)) {
            if (target >= 0 && target < LAST) {
                if (target > reached) withoutProgress = 0;
                if (!outbound && target > furthestReturnLeg) {
                    furthestReturnLeg = target;
                    returnIdle = 0;
                }
                reached = target;
            }
            failures = probe = 0;
            clearTarget();
            return false;
        }
        if (nextNode != null && (nextNode.getX() != teacher.getBlockX() || nextNode.getZ() != teacher.getBlockZ())) {
            if (blocked.size() >= 8) blocked.remove(blocked.keySet().iterator().next());
            blocked.put(nextNode.immutable(), teacher.tickCount + 240);
        }
        teacher.stopWalking();
        failed();
        return true;
    }

    private void clearTarget() {
        target = -1;
        targetBlock = nextNode = null;
    }

    private void failed() {
        clearTarget();
        failures = Math.min(5, failures + 1);
        probe = (probe + 1) & Integer.MAX_VALUE;
        retryAt = teacher.tickCount + Math.min(MAX_RETRY_TICKS, 10 << (failures - 1));
    }

    private record Leg(int index, BlockPos pos, boolean alternatives) {}

    private boolean returnStalled(BlockPos home) {
        double remaining = teacher.position().distanceTo(Vec3.atBottomCenterOf(home));
        boolean firstEntry = !enteredYard && yardHome() && courtyard.contains(teacher.blockPosition());
        if (remaining < closestHome - 0.75 || firstEntry) {
            closestHome = Math.min(closestHome, remaining);
            enteredYard |= firstEntry;
            returnIdle = 0;
        } else returnIdle++;
        return returnIdle >= RETURN_STALL_TICKS;
    }

    private List<Leg> nextLegs(BlockPos home) {
        List<Leg> choices = new ArrayList<>();
        int end = road.length;
        boolean toYard = !outbound && yardHome();
        boolean inYard = toYard && courtyard.contains(teacher.blockPosition());
        boolean atOpening = toYard && courtyard.atEastApproach(teacher.blockPosition());
        if (toYard && !inYard) {
            if (courtyard.nearBuilding(teacher.blockPosition())) {
                BlockPos from = teacher.blockPosition(), south = courtyard.feet(16, 33);
                boolean southOpen = TutorHomeTargets.standable(teacher, south);
                boolean eastOpen = false;
                for (int z = 26; z <= 28 && !eastOpen; z++) eastOpen = TutorHomeTargets.standable(teacher, courtyard.feet(30, z));
                usingOtherEntrance |= !eastOpen || courtyard.westOrNorth(from) || failures >= 3
                        || (from.distManhattan(south) <= 4 && southOpen);
                if (usingOtherEntrance) {
                    boolean viaSouth = southOpen && (!eastOpen || from.distSqr(south) < from.distSqr(courtyard.feet(30,27)));
                    addDetour(choices, courtyard.nearestInterior(from));
                    addDetour(choices, viaSouth ? courtyard.feet(16,31) : courtyard.feet(23,27));
                    for (BlockPos waypoint : courtyard.aroundBuilding(from, viaSouth)) addDetour(choices, waypoint);
                    if (!choices.isEmpty()) return choices;
                }
            }
            if (atOpening) {
                BlockPos inside = courtyard.feet(23, 27);
                return List.of(new Leg(end - 1, inside, false), new Leg(end - 1, inside, true));
            }
            // The outside approach cannot be acknowledged by proximity on the far side of a fence.
            if (end >= 3) reached = Math.min(reached, end - 3);
        }
        for (int leg = end; leg > reached; leg--) {
            int index = outbound ? leg : end - leg;
            BlockPos next = index == 0 ? home : road[index - 1];
            if (toYard && (inYard ? index != 0 : index < 2)) continue;
            if (Vec3.atBottomCenterOf(next).distanceToSqr(teacher.position()) > LEG_RANGE * LEG_RANGE) continue;
            if (!NpcLoadedChunks.ready(teacher.level(), new AABB(next))) {
                if (!outbound && index == 0) choices.add(new Leg(leg, next, true));
                continue;
            }
            if (outbound && leg == end) {
                var plan = tutorPlan(teacher);
                if (plan == null || gateFeet(teacher, plan) == null) continue;
            }
            if (leg != end && closeTo(next) && !(toYard && index == 2)) {
                reached = leg;
                break;
            }
            choices.add(new Leg(leg, next, false));
            if (!outbound || leg != end) choices.add(new Leg(leg, next, true));
        }
        if (choices.isEmpty() && !outbound) {
            // Older saves have only the travel flag. A moved anchor can also be off the authored road.
            // Approach it in short segments on the actual loaded surface.
            BlockPos destination = toYard && !inYard ? courtyard.feet(31, 27) : home;
            Vec3 delta = Vec3.atBottomCenterOf(destination).subtract(teacher.position());
            Vec3 step = delta.length() <= 14 ? delta : delta.normalize().scale(14);
            choices.add(new Leg(-1, BlockPos.containing(teacher.position().add(step)), true));
        }
        return choices;
    }

    private void addDetour(List<Leg> choices, BlockPos pos) {
        if (closeTo(pos) || Vec3.atBottomCenterOf(pos).distanceToSqr(teacher.position()) > LEG_RANGE * LEG_RANGE
                || !NpcLoadedChunks.ready(teacher.level(), new AABB(pos))) return;
        Leg leg = new Leg(-1, pos, false);
        if (!choices.contains(leg)) choices.add(leg);
    }

    private boolean closeTo(BlockPos point) {
        return teacher.position().distanceToSqr(Vec3.atBottomCenterOf(point)) < 1.25 * 1.25;
    }

    private Set<BlockPos> eastApproachTargets() {
        Set<BlockPos> options = new HashSet<>();
        for (int x = 31; x <= 32; x++) for (int z = 26; z <= 28; z++) {
            BlockPos pos = courtyard.feet(x, z);
            if (TutorHomeTargets.standable(teacher, pos)) options.add(pos);
        }
        return options;
    }

    private Set<BlockPos> nearbyStops(BlockPos centre) {
        Set<BlockPos> options = new HashSet<>();
        for (int dx = -2; dx <= 2; dx += 2) {
            for (int dz = -2; dz <= 2; dz += 2) {
                BlockPos column = centre.offset(dx, 0, dz);
                if (!NpcLoadedChunks.ready(teacher.level(), new AABB(column))) continue;
                for (int dy : FLOOR_OFFSETS) {
                    var pos = column.above(dy);
                    if (TutorHomeTargets.standable(teacher, pos)) {
                        options.add(pos);
                        break;
                    }
                }
            }
        }
        return options;
    }

    private static final int[] FLOOR_OFFSETS = {0, 1, -1, 2, -2, 3, -3};

    private void finish() {
        teacher.stopWalking();
        away = outbound = departed = false;
        road = new BlockPos[0];
        homeChanged();
        var home = teacher.getTutorAnchor();
        if (home != null) teacher.restrictTo(home.pos(), RoxyTutorEntity.HOME_RADIUS);
    }
}
