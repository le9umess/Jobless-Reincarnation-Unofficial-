package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import javax.annotation.Nullable;

/**
 * Finds the examination meadow in existing terrain. Village layout bytes and height tables are not
 * extended.
 */
final class GraduationField {
    static final int RADIUS = 10;
    private static final int MIN_DISTANCE = 80;
    enum Arc { SOUTH_CONE, SOUTH_HALF, ALL }
    record Rules(Arc arc, int maxDistance, boolean oneStep, int fringeColumns) {
        Rules {
            if (arc == null || maxDistance < MIN_DISTANCE || maxDistance > 300 || fringeColumns < 0 || fringeColumns > 4)
                throw new IllegalArgumentException("Invalid examination survey limits");
        }
    }
    // The seed census calls the same survey with its own limits. A live trip has just one policy.
    static final Rules RULES = new Rules(Arc.ALL, 300, false, 0);
    enum Finding { VALID, UNKNOWN, BAND, VILLAGE, GROUND, RELIEF, PROTECTION, TREE, STRUCTURE, STANDING, SHELTER }
    record Survey(Finding finding, @Nullable Site site) {
        private static Survey refused(Finding reason) { return new Survey(reason, null); }
    }
    private static final int SPACE_RETRY = 10, SPACE_WAIT = 60, DEFER_BUSY = 200;
    private static final int BLOCKED_FAN_TICKS = 60, BLOCKED_WAYPOINTS = 3;
    private static final int GATE_LOOK_TICKS = 240, REPEATED_LEG_TICKS = 240;
    private static final int ROUTE_SWITCH_SAVING = 48, MAX_ENTRANCES = 3;
    private static final int FINAL_FRONTIERS = 3, FRONTIER_STALL = 160, FRONTIER_LIMIT = 480;
    private static final int[] SCOUT_OFFSETS = {0, -3, 3, -7, 7};
    private static final int[][] GROUND_SAMPLES = {{0,0},{-8,0},{8,0},{0,-8},{0,8},{-6,-6},{-6,6},{6,-6},{6,6}};
    private static final String DATA = "jobless_graduation_field";
    private static final ResourceLocation OAK =
            ResourceLocation.fromNamespaceAndPath(
                    JoblessReincarnation.MOD_ID, "buena_village/v01/tree_oak");

    record Site(
            BlockPos centre,
            BlockPos root,
            BlockPos teacher,
            BlockPos horse,
            BlockPos approach,
            BlockPos tetherFeet,
            Direction face,
            boolean plant,
            int relief,
            Shelter shelter) {
        Site(BlockPos centre, BlockPos root, BlockPos teacher, BlockPos horse, BlockPos approach,
                BlockPos tetherFeet, Direction face, boolean plant, int relief) {
            this(centre, root, teacher, horse, approach, tetherFeet, face, plant, relief,
                    GraduationShelterGround.defaultMark(root, face));
        }

        Site withShelter(Shelter mark) {
            return new Site(centre, root, teacher, horse, approach, tetherFeet, face, plant, relief, mark);
        }

        BlockPos strike() {
            return root.above(2);
        }

        Vec3 tetherPose() {
            return new Vec3(root.getX() + .5, tetherFeet.getY(), root.getZ() + .5).relative(face, .85);
        }

        Vec3 trunkFaceCentre() {
            return new Vec3(root.getX() + .5, tetherFeet.getY() + .807, root.getZ() + .5).relative(face, .505);
        }

        Vec3 knot() {
            // Author palm samples during wrapping and tightening lie left of the face centre.
            return trunkFaceCentre().relative(face.getClockWise(), .12);
        }
    }

    /** The centre is the supporting solid block. Both standing marks are feet cells on its top. */
    record Shelter(BlockPos ground, Direction teacherSide) {
        BlockPos teacherFeet() { return ground.above().relative(teacherSide); }
        BlockPos horseFeet() { return ground.above().relative(teacherSide.getOpposite()); }
    }

    record Landing(@Nullable Site site, boolean waitingForSpace, boolean missingTerrain) {
        private static final Landing WAIT = new Landing(null, true, false);
        private static final Landing RESELECT = new Landing(null, false, false);
        private static final Landing UNKNOWN = new Landing(null, false, true);
        Landing(@Nullable Site site, boolean waitingForSpace) { this(site, waitingForSpace, false); }
    }

    /**
     * At most one survey per call. Missing chunks are retried while the owner explores ahead on
     * foot.
     */
    static final class Search {
        private final List<BlockPos> candidates;
        private final Set<BlockPos> rejected = new HashSet<>();
        private final Map<BlockPos, Site> surveyed = new HashMap<>();
        private static final int LEG_RETRY=600;
        private record FailedStep(@Nullable Vec3 tutor,@Nullable Vec3 horse,long expires,boolean obstructed,boolean disconnected) {}
        private final LinkedHashMap<BlockPos,FailedStep> failedSteps=new LinkedHashMap<>();
        private final Map<BlockPos, Long> busyRoots = new HashMap<>();
        private long nextFailureCheck;
        private final Set<BlockPos> blockedRoutes = new HashSet<>();
        private final Set<BlockPos> failedAtEntrance = new HashSet<>();
        @Nullable private BlockPos failedEntrance;
        private final BlockPos gate;
        private final Rules rules;
        private final MeadowScoutRoute route;
        private final List<MeadowScoutRoute.Bearing> bearings;
        private final Set<MeadowScoutRoute.Bearing> completedBearings = java.util.EnumSet.noneOf(MeadowScoutRoute.Bearing.class);
        private final Set<MeadowScoutRoute.Bearing> blockedBearings = java.util.EnumSet.noneOf(MeadowScoutRoute.Bearing.class);
        private final Set<MeadowScoutRoute.Bearing> reachedSectors = java.util.EnumSet.noneOf(MeadowScoutRoute.Bearing.class);
        private final Map<BlockPos, Long> unknown = new HashMap<>();
        private final LinkedHashMap<BlockPos, Site> pendingLandings = new LinkedHashMap<>();
        @Nullable private Site pendingRemembered;
        private long rememberedLandingSince;
        private final Map<BlockPos, BlockPos> blockedFrom = new HashMap<>();
        private final Map<BlockPos, List<BlockPos>> routeDeferrals = new HashMap<>();
        private final Map<BlockPos,MeadowScoutRoute.Interior> interiors=new HashMap<>();
        private final Set<BlockPos> triedFrontiers = new HashSet<>();
        @Nullable private BlockPos frontier, frontierGoal;
        private long lastFrontierTick=Long.MIN_VALUE;
        private int frontierTicks, stalledFrontierTicks, drainTicks;
        private double nearestFrontier;
        private boolean reachedFrontier, triedFrontierStep;
        private long surveyProgress, observedProgress;
        private final ArrayDeque<BlockPos> treeTiles = new ArrayDeque<>(), fine = new ArrayDeque<>();
        private final Set<BlockPos> proposedFine = new HashSet<>();
        private int surveyTurn;
        private int cursor, bearingIndex, blockedFans;
        private long lastBlockedFan = Long.MIN_VALUE, furthestDistanceSquared;
        private boolean allowRough;
        private long firstPoll=-1, firstFailedLeg;
        private long lastGateLook=Long.MIN_VALUE;
        private int activeGateLooks;
        private boolean lookingFromGate;
        private boolean legIssued;
        private int failedLegCount;
        private boolean finished, memoryChecked, scoutNeedsTerrain, nearRingSeen, fullPass;
        @Nullable private BlockPos issuedScoutStep, waitingRoot;
        @Nullable private BlockPos lastPosition, issuedFrom, stallStart, stalledToward, missingLocal;
        @Nullable private ServerLevel currentWorld;
        @Nullable private MeadowApproach scoutApproach;
        @Nullable private BlockPos approachBearing, pendingLeg;
        @Nullable private BlockPos sharedProbe,sharedFrom,steerStart;
        private int sharedAttempts;
        private boolean exitBlocked,followedSite;
        @Nullable private BlockPos roadFrom,roadIntent,roadHeading;
        private boolean roadBlind;
        private List<BlockPos> roadOptions=List.of();
        private int roadCursor;
        private boolean planningVillage, issuedVillage;
        private long waitingLegSince=-1;
        private record ExitLeg(BlockPos feet, int trailIndex) {}
        private boolean exitingVillage, exitSawCold;
        private List<ExcursionTravelData.Step> exitTrail=List.of();
        private List<ExitLeg> exitOptions=List.of();
        @Nullable private BlockPos exitFrom, exitAim, missingExit;
        @Nullable private ExitLeg issuedExit;
        private int exitLimit, exitCursor, exitFailures, exitWaits, exitLegs;
        private final Set<MeadowScoutRoute.Bearing> failedExits=java.util.EnumSet.noneOf(MeadowScoutRoute.Bearing.class);
        private long nextExitTry;
        private long retryApproach;
        private long waitStarted, nextSpaceCheck, nextMemoryCheck, memoryReachedAt = -1;
        @Nullable private Site remembered;
        @Nullable private BlockPos rememberedCentre, protectedCentre, protectedRoot, steering, issuedGoal;

        Search(BuenaVillagePlan plan) {
            this(new BlockPos(plan.originX + 88, 0, plan.originZ + 175));
        }

        private Search(BlockPos gate) {
            this(gate, GraduationField.candidates(gate, RULES), RULES);
        }

        Search(BlockPos gate, List<BlockPos> candidates) {
            this(gate, candidates, RULES);
        }

        Search(BlockPos gate, List<BlockPos> candidates, Rules rules) {
            this.gate = gate.atY(0);
            this.rules = rules;
            this.candidates = candidates.stream().map(p -> p.atY(0)).filter(p -> inBand(this.gate, p, rules))
                    .filter(p -> !touchesVillage(gate.getX()-88,gate.getZ()-175,p,RADIUS,true))
                    .distinct().sorted(Comparator.<BlockPos>comparingDouble(this.gate::distSqr)
                            .thenComparing(p -> MeadowScoutRoute.Bearing.toward(this.gate,p))).toList();
            route = new MeadowScoutRoute(this.gate);
            var available = java.util.EnumSet.noneOf(MeadowScoutRoute.Bearing.class);
            for (BlockPos p : this.candidates) available.add(MeadowScoutRoute.Bearing.toward(this.gate,p));
            // EnumSet preserves the agreed south-first order, with the forest to the west last.
            bearings = List.copyOf(available);
            finished = bearings.isEmpty();
        }

        BlockPos gate() {
            return gate;
        }

        BlockPos direction(BlockPos teacher) {
            if (exitingVillage && route.needsExit(teacher)) {
                if (exitAim!=null && horizontalDistanceSquared(teacher,exitAim)>1) return exitAim;
                return route.exitSteps(teacher).get(0);
            }
            BlockPos goal = objective();
            if (goal==null) return teacher;
            if (scoutNeedsTerrain && missingLocal!=null && missingAhead(teacher,missingLocal)) return missingLocal;
            if (issuedVillage && issuedScoutStep!=null && java.util.Objects.equals(issuedGoal,goal)
                    && horizontalDistanceSquared(teacher,issuedScoutStep)>4) return issuedScoutStep;
            if (planningVillage && approachBearing!=null && horizontalDistanceSquared(teacher,approachBearing)>1)
                return approachBearing;
            if ((steering==null || sharedProbe!=null) && currentWorld!=null && useLocalBearing(teacher,goal,ExcursionTravel.villageWalk(currentWorld))
                    && interiorAvailable(goal,goal,teacher)) return searchingUnseenSector() ? route.currentHeading(teacher,goal) : route.surveyHeading(teacher,goal);
            return perimeterDirection(teacher,goal);
        }

        private BlockPos perimeterDirection(BlockPos teacher,BlockPos goal) {
            if (steering!=null && horizontalDistanceSquared(teacher,gate) < MIN_DISTANCE*MIN_DISTANCE
                    && horizontalDistanceSquared(teacher,goal) <= 16) {
                // A navigator can stop a block shy of an eighty-block landmark.
                goal = goal.offset(Integer.signum(goal.getX()-gate.getX())*2,0,Integer.signum(goal.getZ()-gate.getZ())*2);
            }
            return route.toward(teacher,goal);
        }

        private @Nullable BlockPos objective() {
            if (sharedProbe!=null) return sharedProbe;
            if (steering!=null) return steering;
            if (frontierGoal!=null) return frontierGoal;
            return bearingIndex<bearings.size() ? bearings.get(bearingIndex).target(gate,rules.maxDistance()+3) : null;
        }

        boolean waitingForTerrain() {
            if (lookingFromGate) return false;
            if (finished || !exitingVillage && objective()==null) return false;
            if (pendingRemembered!=null && steering==null) return false;
            if (currentWorld==null || lastPosition==null) return false;
            if (scoutNeedsTerrain && missingLocal!=null) return missingAhead(lastPosition,missingLocal);
            if (scoutApproach!=null && !scoutApproach.failed()) return false;
            return missingAhead(lastPosition,direction(lastPosition));
        }

        private boolean missingAhead(BlockPos from,BlockPos aim) {
            int dx=aim.getX()-from.getX(),dz=aim.getZ()-from.getZ();
            double distance=Math.hypot(dx,dz);
            if(distance<=1) return false;
            double scale=Math.min(1,12/distance);
            BlockPos next=from.offset((int)Math.round(dx*scale),0,(int)Math.round(dz*scale));
            return missingNow(next);
        }

        private boolean missingNow(BlockPos at) {
            return currentWorld!=null && (!NpcLoadedChunks.ready(currentWorld,new AABB(at)) || !currentWorld.isPositionEntityTicking(at));
        }

        /** Called only while actively scouting. Missing columns, waiting for the group and
         * elapsed time alone are never evidence that the road is impassable. */
        @Nullable BlockPos scoutStep(ServerLevel w, BlockPos teacher, long now) {
            noteMovement(teacher);
            currentWorld=w;
            if (recordArrival(teacher)) { issuedScoutStep=null; return null; }
            issuedScoutStep = null;
            if (exitingVillage && !route.needsExit(teacher)) endExit();
            if (finished || lookingFromGate || !exitingVillage && objective()==null) return null;
            if (frontier!=null) triedFrontierStep=true;
            scoutNeedsTerrain = false;
            missingLocal=null;
            refreshFailedSteps(w,teacher,now);
            if (exitingVillage) return walkOut(w,teacher,now);
            BlockPos goal = perimeterDirection(teacher,objective());
            Site known=sharedProbe==null ? steeringSite() : null;
            var village=ExcursionTravel.villageWalk(w);
            BlockPos intent=objective();
            boolean probing=steering==null || sharedProbe!=null;
            boolean sideExit=probing && useLocalBearing(teacher,intent,village);
            boolean shortcut=village!=null && (known!=null && village.nearSideApproach(teacher,known.approach()) || sideExit)
                    && interiorAvailable(intent,known==null ? intent : known.approach(),teacher);
            if (!shortcut && route.needsExit(teacher) && village!=null)
                return walkOut(w,teacher,now);
            if(shortcut) {
                interiors.computeIfAbsent(intent,k->new MeadowScoutRoute.Interior()).enter(teacher);
                if (known!=null) goal=known.approach();
                else {
                    var layout=village.layout();
                    BlockPos heading=route.surveyHeading(teacher,intent);
                    if (searchingUnseenSector()) {
                        var plan=GraduationJourney.villagePlan(w);
                        if (plan!=null) route.mapLandmarks(plan,layout);
                        Predicate<BlockPos> loadedFloor = p -> !missingNow(p) && surface(w,p.getX(),p.getZ()) != null;
                        heading=route.publicCrossing(teacher,intent,loadedFloor,this::missingNow);
                        if (heading==null) heading=route.surveyLandmark(teacher,intent,loadedFloor);
                        if (heading==null) heading=route.surveyLandmark(teacher,intent,this::missingNow);
                        if (heading==null) {
                            suspendInterior(teacher,null); clearApproach(); return null;
                        }
                    }
                    var roadStep=probeRoad(w,teacher,intent,heading,village,layout);
                    if (roadStep!=null) {
                        clearApproach();
                        return issueStep(teacher,roadStep,true);
                    }
                    if (roadCursor<roadOptions.size()) return null;
                    int dx=heading.getX()-teacher.getX(), dz=heading.getZ()-teacher.getZ();
                    double scale=48/Math.max(48,Math.hypot(dx,dz));
                    int x=teacher.getX()+(int)Math.round(dx*scale), z=teacher.getZ()+(int)Math.round(dz*scale);
                    BlockPos loaded=surface(w,x,z);
                    goal=loaded!=null ? loaded : new BlockPos(x,teacher.getY(),z);
                }
            }
            double dx = goal.getX() - teacher.getX(), dz = goal.getZ() - teacher.getZ();
            double distance = Math.hypot(dx, dz);
            if (distance <= 1) return null;
            if (shortcut || (steering!=null || bearingIndex>0) && distance>15) {
                if (approachBearing!=null && (!goal.equals(approachBearing) || planningVillage!=shortcut)) clearApproach();
                if (scoutApproach==null && now>=retryApproach) {
                    BlockPos target=goal;
                    if(!shortcut) {
                        double reach=Math.min(48,distance)/distance;
                        int gx=teacher.getX()+(int)Math.round(dx*reach), gz=teacher.getZ()+(int)Math.round(dz*reach);
                        BlockPos surface=surface(w,gx,gz);
                        target=surface!=null ? surface : new BlockPos(gx,teacher.getY(),gz);
                    }
                    var avoid=new HashSet<>(failedSteps.keySet());
                    if (probing) avoid.addAll(failedAtEntrance);
                    // An arrival-sized blocked step may share the guide's own cell. Remember
                    // that receipt, without erasing every route leading out of the start node.
                    avoid.removeIf(p->horizontalDistanceSquared(teacher,p)<=4);
                    scoutApproach=new MeadowApproach(teacher,target,avoid,shortcut ? village : null);
                    if(shortcut) interiors.get(intent).startPlan(teacher);
                    approachBearing=goal;
                    planningVillage=shortcut;
                }
                if (scoutApproach!=null) {
                    scoutApproach.survey(w);
                    if (pendingLeg==null) pendingLeg=scoutApproach.next();
                    // A connected full or frontier path already has ordered legs. Prefix probing
                    // is only for an unfinished or capped search that has no queued leg to walk.
                    if (pendingLeg==null && shortcut && (!scoutApproach.failed() || scoutApproach.budgetLimited())) {
                        BlockPos prefix=scoutApproach.shortPrefix(p -> !stepUnavailable(p,probing) && ExcursionTravel.canWalkPrefix(w,p));
                        if (prefix!=null) { clearApproach(); pendingLeg=prefix; }
                        else if (scoutApproach.lacksNativePrefix()) {
                            pauseIncomplete(teacher,scoutApproach.explorationTarget());
                            clearApproach();
                            return null;
                        }
                    }
                    if (pendingLeg!=null && stepUnavailable(pendingLeg,probing)) {
                        // A different compass label supplied exactly the same failed local exit.
                        // A later node is usable only if both native paths from here prove it.
                        BlockPos detour=scoutApproach==null ? null : scoutApproach.next();
                        if(detour!=null && !stepUnavailable(detour,probing) && ExcursionTravel.canWalkPrefix(w,detour)) pendingLeg=detour;
                        else {
                            // Repeating an unexpired receipt does not prove this new field's
                            // whole interior entrance is impassable.
                            if (shortcut && !failedSteps.containsKey(pendingLeg)) suspendInterior(teacher,null);
                            clearApproach();
                            retryApproach=now+20;
                            return null;
                        }
                    }
                    if (pendingLeg!=null) {
                        if (!w.isPositionEntityTicking(pendingLeg) || !NpcLoadedChunks.ready(w,new AABB(pendingLeg))) {
                            scoutNeedsTerrain=true;
                            missingLocal=pendingLeg;
                            if (waitingLegSince<0) waitingLegSince=now;
                            if (now-waitingLegSince>=80) {
                                if(shortcut) pauseIncomplete(teacher,pendingLeg);
                                clearApproach();
                                retryApproach=now+20;
                            }
                            return null;
                        }
                        waitingLegSince=-1;
                        BlockPos next=pendingLeg;
                        pendingLeg=null;
                        return issueStep(teacher,next,shortcut);
                    }
                    if (!scoutApproach.failed()) return null;
                    if(shortcut) {
                        var missing=scoutApproach.explorationTarget();
                        if (missing!=null && interiors.get(intent).walkedPlan()) {
                            clearApproach();
                            return null; // The original pair reached the old boundary. Replan from these feet next tick.
                        }
                        if (missing!=null && missingAhead(teacher,missing)) {
                            scoutNeedsTerrain=true;
                            missingLocal=missing;
                        }
                        pauseIncomplete(teacher,missing);
                        clearApproach();
                        return null; // The next call can use the exterior route.
                    }
                    // Use the native fan for a short leg while the overland route replans. A
                    // partial route to the visible frontier is never a verdict against the field.
                    clearApproach();
                    approachBearing=goal;
                    retryApproach=now+20;
                }
            }
            double scale = Math.min(1, 12 / distance);
            int x = teacher.getX() + (int) Math.round(dx * scale), z = teacher.getZ() + (int) Math.round(dz * scale);
            for (int offset : SCOUT_OFFSETS) {
                BlockPos probe = new BlockPos(x + (int)Math.round(offset*dz/distance), teacher.getY(),
                        z - (int)Math.round(offset*dx/distance));
                if (!route.scoutLeg(teacher,probe)) continue;
                if (!NpcLoadedChunks.ready(w, new AABB(probe)) || !w.isPositionEntityTicking(probe)) {
                    scoutNeedsTerrain = true;
                    if (missingLocal==null) missingLocal=probe;
                    continue;
                }
                BlockPos feet = surface(w, probe.getX(), probe.getZ());
                if (feet != null && !stepUnavailable(feet,true)) {
                    scoutNeedsTerrain=false; missingLocal=null;
                    return issueStep(teacher,feet,false);
                }
            }
            if (!scoutNeedsTerrain && w.isPositionEntityTicking(teacher) && now != lastBlockedFan) {
                lastBlockedFan = now;
                observeStall(teacher,goal);
                if (++blockedFans >= BLOCKED_FAN_TICKS) endScouting(teacher);
            }
            return null;
        }

        private boolean useLocalBearing(BlockPos teacher,BlockPos goal,@Nullable MeadowVillageGround village) {
            if (village==null || MeadowScoutRoute.Bearing.toward(gate,goal)==MeadowScoutRoute.Bearing.SOUTH) return false;
            return village.nearSideApproach(teacher,goal) || !route.outside(teacher);
        }

        boolean searchingUnseenSector() {
            return steering==null && surveyed.isEmpty() && rememberedCentre==null && pendingRemembered==null;
        }

        private BlockPos issueStep(BlockPos teacher,BlockPos step,boolean interior) {
            issuedGoal=objective();
            issuedFrom=teacher.immutable();
            legIssued=true;
            issuedVillage=interior;
            return issuedScoutStep=step;
        }

        @Nullable private BlockPos probeRoad(ServerLevel w,BlockPos teacher,BlockPos intent,BlockPos heading,MeadowVillageGround village,BuenaVillageLayout layout) {
            boolean blind=searchingUnseenSector();
            if (!intent.equals(roadIntent) || blind!=roadBlind || blind && !heading.equals(roadHeading) || roadFrom==null || horizontalDistanceSquared(teacher,roadFrom)>=4*4) {
                roadFrom=teacher.immutable(); roadIntent=intent; roadHeading=heading; roadBlind=blind; roadCursor=0;
                var data=ExcursionTravelData.existing(w);
                roadOptions=data==null ? List.of() : route.roadSteps(layout,teacher,heading,data,blind);
            }
            if (roadCursor>=roadOptions.size()) return null;
            var ground=village.new Survey();
            for (int i=0;i<2 && roadCursor<roadOptions.size();i++) {
                var p=roadOptions.get(roadCursor++);
                if (!w.isPositionEntityTicking(p) || !NpcLoadedChunks.ready(w,new AABB(p))) continue;
                var feet=ground.floor(w,p.getX(),p.getZ(),p.getY());
                if (feet!=null && !stepUnavailable(feet,true) && ExcursionTravel.canWalkPrefix(w,feet)) return feet;
            }
            return null;
        }

        /** After a physical reunion, abandon the old step without charging the field or compass bearing. */
        void rejoinedAt(ServerLevel w, BlockPos teacher, BlockPos waypoint, long now) {
            if (finished) return;
            noteMovement(teacher);
            if (stepLoaded(w, teacher, waypoint)) rememberFailedStep(w, teacher, waypoint, now);
            if (waypoint.equals(issuedScoutStep)) {
                issuedScoutStep = null;
                issuedExit = null;
                clearApproach();
            }
        }

        private static boolean stepLoaded(ServerLevel w, BlockPos teacher, BlockPos waypoint) {
            AABB corridor = new AABB(teacher).minmax(new AABB(waypoint)).inflate(2, 0, 2);
            return w.isPositionEntityTicking(teacher) && w.isPositionEntityTicking(waypoint)
                    && NpcLoadedChunks.ready(w, corridor);
        }

        /** A real attempted outbound waypoint reported BLOCKED. Failed paths through unloaded
         * terrain are inconclusive. Distinct local failures count only while the group stays put. */
        void scoutBlocked(ServerLevel w, BlockPos teacher, BlockPos waypoint, long now) {
            if (finished || !waypoint.equals(issuedScoutStep)) return;
            noteMovement(teacher);
            issuedScoutStep = null;
            if (!stepLoaded(w, teacher, waypoint)) {
                scoutNeedsTerrain = true;
                missingLocal=waypoint;
                if(issuedExit!=null) { exitSawCold=true; missingExit=waypoint; issuedExit=null; }
                return;
            }
            // The actors tried this physical step even if the survey selected a different field meanwhile.
            rememberFailedStep(w,teacher,waypoint,now);
            if (issuedExit!=null) {
                failedExits.add(MeadowScoutRoute.Bearing.toward(teacher,waypoint));
                issuedExit=null;
                if (++exitFailures>=2*BLOCKED_WAYPOINTS) exhaustExit();
                return;
            }
            if (!java.util.Objects.equals(issuedGoal,objective())) return;
            clearApproach();
            observeStall(teacher,waypoint);
            boolean repeated=!blockedRoutes.add(waypoint.immutable());
            if (failedLegCount++==0) firstFailedLeg=now;
            if (blockedRoutes.size() >= BLOCKED_WAYPOINTS || failedLegCount>=4
                    || repeated && failedLegCount>=2 && now-firstFailedLeg>=REPEATED_LEG_TICKS) {
                if (issuedVillage && issuedGoal!=null && searchingUnseenSector() && route.refusePublicCrossing(issuedGoal)) {
                    resetBlockage();
                    return;
                }
                if (issuedVillage && steering!=null && sharedProbe==null) {
                    suspendInterior(teacher,null);
                    resetBlockage();
                } else endScouting(teacher);
            }
        }

        private boolean stepUnavailable(BlockPos feet,boolean probing) {
            if (failedSteps.containsKey(feet) || probing && failedAtEntrance.contains(feet)) return true;
            // A heightmap can offer the top of exactly the obstacle the pair just refused.
            // Its new floor is usable if both real navigators can reach it from their current feet.
            for (BlockPos old:failedSteps.keySet()) {
                if (old.getX()==feet.getX() && old.getZ()==feet.getZ())
                    return currentWorld==null || lastPosition==null || !stepLoaded(currentWorld,lastPosition,feet)
                            || !ExcursionTravel.canWalkPrefix(currentWorld,feet);
            }
            return false;
        }

        private static @Nullable Vec3 groundedPosition(ServerLevel w,@Nullable UUID id) {
            var actor=id==null ? null : w.getEntity(id);
            return actor!=null && actor.isAlive() && actor.onGround() ? actor.position() : null;
        }

        private static boolean changedStance(@Nullable Vec3 before,@Nullable Vec3 now) {
            return before!=null && now!=null &&
                    (Math.hypot(before.x-now.x,before.z-now.z)>=4 || Math.abs(before.y-now.y)>=1);
        }

        private static boolean obstructedMark(ServerLevel w,BlockPos p,@Nullable ExcursionTravelData data) {
            var body=ModContent.ROXY_TUTOR.get().getDimensions().makeBoundingBox(Vec3.atBottomCenterOf(p));
            return w.containsAnyLiquid(body) || w.getBlockCollisions(null,body).iterator().hasNext()
                    || !w.getEntities((Entity)null,body,e->!e.isRemoved() && !e.isSpectator() && !e.noPhysics
                    && (e.blocksBuilding || e instanceof LivingEntity)
                    && (data==null || !e.getUUID().equals(data.teacher) && !e.getUUID().equals(data.horse))).isEmpty();
        }

        /** Only a current, warm BLOCKED receipt reaches here. A field change is not a new
         * physical starting position, and native reachability alone is not a walking receipt. */
        private void rememberFailedStep(ServerLevel w,BlockPos teacher,BlockPos p,long now) {
            var data=ExcursionTravelData.existing(w);
            var tutor=data!=null && data.session!=null ? groundedPosition(w,data.teacher) : Vec3.atBottomCenterOf(teacher);
            var horse=groundedPosition(w,data!=null && data.session!=null ? data.horse : null);
            failedSteps.put(p.immutable(),new FailedStep(tutor,horse,
                    now+LEG_RETRY,obstructedMark(w,p,data),horse!=null && !ExcursionTravel.canWalkPrefix(w,p)));
        }

        private void refreshFailedSteps(ServerLevel w,BlockPos teacher,long now) {
            if(failedSteps.isEmpty()) return;
            var data=ExcursionTravelData.existing(w);
            var position=data!=null && data.session!=null ? groundedPosition(w,data.teacher) : Vec3.atBottomCenterOf(teacher);
            var horse=groundedPosition(w,data!=null && data.session!=null ? data.horse : null);
            failedSteps.values().removeIf(f->now>=f.expires() || changedStance(f.tutor(),position) || changedStance(f.horse(),horse));
            if(now<nextFailureCheck) return;
            var check=failedSteps.entrySet().stream().filter(e->e.getValue().obstructed() || e.getValue().disconnected()).findFirst().orElse(null);
            if(check==null) return;
            // At most one previously observed obstruction or missing native connection is
            // rechecked per 20 active game ticks. Never check a cold column or move either actor.
            nextFailureCheck=now+20;
            var p=check.getKey(); var f=check.getValue();
            if (!missingNow(p) && (f.obstructed() ? !obstructedMark(w,p,data) : ExcursionTravel.canWalkPrefix(w,p))) {
                failedSteps.remove(p);
                failedAtEntrance.remove(p);
            } else failedSteps.putLast(p,f);
        }

        @Nullable Site steeringSite() {
            return steering==null ? null : remembered!=null && steering.equals(rememberedCentre) ? remembered : surveyed.get(steering);
        }

        /** An unexplored bearing, an unloaded saved coordinate and a deferred meadow do not name a landing. */
        @Nullable Site selectedForAssistance(@Nullable Site handedOver) {
            if (handedOver!=null) return handedOver;
            Site selected=steeringSite();
            return !finished && !lookingFromGate && pendingRemembered==null && selected!=null && available(selected) ? selected : null;
        }

        boolean matchesForAssistance(ServerPlayer owner,BuenaVillagePlan village,Site selected,boolean placingTree) {
            return assistanceGround(owner,village,selected,placingTree)==Finding.VALID;
        }

        Finding assistanceGround(ServerPlayer owner,BuenaVillagePlan village,Site selected,boolean placingTree) {
            Survey result=recheck(owner,village,selected,rules);
            Site fresh=result.site();
            if (fresh==null) return result.finding();
            return sameMarks(selected,fresh) || placingTree && selected.plant() && !fresh.plant() && samePositions(selected,fresh)
                    ? Finding.VALID : Finding.STANDING;
        }

        Landing assistedLanding(ServerPlayer owner,BuenaVillagePlan village,Site site,BooleanSupplier movePair) {
            if (pendingRemembered!=null && !sameMarks(pendingRemembered,site)) return Landing.RESELECT;
            return tryEstablish(owner,village,site,mayPlant(site),rules,movePair);
        }

        boolean alreadyTriedBlockedLeg() { return failedLegCount>0; }

        private boolean interiorAvailable(BlockPos intent,BlockPos target,BlockPos teacher) {
            var state=interiors.get(intent);
            return state==null || state.available(target,teacher,this::missingNow);
        }

        private void pauseIncomplete(BlockPos teacher,@Nullable BlockPos missing) {
            BlockPos intent=objective();
            var state=interiors.get(intent);
            var site=sharedProbe==null ? steeringSite() : null;
            if (searchingUnseenSector() && intent!=null && missing==null && scoutApproach!=null
                    && scoutApproach.failed() && !scoutApproach.budgetLimited() && !scoutApproach.needsExploration()
                    && route.refusePublicCrossing(intent)) {
                resetBlockage();
                return;
            }
            if (searchingUnseenSector() && intent!=null && state!=null && !state.walkedPlan() && missing==null && route.tryOtherShoulder(teacher,intent)) return;
            if(state!=null && state.pauseIncomplete(site==null ? intent : site.approach(),teacher,missing,this::missingNow)) issuedVillage=false;
        }

        private void suspendInterior(BlockPos teacher,@Nullable BlockPos missing) {
            BlockPos intent=objective();
            if (intent==null) return;
            var site=sharedProbe==null ? steeringSite() : null;
            interiors.computeIfAbsent(intent,k->new MeadowScoutRoute.Interior()).pause(site==null ? intent : site.approach(),teacher,missing);
            issuedVillage=false;
        }

        private boolean recordArrival(BlockPos teacher) {
            if (exitingVillage || issuedScoutStep==null || issuedFrom==null || issuedGoal==null || !issuedGoal.equals(objective())
                    || horizontalDistanceSquared(teacher,issuedScoutStep)>4 || horizontalDistanceSquared(issuedFrom,teacher)==0) return false;
            var site=sharedProbe==null ? steeringSite() : null;
            if(site!=null && steerStart!=null && horizontalDistanceSquared(issuedFrom,teacher)>=3*3
                    && Math.sqrt(horizontalDistanceSquared(steerStart,site.approach()))-Math.sqrt(horizontalDistanceSquared(teacher,site.approach()))>=24)
                followedSite=true;
            var state=interiors.get(issuedGoal);
            if(!issuedVillage || state==null || !state.arrived(site==null ? issuedGoal : site.approach(),issuedFrom,teacher)) return false;
            suspendInterior(teacher,null);
            if(site!=null) deferRoute(site,teacher);
            else endScouting(teacher);
            clearApproach();
            return true;
        }

        private void endExit() {
            exitingVillage=false; exitFrom=exitAim=missingExit=null; issuedExit=null;
            exitTrail=List.of(); exitOptions=List.of();
        }

        private @Nullable BlockPos walkOut(ServerLevel w,BlockPos teacher,long now) {
            if (!exitingVillage) {
                exitingVillage=true;
                var data=ExcursionTravelData.existing(w);
                exitTrail=data==null ? List.of() : List.copyOf(data.trail);
                exitLimit=exitTrail.size()-1;
                exitFailures=exitWaits=exitLegs=0; nextExitTry=0;
                clearApproach();
            }
            if (issuedExit!=null) {
                if (horizontalDistanceSquared(teacher,issuedExit.feet())<=4) {
                    if (issuedExit.trailIndex()>=0) exitLimit=issuedExit.trailIndex()-1;
                    exitFrom=null; exitFailures=exitWaits=0;
                }
                issuedExit=null;
            }
            if (now<nextExitTry) { scoutNeedsTerrain=missingExit!=null; missingLocal=missingExit; return null; }
            if (exitLegs>=32) { exhaustExit(); return null; }
            if (exitFrom==null || horizontalDistanceSquared(teacher,exitFrom)>=4*4) {
                exitFrom=teacher.immutable(); exitCursor=0; exitSawCold=false; missingExit=null; exitFailures=0;
                failedExits.clear();
                var options=new ArrayList<ExitLeg>();
                var exits=route.exitSteps(teacher);
                if (route.outside(exits.get(0))) options.add(new ExitLeg(exits.get(0),-1));
                // Use only recorded feet from before the retreat. New backtracking samples must
                // not point back to the very obstruction that caused the retreat.
                for (int i=Math.max(0,exitLimit-32);i<=exitLimit;i++) {
                    BlockPos at=exitTrail.get(i).teacher(); long d=horizontalDistanceSquared(teacher,at);
                    if (d>=3*3 && d<=12*12 && options.size()<4) options.add(new ExitLeg(at,i));
                }
                for (var at:exits) {
                    var step=new ExitLeg(at,-1);
                    if(!options.contains(step)) options.add(step);
                }
                exitOptions=options;
            }
            // At most two fresh native probes in one call; try a different trace or boundary on refusal.
            for (int i=0;i<2 && exitCursor<exitOptions.size();i++) {
                var leg=exitOptions.get(exitCursor++);var p=leg.feet();exitAim=p;
                if (exitFailures>=BLOCKED_WAYPOINTS && failedExits.contains(MeadowScoutRoute.Bearing.toward(teacher,p))) continue;
                if (!w.isPositionEntityTicking(p) || !NpcLoadedChunks.ready(w,new AABB(p))) {
                    exitSawCold=true; missingExit=p; continue;
                }
                BlockPos feet=leg.trailIndex()>=0 ? p : surface(w,p.getX(),p.getZ());
                if (feet==null || failedSteps.containsKey(feet) || !ExcursionTravel.canWalkPrefix(w,feet)) continue;
                issuedExit=new ExitLeg(feet,leg.trailIndex());
                exitLegs++;
                issuedScoutStep=feet;issuedFrom=teacher.immutable();issuedGoal=objective();issuedVillage=true;legIssued=true;
                return feet;
            }
            if (exitCursor>=exitOptions.size()) {
                if (exitSawCold && exitWaits++<2) {
                    exitCursor=0;exitSawCold=false;nextExitTry=now+SPACE_WAIT;
                    scoutNeedsTerrain=true;missingLocal=missingExit;exitAim=missingExit;
                } else exhaustExit();
            }
            return null;
        }

        private double progress(BlockPos teacher) {
            var goal=steering!=null ? steering : frontierGoal;
            var b = goal == null ? (bearingIndex < bearings.size() ? bearings.get(bearingIndex) : MeadowScoutRoute.Bearing.SOUTH)
                    : MeadowScoutRoute.Bearing.toward(gate,goal);
            return (teacher.getX()-gate.getX())*b.x + (teacher.getZ()-gate.getZ())*b.z;
        }

        private void noteMovement(BlockPos teacher) {
            lastPosition=teacher.immutable();
            if (failedEntrance!=null && horizontalDistanceSquared(teacher,failedEntrance)>=4*4) {
                failedEntrance=null;
                failedAtEntrance.clear();
            }
            furthestDistanceSquared = Math.max(furthestDistanceSquared, horizontalDistanceSquared(gate,teacher));
            if (horizontalDistanceSquared(gate,teacher)>=MIN_DISTANCE*MIN_DISTANCE)
                reachedSectors.add(MeadowScoutRoute.Bearing.toward(gate,teacher));
            if (stalledToward==null) return;
            if (issuedFrom!=null && issuedScoutStep!=null && MeadowScoutRoute.advancedAlong(issuedFrom,issuedScoutStep,teacher)
                    || MeadowScoutRoute.advancedAlong(stallStart,stalledToward,teacher)) resetBlockage();
        }

        private void observeStall(BlockPos teacher,BlockPos toward) {
            if (stalledToward!=null) return;
            stalledToward=toward.immutable();
            stallStart=teacher.immutable();
        }

        private void resetBlockage() {
            stalledToward=stallStart=null;
            blockedRoutes.clear();
            blockedFans = 0;
            failedLegCount=0;
            lastBlockedFan = Long.MIN_VALUE;
        }

        private void clearApproach() {
            scoutApproach=null;
            approachBearing=null;
            pendingLeg=null;
            retryApproach=0;
            waitingLegSince=-1;
            planningVillage=false;
        }

        private void endScouting(BlockPos teacher) {
            allowRough = true;
            var known=steeringSite();
            boolean sharedDoor=known!=null && (sharedProbe!=null || !followedSite
                    && (blockedRoutes.isEmpty() || steerStart!=null && horizontalDistanceSquared(steerStart,teacher)<8*8)
                    && horizontalDistanceSquared(gate,teacher)<48*48 && currentWorld!=null && ExcursionTravel.villageWalk(currentWorld)!=null);
            if ((steering==null || sharedDoor) && !blockedRoutes.isEmpty()) {
                if (failedEntrance==null) failedEntrance=teacher.immutable();
                failedAtEntrance.addAll(blockedRoutes);
            }
            if (steering==null && frontier!=null) { closeFrontier(true); return; }
            if (sharedDoor) {
                // The stationary party has tested one common doorway, not a separate route to
                // every measured meadow. Keep this site and find an independent way out first.
                if(sharedAttempts>=3) { exhaustExit(); return; }
                if(sharedFrom==null) sharedFrom=teacher.immutable();
                if(sharedProbe==null) suspendInterior(teacher,null);
                var side=known.approach().getX()>=gate.getX() ? MeadowScoutRoute.Bearing.EAST : MeadowScoutRoute.Bearing.WEST;
                var other=side==MeadowScoutRoute.Bearing.EAST ? MeadowScoutRoute.Bearing.WEST : MeadowScoutRoute.Bearing.EAST;
                boolean lateral=Math.abs(known.approach().getX()-gate.getX())>Math.abs(known.approach().getZ()-gate.getZ());
                var exits=lateral ? List.of(side,MeadowScoutRoute.Bearing.NORTH,other) : List.of(MeadowScoutRoute.Bearing.NORTH,side,other);
                sharedProbe=exits.get(sharedAttempts++).target(gate,rules.maxDistance()+3);
                clearApproach(); resetBlockage();
                return;
            }
            var bearing=steering!=null ? MeadowScoutRoute.Bearing.toward(gate,steering)
                    : bearingIndex<bearings.size() ? bearings.get(bearingIndex) : null;
            if (bearing!=null) {
                if (reachedSectors.contains(bearing)) completedBearings.add(bearing);
                else blockedBearings.add(bearing); // Only this local entrance was tested.
            }
            if (steering != null) {
                var candidate=remembered!=null && steering.equals(rememberedCentre) ? remembered : surveyed.get(steering);
                if (candidate!=null) deferRoute(candidate,teacher);
                else { blockedFrom.put(steering,teacher.immutable()); aimAt(null); }
            }
            while (bearingIndex < bearings.size() && (completedBearings.contains(bearings.get(bearingIndex))
                    || blockedBearings.contains(bearings.get(bearingIndex)))) bearingIndex++;
            // A different compass heading does not make the very same blocked local footstep usable.
            clearApproach();
            resetBlockage();
            if (bearingIndex == bearings.size() && furthestDistanceSquared < MIN_DISTANCE*MIN_DISTANCE
                    && (firstPoll<0 || fullPass && unknown.isEmpty())
                    && surveyed.values().stream().noneMatch(this::available)) finished = true;
        }

        private void exhaustExit() { exitBlocked=true; finished=true; }
        boolean blockedExit() { return exitBlocked; }
        boolean observingGate() { return lookingFromGate; }

        /** Recheck the whole proposal before committing it. A body gets a short grace period.
         * A root still occupied afterwards is temporarily skipped, not marked as bad terrain. */
        Landing land(ServerPlayer owner, BuenaVillagePlan plan, Site site, long now) {
            if (pendingRemembered!=null && !sameMarks(pendingRemembered,site)) return Landing.RESELECT;
            if (site.root().equals(waitingRoot) && now >= waitStarted && now < nextSpaceCheck)
                return Landing.WAIT;
            Landing result = tryEstablish(owner, plan, site, mayPlant(site), rules);
            if (result.missingTerrain()) {
                BlockPos key=site.centre().atY(0);
                surveyed.remove(key);
                if (remembered!=null && sameMarks(remembered,site)) {
                    remembered=null;
                    pendingRemembered=site;
                    rememberedLandingSince=now;
                }
                // This can be an off-grid proposal. The coarse cursor will never visit its key.
                pendingLandings.put(key,site);
                unknown.put(key,now+SPACE_RETRY);
                aimAt(null);
                waitingRoot = null;
                return result;
            }
            if (!result.waitingForSpace()) {
                waitingRoot = null;
                if (result.site() == null) reject(site);
                return result;
            }
            if (!site.root().equals(waitingRoot) || now < waitStarted) {
                waitingRoot = site.root();
                waitStarted = now;
            }
            if (now - waitStarted >= SPACE_WAIT) {
                busyRoots.put(site.root(), now + DEFER_BUSY);
                steering = null;
                waitingRoot = null;
                return Landing.RESELECT;
            }
            nextSpaceCheck = now + SPACE_RETRY;
            return Landing.WAIT;
        }

        void reject(Site site) {
            BlockPos centre = site.centre().atY(0);
            surveyed.remove(centre);
            pendingLandings.remove(centre);
            unknown.remove(centre);
            routeDeferrals.remove(centre);
            rejected.add(centre);
            if (centre.equals(steering)) steering = null;
            if (remembered != null && remembered.root().equals(site.root())) {
                remembered = null;
                rememberedCentre = null;
            }
            if (site==pendingRemembered) { pendingRemembered=null; rememberedCentre=null; }
        }

        /** A bounded planner could not connect from this entrance. Retain the measured ground
         * and the original landmark. Only a materially different real approach can retry it. */
        void deferRoute(Site site, BlockPos from) {
            BlockPos key=site.centre().atY(0);
            var entries=routeDeferrals.computeIfAbsent(key,k->new ArrayList<>(MAX_ENTRANCES));
            if (newEntrance(site.approach(),entries,from)) {
                entries.add(from.immutable());
                blockedFrom.put(key,from.immutable());
            }
            if (key.equals(steering)) aimAt(null);
        }

        private static boolean newEntrance(BlockPos target,List<BlockPos> previous,BlockPos from) {
            if (previous.size()>=MAX_ENTRANCES) return false;
            for (BlockPos entry:previous) if(!MeadowScoutRoute.differentEntrance(target,entry,from)) return false;
            return true;
        }

        @Nullable
        Site poll(ServerLevel w, ServerPlayer owner, BuenaVillagePlan plan, BlockPos teacher) {
            if (finished) return null;
            currentWorld=w;
            long now = w.getGameTime();
            if (firstPoll<0) {
                firstPoll=now;
                lookingFromGate=ExcursionTravel.villageWalk(w)!=null && horizontalDistanceSquared(teacher,gate)<=8*8;
            }
            noteMovement(teacher);
            busyRoots.values().removeIf(expiry -> expiry <= now);
            blockedFrom.values().removeIf(from -> horizontalDistanceSquared(teacher,from) >= 24*24);
            boolean inspected = !memoryChecked && now >= nextMemoryCheck && checkMemory(w,owner,plan,now);
            if (finished) return null;
            if (!inspected) inspected=retryLanding(w,owner,plan,now);
            if (!inspected) {
                boolean needFine = (remembered==null || !available(remembered)) && surveyed.values().stream().noneMatch(this::available);
                boolean fineTurn = needFine && (++surveyTurn % 4 == 0);
                if (!(fineTurn && refineNext(w,owner,plan,now)) && !surveyNext(w,owner,plan,now) && needFine)
                    refineNext(w,owner,plan,now);
            }
            if (lookingFromGate && lastGateLook!=now) { lastGateLook=now; activeGateLooks++; }
            if (lookingFromGate && (remembered!=null || fullPass || activeGateLooks>=GATE_LOOK_TICKS)) lookingFromGate=false;

            if (pendingRemembered!=null) {
                // A different valid field may already be in the survey cache. An inconclusive
                // landing cannot replace the saved landmark. Wait for fresh evidence on A.
                var old=pendingRemembered.centre().atY(0);
                aimAt(horizontalDistanceSquared(teacher,old)>9 ? old : null);
                if (now-rememberedLandingSince>=FRONTIER_LIMIT) finished=true;
                return null;
            }

            if (steering == null && bearingIndex < bearings.size() && progress(teacher) >= rules.maxDistance())
                endScouting(teacher);
            Site best = null;
            if (remembered != null && available(remembered)) {
                best = remembered;
            } else if (rememberedCentre != null && !memoryChecked && !blockedFrom.containsKey(rememberedCentre)) {
                // A recorded tree may lie beyond the owner's simulation distance. Guide the party
                // there, but let other ground be considered if a distant structure start stays missing.
                if (horizontalDistanceSquared(teacher,rememberedCentre) <= 16*16 && memoryReachedAt < 0) memoryReachedAt=now;
                if (memoryReachedAt < 0 || now-memoryReachedAt < SPACE_WAIT) {
                    aimAt(rememberedCentre);
                    return null;
                }
            }
            if (best == null && nearRingSeen) {
                Site current=steering==null ? null : surveyed.get(steering);
                boolean following=current!=null && available(current) && (sharedProbe!=null || legIssued || horizontalDistanceSquared(gate,teacher)>12*12);
                double switchLimit=following ? Math.sqrt(horizontalDistanceSquared(teacher,current.approach()))-ROUTE_SWITCH_SAVING : Double.POSITIVE_INFINITY;
                if (following) best=current;
                double bestScore=Double.POSITIVE_INFINITY;
                for (Site s : surveyed.values()) {
                    if (!available(s)) continue;
                    if (s.relief()>1 && !allowRough && horizontalDistanceSquared(gate,teacher)>=MIN_DISTANCE*MIN_DISTANCE
                            && !s.centre().atY(0).equals(steering)) continue;
                    // Once under way, a new route must substantially beat even the straight-line
                    // lower bound to the current approach. Scenery alone cannot turn the party around.
                    if (following && (s==current || switchLimit<0 || horizontalDistanceSquared(teacher,s.approach())>switchLimit*switchLimit)) continue;
                    double travel=route.estimatedLength(teacher,s.approach());
                    if (travel>switchLimit) continue;
                    double score=travel+(s.plant()?20:0)+4*s.relief()+MeadowScoutRoute.Bearing.toward(gate,s.centre()).ordinal();
                    if (best==null || score<bestScore || score==bestScore && s.centre().compareTo(best.centre())<0) {
                        best=s;
                        bestScore=score;
                    }
                }
            }
            if (best != null) {
                if (frontier!=null) closeFrontier(false);
                aimAt(best.centre());
                if(sharedProbe!=null && sharedFrom!=null && horizontalDistanceSquared(teacher,sharedFrom)>=24*24
                        && (interiorAvailable(steering,best.approach(),teacher) || route.open(teacher,best.approach())
                        && horizontalDistanceSquared(gate,teacher)>=MIN_DISTANCE*MIN_DISTANCE)) {
                    sharedProbe=null;
                    clearApproach(); resetBlockage();
                }
                // Choosing a direction at the gate never establishes a tree there. The party
                // must first walk out of the village; commit still rechecks it beside the actual tree.
                boolean readyToLand = best==remembered || best.relief()<=1 || allowRough
                        || horizontalDistanceSquared(teacher,best.centre())<=8*8
                        || followedSite && horizontalDistanceSquared(teacher,best.approach())<=32*32;
                if (readyToLand && horizontalDistanceSquared(gate,teacher) >= MIN_DISTANCE*MIN_DISTANCE && route.open(teacher,best.approach())
                        && areaReady(w,best.centre())) return best;
            } else {
                aimAt(null);
                sharedProbe=null;
                if (bearingIndex >= bearings.size() && fullPass && busyRoots.isEmpty()) finalFrontier(w,teacher,now);
            }
            return null;
        }

        private boolean available(Site s) {
            BlockPos key=s.centre().atY(0);
            if (busyRoots.containsKey(s.root()) || blockedFrom.containsKey(key)) return false;
            var entries=routeDeferrals.get(key);
            return entries==null || lastPosition!=null && newEntrance(s.approach(),entries,lastPosition);
        }

        private void aimAt(@Nullable BlockPos point) {
            BlockPos next = point == null ? null : point.atY(0);
            if (!java.util.Objects.equals(steering,next)) {
                steering=next;
                followedSite=false;
                steerStart=lastPosition;
                scoutNeedsTerrain=false; missingLocal=null;
                clearApproach();
                resetBlockage();
            }
        }

        private boolean surveyNext(ServerLevel world, ServerPlayer owner, BuenaVillagePlan plan, long now) {
            int budget=Math.min(32,candidates.size());
            while (budget-- > 0) {
                BlockPos at=candidates.get(cursor++);
                if (cursor==candidates.size()) { cursor=0; fullPass=true; }
                if (fullPass || horizontalDistanceSquared(gate,candidates.get(cursor)) > (MIN_DISTANCE+16)*(MIN_DISTANCE+16))
                    nearRingSeen=true;
                if (rejected.contains(at) || surveyed.containsKey(at) || pendingLandings.containsKey(at)
                        || unknown.getOrDefault(at,Long.MIN_VALUE)>now) continue;
                if (touchesVillage(plan,at,RADIUS,true)) { rejected.add(at); unknown.remove(at); continue; }
                if (!areaReady(world,at)) { unknown.put(at,now+40); continue; }
                Finding reason=inspectPoint(world,owner,plan,at,now);
                if (reason==Finding.TREE || reason==Finding.STANDING || reason==Finding.SHELTER
                        || reason==Finding.GROUND || reason==Finding.RELIEF) treeTiles.addLast(at);
                return true;
            }
            return false;
        }

        private Finding inspectPoint(ServerLevel w, ServerPlayer owner, BuenaVillagePlan plan, BlockPos at, long now) {
            Survey result=survey(w,owner,plan,at,rules);
            if (result.finding()==Finding.UNKNOWN) unknown.put(at,now+40);
            else {
                unknown.remove(at);
                surveyProgress++;
                if (result.site()==null) rejected.add(at);
                else surveyed.put(at,result.site());
            }
            return result.finding();
        }

        /** Retry the selected geometry, without planting or touching the saved field. A recovered
         * coarse, offset or remembered site gets exactly the same physical recheck at commitment. */
        private boolean retryLanding(ServerLevel w, ServerPlayer owner, BuenaVillagePlan plan, long now) {
            for (int i=Math.min(8,pendingLandings.size()); i>0; i--) {
                var next=pendingLandings.pollFirstEntry();
                var key=next.getKey(); var site=next.getValue();
                if (unknown.getOrDefault(key,Long.MIN_VALUE)>now) { pendingLandings.put(key,site); continue; }
                Survey result=recheck(owner,plan,site,rules);
                if (result.finding()==Finding.UNKNOWN) {
                    unknown.put(key,now+40); pendingLandings.put(key,site);
                } else if (sameMarks(site,result.site())) {
                    surveyProgress++;
                    unknown.remove(key); surveyed.put(key,result.site());
                    if (site==pendingRemembered) {
                        remembered=result.site(); rememberedCentre=key;
                        pendingRemembered=null;
                    }
                } else reject(site);
                return true;
            }
            return false;
        }

        /** At most one failed coarse tile (64 height columns) OR one complete offset inspection.
         * The coarse scan retains three out of four calls while both queues have work. */
        private boolean refineNext(ServerLevel w, ServerPlayer owner, BuenaVillagePlan plan, long now) {
            for (int i=Math.min(8,fine.size()); i>0; i--) {
                BlockPos p=fine.removeFirst();
                if (rejected.contains(p) || surveyed.containsKey(p) || pendingLandings.containsKey(p)) continue;
                if (touchesVillage(plan,p,RADIUS,true)) { rejected.add(p); unknown.remove(p); continue; }
                if (unknown.getOrDefault(p,Long.MIN_VALUE)>now) { fine.addLast(p); continue; }
                if (!areaReady(w,p)) { unknown.put(p,now+40); fine.addLast(p); continue; }
                if (inspectPoint(w,owner,plan,p,now)==Finding.UNKNOWN) fine.addLast(p);
                return true;
            }
            for (int i=Math.min(8,treeTiles.size()); i>0; i--) {
                BlockPos tile=treeTiles.removeFirst();
                if (!areaReady(w,tile)) { unknown.put(tile,now+40); treeTiles.addLast(tile); continue; }
                unknown.remove(tile);
                surveyProgress++;
                for (BlockPos p : refinements(w,plan,tile,rules)) {
                    if (protectedCentre!=null && horizontalDistanceSquared(p,protectedCentre)<=RADIUS*RADIUS) continue;
                    if (!rejected.contains(p) && !surveyed.containsKey(p) && proposedFine.add(p)) fine.addLast(p);
                }
                return true;
            }
            return false;
        }

        /** After all measured bearings, give unresolved ground a bounded, directed last look.
         * These limits are per trip; they never mark a cold field invalid or issue a chunk ticket. */
        private void finalFrontier(ServerLevel w,BlockPos teacher,long now) {
            boolean tick=lastFrontierTick!=now;
            lastFrontierTick=now;
            if (observedProgress!=surveyProgress) { observedProgress=surveyProgress; drainTicks=0; }
            if (frontier!=null && !unknown.containsKey(frontier)) closeFrontier(false);
            if (frontier!=null && tick && (triedFrontierStep || frontierGoal==null || horizontalDistanceSquared(teacher,frontierGoal)<=4)) {
                frontierTicks++;
                if (horizontalDistanceSquared(teacher,frontier)<=9) reachedFrontier=true;
                if (frontierGoal!=null) {
                    double remaining=Math.sqrt(horizontalDistanceSquared(teacher,frontierGoal));
                    if (remaining+2<nearestFrontier) { nearestFrontier=remaining; stalledFrontierTicks=0; }
                    else stalledFrontierTicks++;
                } else stalledFrontierTicks++;
                if ((frontierGoal==null || horizontalDistanceSquared(teacher,frontierGoal)<=4) && frontierTicks%20==0)
                    setFrontierGoal(missingDirection(w,frontier,reachedFrontier),teacher);
                if (stalledFrontierTicks>=FRONTIER_STALL || frontierTicks>=FRONTIER_LIMIT) closeFrontier(true);
            }
            if (frontier!=null) return;
            if (triedFrontiers.size()<FINAL_FRONTIERS) {
                BlockPos nearest=null;
                long best=Long.MAX_VALUE;
                int bestPriority=Integer.MAX_VALUE;
                var triedSectors=java.util.EnumSet.noneOf(MeadowScoutRoute.Bearing.class);
                for (var tried:triedFrontiers) triedSectors.add(MeadowScoutRoute.Bearing.toward(gate,tried));
                for (BlockPos p:unknown.keySet()) {
                    if (triedFrontiers.contains(p)) continue;
                    var sector=MeadowScoutRoute.Bearing.toward(gate,p);
                    int priority=(triedSectors.contains(sector) ? 2 : 0)+(reachedSectors.contains(sector) ? 1 : 0);
                    long distance=horizontalDistanceSquared(teacher,p);
                    if (priority<bestPriority || priority==bestPriority
                            && (distance<best || distance==best && nearest!=null && p.compareTo(nearest)<0)) {
                        nearest=p; best=distance; bestPriority=priority;
                    }
                }
                if (nearest!=null) {
                    frontier=nearest; frontierTicks=stalledFrontierTicks=drainTicks=0; triedFrontierStep=false;
                    reachedFrontier=horizontalDistanceSquared(teacher,nearest)<=9;
                    setFrontierGoal(missingDirection(w,nearest,reachedFrontier),teacher);
                    return;
                }
            }
            // Remaining queued checks can still deliver a known field. Bound a quiet drain if
            // they depend on the same missing chunks after the last real approach.
            if (unknown.isEmpty() && fine.isEmpty() && treeTiles.isEmpty() && memoryChecked
                    || tick && ++drainTicks>=FRONTIER_STALL) finished=true;
        }

        private void setFrontierGoal(@Nullable BlockPos next,BlockPos teacher) {
            if (next!=null && horizontalDistanceSquared(teacher,next)<=1) next=null;
            if (java.util.Objects.equals(frontierGoal,next)) return;
            frontierGoal=next;
            nearestFrontier=next==null ? 0 : Math.sqrt(horizontalDistanceSquared(teacher,next));
            clearApproach();
        }

        private void closeFrontier(boolean attempted) {
            if (attempted) triedFrontiers.add(frontier);
            frontier=frontierGoal=null;
            clearApproach(); resetBlockage();
        }

        private static @Nullable BlockPos missingDirection(ServerLevel w,BlockPos field,boolean reached) {
            if (!reached) return field;
            for (int cx=(field.getX()-RADIUS-3)>>4;cx<=(field.getX()+RADIUS+3)>>4;cx++)
                for (int cz=(field.getZ()-RADIUS-3)>>4;cz<=(field.getZ()+RADIUS+3)>>4;cz++) {
                    var c=w.getChunkSource().getChunkNow(cx,cz);
                    if (c==null) return towardChunk(field,new ChunkPos(cx,cz));
                    for (var refs:c.getAllReferences().values()) for (long id:refs) {
                        var start=new ChunkPos(id);
                        if (w.getChunkSource().getChunkNow(start.x,start.z)==null) return towardChunk(field,start);
                    }
                }
            return null;
        }

        private static BlockPos towardChunk(BlockPos field,ChunkPos missing) {
            // A remote reference gives a bearing, not a new search radius.
            int x=missing.getMiddleBlockX()-field.getX(), z=missing.getMiddleBlockZ()-field.getZ();
            double scale=8/Math.max(8,Math.hypot(x,z));
            return field.offset((int)Math.round(x*scale),0,(int)Math.round(z*scale));
        }

        /** Returns true only when this tick's detailed survey budget has been used. */
        private boolean checkMemory(ServerLevel w, ServerPlayer owner, BuenaVillagePlan plan, long now) {
            Memory saved=Memory.read(w);
            if (saved != null && saved.invalid != null) { finished=true; return false; }
            if (saved == null || !plan.id.equals(saved.village) || saved.centre==null || !inBand(gate,saved.centre,rules)) {
                rememberedCentre=null;
                memoryChecked=true;
                return false;
            }
            if (protectedRoot==null) {
                protectedRoot=saved.root;
                protectedCentre=saved.centre;
                for (BlockPos at:candidates)
                    if (horizontalDistanceSquared(at,saved.centre)<=RADIUS*RADIUS) rejected.add(at);
            }
            rememberedCentre=saved.centre.atY(0);
            nextMemoryCheck=now+20;
            if (!areaReady(w,saved.centre)) { unknown.put(rememberedCentre,nextMemoryCheck); return false; }
            Survey result=inspect(w,owner,plan,saved.centre,saved.root,saved.face,saved.shelterGround,rules);
            if (result.finding()!=Finding.UNKNOWN) {
                unknown.remove(rememberedCentre);
                memoryChecked=true;
                remembered=result.site();
                if (remembered==null) rememberedCentre=null;
            } else unknown.put(rememberedCentre,nextMemoryCheck);
            return true;
        }

        boolean exhausted() {
            return finished;
        }

        boolean mayPlant(Site s) {
            return s.plant() && !s.root().equals(protectedRoot);
        }
    }

    static long horizontalDistanceSquared(BlockPos a, BlockPos b) {
        long x = (long) a.getX() - b.getX(), z = (long) a.getZ() - b.getZ();
        return x * x + z * z;
    }

    static boolean inBand(BlockPos gate, BlockPos p) {
        return inBand(gate, p, RULES);
    }

    static boolean inBand(BlockPos gate, BlockPos p, Rules rules) {
        long x = (long) p.getX() - gate.getX(), z = (long) p.getZ() - gate.getZ();
        if (rules.arc() == Arc.SOUTH_CONE && Math.abs(x) > z || rules.arc() == Arc.SOUTH_HALF && z < 0) return false;
        long distance = x * x + z * z;
        return distance >= MIN_DISTANCE * MIN_DISTANCE && distance <= (long) rules.maxDistance() * rules.maxDistance();
    }

    static List<BlockPos> candidates(BlockPos gate, Rules rules) {
        int edge = rules.maxDistance() / 8 * 8;
        List<BlockPos> points = new ArrayList<>();
        for (int z = -edge; z <= edge; z += 8) for (int x = -edge; x <= edge; x += 8) {
            BlockPos p = gate.atY(0).offset(x, 0, z);
            if (inBand(gate, p, rules)) points.add(p);
        }
        return points;
    }

    /** A cheap second look at one already-loaded 8x8 tile, not another exhaustive grid.
     * Only the ordinary survey can approve any proposed centre. */
    static List<BlockPos> refinements(ServerLevel w, BuenaVillagePlan v, BlockPos tile, Rules rules) {
        if (!areaReady(w,tile)) return List.of();
        BlockPos root=null;
        for (int dx=-4;dx<4;dx++) for (int dz=-4;dz<4;dz++) {
            int x=tile.getX()+dx, z=tile.getZ()+dz;
            LevelChunk chunk=w.getChunkSource().getChunkNow(x>>4,z>>4);
            if (chunk==null) return List.of();
            BlockPos top=new BlockPos(x,chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x&15,z&15),z);
            BlockState log=chunk.getBlockState(top);
            if (!treeLog(log) || log.getValue(RotatedPillarBlock.AXIS)!=Direction.Axis.Y) continue;
            BlockPos bottom=top;
            while (top.getY()-bottom.getY()<=16 && chunk.getBlockState(bottom.below()).equals(log)) bottom=bottom.below();
            int height=top.getY()-bottom.getY();
            if (height<2 || height>16 || !soil(chunk.getBlockState(bottom.below()))) continue;
            if (root!=null) return List.of();
            root=bottom;
        }
        if (root==null) return List.of();
        BlockPos gate=new BlockPos(v.originX+88,0,v.originZ+175);
        List<BlockPos> hints=new ArrayList<>(4);
        for (int dx=-6; dx<=6; dx+=12) for (int dz=-6; dz<=6; dz+=12) {
            BlockPos p=root.offset(dx,0,dz).atY(0);
            if (inBand(gate,p,rules) && !touchesVillage(v,p,RADIUS,true) && plausibleAround(w,p,root,rules)) hints.add(p);
        }
        return hints;
    }

    private static boolean plausibleAround(ServerLevel w, BlockPos p, BlockPos root, Rules rules) {
        int min=root.getY()-1, max=min;
        for (int[] d:GROUND_SAMPLES) {
            int x=p.getX()+d[0], z=p.getZ()+d[1];
            if (x==root.getX() && z==root.getZ()) continue;
            LevelChunk chunk=w.getChunkSource().getChunkNow(x>>4,z>>4);
            // Keep a hint whose sample is unknown. Its full inspection will wait for the area.
            if (chunk==null) continue;
            int y=chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x&15,z&15);
            BlockState floor=chunk.getBlockState(new BlockPos(x,y,z));
            if (!soil(floor) && !(rules.fringeColumns()>0 && d[0]*d[0]+d[1]*d[1]>=64 && fringeSoil(floor))) return false;
            min=Math.min(min,y); max=Math.max(max,y);
            if (max-min>3) return false;
        }
        return true;
    }

    private static boolean touchesVillage(BuenaVillagePlan v, BlockPos p, int reach, boolean circle) {
        return touchesVillage(v.originX,v.originZ,p,reach,circle);
    }

    private static boolean touchesVillage(int originX,int originZ,BlockPos p,int reach,boolean circle) {
        int x = p.getX() - originX, z = p.getZ() - originZ;
        long dx = Math.max(0, Math.max(BuenaVillageLayout.MIN - x, x - BuenaVillageLayout.MAX));
        long dz = Math.max(0, Math.max(BuenaVillageLayout.MIN - z, z - BuenaVillageLayout.MAX));
        return circle ? dx * dx + dz * dz <= (long) reach * reach : dx <= reach && dz <= reach;
    }

    private static boolean areaReady(ServerLevel w, BlockPos pos) {
        return NpcLoadedChunks.ready(w, new AABB(pos).inflate(RADIUS + 3, 0, RADIUS + 3));
    }

    static @Nullable BlockPos surface(ServerLevel w, int x, int z) {
        LevelChunk chunk = w.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) return null;
        int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15);
        BlockPos feet = new BlockPos(x, y + 1, z);
        if (w.isOutsideBuildHeight(feet.below())
                || w.isOutsideBuildHeight(feet.above())
                || !NpcLoadedChunks.ready(w, new AABB(feet))
                || !w.getWorldBorder().isWithinBounds(feet)) return null;
        var ground = w.getBlockState(feet.below());
        double support = ground.getCollisionShape(w, feet.below()).max(Direction.Axis.Y, 0.5, 0.5);
        return ground.getFluidState().isEmpty()
                        && support >= 0.5
                        && support <= 1.0
                        && !ground.is(BlockTags.LOGS)
                        && !ground.is(Blocks.FARMLAND)
                        && !ground.is(Blocks.MAGMA_BLOCK)
                        && !ground.is(Blocks.CACTUS)
                        && !ground.is(Blocks.CAMPFIRE)
                        && !ground.is(Blocks.SOUL_CAMPFIRE)
                        && !ground.is(Blocks.POWDER_SNOW)
                        && w.getBlockState(feet).getFluidState().isEmpty()
                        && w.getBlockState(feet).getCollisionShape(w, feet).isEmpty()
                        && w.getBlockState(feet.above()).getFluidState().isEmpty()
                        && w.getBlockState(feet.above())
                                .getCollisionShape(w, feet.above())
                                .isEmpty()
                ? feet
                : null;
    }

    static boolean grass(BlockState state) {
        return state.isAir()
                || state.is(Blocks.SHORT_GRASS)
                || state.is(Blocks.TALL_GRASS)
                || state.is(Blocks.FERN)
                || state.is(BlockTags.SMALL_FLOWERS);
    }

    static boolean soil(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK)
                || state.is(Blocks.DIRT)
                || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.ROOTED_DIRT)
                || state.is(Blocks.PODZOL);
    }

    private static boolean fringeSoil(BlockState state) {
        return state.is(Blocks.GRAVEL) || state.is(Blocks.SAND) || state.is(Blocks.STONE);
    }

    private static boolean fringePlant(BlockState state) {
        return state.is(Blocks.LARGE_FERN) || state.is(Blocks.LILAC) || state.is(Blocks.PEONY)
                || state.is(Blocks.ROSE_BUSH) || state.is(Blocks.SUNFLOWER);
    }

    /**
     * Conservative around structures, including when their referenced start is not resident. No
     * locate or getChunk.
     */
    private static Finding structures(ServerLevel w, BlockPos centre, int y) {
        for (int cx = (centre.getX() - RADIUS) >> 4; cx <= (centre.getX() + RADIUS) >> 4; cx++)
            for (int cz = (centre.getZ() - RADIUS) >> 4;
                    cz <= (centre.getZ() + RADIUS) >> 4;
                    cz++) {
                LevelChunk chunk = w.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) return Finding.UNKNOWN;
                for (BlockPos be : chunk.getBlockEntitiesPos())
                    if (Math.abs(be.getX() - centre.getX()) <= RADIUS
                            && Math.abs(be.getZ() - centre.getZ()) <= RADIUS
                            && be.getY() >= y - 4
                            && be.getY() <= y + 15) return Finding.STRUCTURE;
                for (var ref : chunk.getAllReferences().entrySet())
                    for (long packed : ref.getValue()) {
                        ChunkPos start = new ChunkPos(packed);
                        LevelChunk startChunk = w.getChunkSource().getChunkNow(start.x, start.z);
                        if (startChunk == null) return Finding.UNKNOWN;
                        var structure = startChunk.getStartForStructure(ref.getKey());
                        if (structure == null) return Finding.STRUCTURE;
                        if (structure.isValid()
                                && structure
                                        .getBoundingBox()
                                        .intersects(
                                                new net.minecraft.world.level.levelgen.structure
                                                        .BoundingBox(
                                                        centre.getX() - RADIUS,
                                                        y - 4,
                                                        centre.getZ() - RADIUS,
                                                        centre.getX() + RADIUS,
                                                        y + 15,
                                                        centre.getZ() + RADIUS))) return Finding.STRUCTURE;
                    }
            }
        return Finding.VALID;
    }

    @Nullable
    static Site inspect(
            ServerLevel w,
            ServerPlayer owner,
            BlockPos requested,
            @Nullable BlockPos existingRoot) {
        return inspect(w, owner, null, requested, existingRoot, null, null, RULES).site();
    }

    /** Non-loading and read-only. The live director and the seed census share these predicates. */
    static Survey survey(ServerLevel w, ServerPlayer owner, BuenaVillagePlan village, BlockPos centre, Rules rules) {
        return inspect(w, owner, village, centre, null, null, null, rules);
    }

    private static Survey inspect(
            ServerLevel w,
            ServerPlayer owner,
            @Nullable BuenaVillagePlan village,
            BlockPos requested,
            @Nullable BlockPos existingRoot,
            @Nullable Direction preferredFace,
            @Nullable BlockPos shelterGround,
            Rules rules) {
        if (village != null) {
            BlockPos gate = new BlockPos(village.originX + 88, 0, village.originZ + 175);
            if (!inBand(gate, requested, rules)) return Survey.refused(Finding.BAND);
            if (touchesVillage(village, requested, RADIUS, true)) return Survey.refused(Finding.VILLAGE);
        }
        if (!areaReady(w, requested)) return Survey.refused(Finding.UNKNOWN);
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        BlockPos trunk = null;
        boolean leaves = false;
        int fringeColumns = 0;
        for (int dx = -RADIUS; dx <= RADIUS; dx++)
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                if (dx * dx + dz * dz > RADIUS * RADIUS) continue;
                int x = requested.getX() + dx, z = requested.getZ() + dz;
                LevelChunk c = w.getChunkSource().getChunkNow(x >> 4, z >> 4);
                if (c == null) return Survey.refused(Finding.UNKNOWN);
                int top = c.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
                BlockPos floor = new BlockPos(x, top, z);
                int descent = 0;
                boolean fringe = false;
                while (!w.isOutsideBuildHeight(floor)) {
                    var b = c.getBlockState(floor);
                    if (soil(b)) break;
                    if (rules.fringeColumns() > 0 && dx*dx + dz*dz >= 64 && fringeSoil(b)) { fringe = true; break; }
                    if (++descent > 16 || !b.getFluidState().isEmpty()) return Survey.refused(Finding.GROUND);
                    if (b.is(BlockTags.LEAVES)) leaves = true;
                    // Stripped logs, planks and wood with bark on every side are visible signs
                    // of construction; a planted exam oak uses ordinary upright logs.
                    else if (!treeLog(b) && !grass(b)) {
                        if (rules.fringeColumns() == 0 || dx*dx + dz*dz < 64 || !fringePlant(b)) return Survey.refused(Finding.GROUND);
                        fringe = true;
                    }
                    floor = floor.below();
                }
                if (fringe && ++fringeColumns > rules.fringeColumns()) return Survey.refused(Finding.GROUND);
                if (w.isOutsideBuildHeight(floor)
                        || !w.getWorldBorder().isWithinBounds(floor)
                        || !w.mayInteract(owner, floor)) return Survey.refused(Finding.PROTECTION);
                min = Math.min(min, floor.getY());
                max = Math.max(max, floor.getY());
                if (max - min > 3) return Survey.refused(Finding.RELIEF);
                BlockPos foot = floor.above();
                if (treeLog(c.getBlockState(foot))) {
                    if (trunk != null || !soil(c.getBlockState(floor))) return Survey.refused(Finding.TREE);
                    trunk = foot;
                }
            }
        if ((trunk != null) != leaves || (existingRoot != null && !existingRoot.equals(trunk)))
            return Survey.refused(Finding.TREE);
        Finding structure = structures(w, requested, min);
        if (structure != Finding.VALID) return Survey.refused(structure);
        BlockPos root = trunk;
        boolean plant = root == null;
        if (plant) root = surface(w, requested.getX() + 2, requested.getZ());
        if (root == null
                || Math.abs(root.getX() - requested.getX()) > 6
                || Math.abs(root.getZ() - requested.getZ()) > 6) return Survey.refused(Finding.TREE);
        if (village != null && touchesVillage(village, root, 2, false)) return Survey.refused(Finding.VILLAGE);
        if (plant ? checkedTreeBlocks(owner, root) == null : !hasCrown(w, root)) return Survey.refused(Finding.TREE);
        // Test all faces of the actual trunk. A poor standing spot on one side does not
        // invalidate an otherwise usable tree. The horse needs substantially more room than Roxy.
        var centre = new BlockPos(requested.getX(), min + 1, requested.getZ());
        var teacherSize = ModContent.ROXY_TUTOR.get().getDimensions();
        var horseSize = ModContent.CARAVAGGIO.get().getDimensions();
        Direction first = preferredFace;
        if (first == null && existingRoot == null && shelterGround == null
                && w.dimension() == net.minecraft.world.level.Level.OVERWORLD
                && w.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed) {
            first = fixed.layout(w.getChunkSource().randomState()).preferredExamFace(centre, root);
        }
        if (first == null) first = Direction.EAST;
        Finding failure = Finding.STANDING;
        for (int side = 0; side < 4; side++) {
            Direction face =
                    switch (side) {
                        case 0 -> first;
                        case 1 -> first.getClockWise();
                        case 2 -> first.getOpposite();
                        default -> first.getCounterClockWise();
                    };
            var tie = root.relative(face, 2).relative(face.getClockWise());
            var mark = root.relative(face, 3).relative(face.getCounterClockWise(), 3);
            var besideTrunk = root.relative(face);
            BlockPos tetherFeet = surface(w, besideTrunk.getX(), besideTrunk.getZ());
            var onLeft = besideTrunk.relative(face.getCounterClockWise());
            BlockPos approach = surface(w, onLeft.getX(), onLeft.getZ());
            BlockPos horse = surface(w, tie.getX(), tie.getZ());
            BlockPos teacher = surface(w, mark.getX(), mark.getZ());
            var flank = tie.relative(face.getCounterClockWise());
            BlockPos kneeling = surface(w, flank.getX(), flank.getZ());
            if (horse != null
                    && teacher != null
                    && kneeling != null && kneeling.getY() == horse.getY()
                    && tetherFeet != null
                    && approach != null && Math.abs(approach.getY()-tetherFeet.getY()) <= 1
                    && (tetherFeet.getY() == root.getY() || tetherFeet.getY() == root.getY() + 1)
                    && Math.abs(teacher.getY() - horse.getY()) <= 1
                    && Math.abs(root.getY() - horse.getY()) <= 1
                    && w.canSeeSky(teacher)) {
                Site site = new Site(centre, root, teacher, horse, approach, tetherFeet, face, plant, max - min);
                Vec3 horseFeet = Vec3.atBottomCenterOf(horse);
                Vec3 healingFeet = horseFeet.relative(face.getCounterClockWise(),
                        (teacherSize.width() + horseSize.width()) * .5 + .062);
                if (safeMark(w, centre, Vec3.atBottomCenterOf(teacher), teacherSize)
                        && safeMark(w, centre, Vec3.atBottomCenterOf(approach), teacherSize)
                        && safeMark(w, centre, site.tetherPose(), teacherSize)
                        && safeMark(w, centre, healingFeet, teacherSize)
                        && safeMark(w, centre, horseFeet, horseSize)) {
                    failure = Finding.SHELTER;
                    Shelter shelter = GraduationShelterGround.find(w, site, shelterGround, rules.oneStep());
                    if (shelter != null) return new Survey(Finding.VALID, site.withShelter(shelter));
                }
            }
        }
        return Survey.refused(failure);
    }

    /** Keep the whole hoofprint (and the tutor's actual off-centre poses) on surveyed natural soil. */
    private static boolean safeMark(ServerLevel w, BlockPos centre, Vec3 feet, EntityDimensions size) {
        return safeMark(w, centre, size.makeBoundingBox(feet));
    }

    static boolean safeMark(ServerLevel w, BlockPos centre, AABB box) {
        if (!NpcLoadedChunks.ready(w, box) || !w.getWorldBorder().isWithinBounds(box)
                || w.isOutsideBuildHeight((int) Math.floor(box.minY) - 1)
                || w.isOutsideBuildHeight((int) Math.floor(Math.nextDown(box.maxY)))) return false;
        int y = (int) Math.floor(box.minY) - 1;
        for (int x = (int) Math.floor(box.minX); x <= (int) Math.floor(Math.nextDown(box.maxX)); x++)
            for (int z = (int) Math.floor(box.minZ); z <= (int) Math.floor(Math.nextDown(box.maxZ)); z++) {
                BlockPos ground = new BlockPos(x, y, z);
                if (horizontalDistanceSquared(ground, centre) > RADIUS * RADIUS
                        || !soil(w.getBlockState(ground))) return false;
            }
        return clearBody(w, box);
    }

    static boolean clearBody(ServerLevel w, AABB box) {
        if (!NpcLoadedChunks.ready(w,box) || !w.getWorldBorder().isWithinBounds(box)
                || w.isOutsideBuildHeight((int)Math.floor(box.minY)) || w.isOutsideBuildHeight((int)Math.floor(Math.nextDown(box.maxY)))
                || w.containsAnyLiquid(box) || w.getBlockCollisions(null,box).iterator().hasNext()) return false;
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(box.minX,box.minY,box.minZ),
                BlockPos.containing(Math.nextDown(box.maxX),Math.nextDown(box.maxY),Math.nextDown(box.maxZ)))) {
            if (fringePlant(w.getBlockState(pos))) return false;
        }
        return true;
    }

    static boolean treeLog(BlockState b) {
        return b.is(Blocks.OAK_LOG)
                || b.is(Blocks.BIRCH_LOG)
                || b.is(Blocks.SPRUCE_LOG)
                || b.is(Blocks.DARK_OAK_LOG)
                || b.is(Blocks.JUNGLE_LOG)
                || b.is(Blocks.ACACIA_LOG)
                || b.is(Blocks.CHERRY_LOG)
                || b.is(Blocks.MANGROVE_LOG);
    }

    private static boolean hasCrown(ServerLevel w, BlockPos root) {
        var log = w.getBlockState(root);
        if (log.getValue(RotatedPillarBlock.AXIS) != Direction.Axis.Y
                || !w.getBlockState(root.above()).equals(log)
                || !w.getBlockState(root.above(2)).equals(log)) return false;
        int leaves = 0;
        for (int y = 3; y <= 10; y++) {
            for (int x = -2; x <= 2; x++)
                for (int z = -2; z <= 2; z++) {
                    if (w.getBlockState(root.offset(x, y, z)).is(BlockTags.LEAVES) && ++leaves >= 4)
                        return true;
                }
        }
        return false;
    }

    /**
     * Revalidate the meadow and every template cell at the moment of planting, on the server
     * thread.
     */
    static Landing tryEstablish(
            ServerPlayer owner, BuenaVillagePlan village, Site proposed, boolean allowPlant) {
        return tryEstablish(owner, village, proposed, allowPlant, RULES);
    }

    private static Landing tryEstablish(ServerPlayer owner, BuenaVillagePlan village, Site proposed, boolean allowPlant, Rules rules) {
        return tryEstablish(owner,village,proposed,allowPlant,rules,null);
    }

    private static Landing tryEstablish(ServerPlayer owner, BuenaVillagePlan village, Site proposed, boolean allowPlant,
            Rules rules,@Nullable BooleanSupplier movePair) {
        ServerLevel w = owner.serverLevel();
        Survey receipt = recheck(owner,village,proposed,rules);
        if (receipt.finding() == Finding.UNKNOWN) return Landing.UNKNOWN;
        Site current = receipt.site();
        if (!sameMarks(proposed,current)) return Landing.RESELECT;
        Memory data = Memory.read(w);
        if (data != null && data.invalid != null) return Landing.RESELECT;
        if (GraduationShelterGround.occupied(w, current.shelter(), owner,
                ExcursionTravel.teacher(w), ExcursionTravel.horse(w))) return Landing.WAIT;
        if (current.plant()) {
            if (!allowPlant) return Landing.RESELECT;
            Landing attempt = plantTree(owner, current,movePair);
            if (attempt.site() == null) return attempt;
        } else if (movePair!=null && !movePair.getAsBoolean()) return Landing.WAIT;
        if (data == null) data = w.getDataStorage().computeIfAbsent(Memory.FACTORY, DATA);
        data.village = village.id;
        data.root = current.root();
        data.centre = current.centre();
        data.face = current.face();
        data.shelterGround = current.shelter().ground();
        data.setDirty();
        dev.joblessreincarnation.worldgen.buena.BuenaVillageGeneration.examFieldRecorded(w,village.id,data.centre);
        return new Landing(current, false);
    }

    private static Survey recheck(ServerPlayer owner, BuenaVillagePlan village, Site proposed, Rules rules) {
        ServerLevel w=owner.serverLevel();
        if (!marksTicking(w,proposed)) return Survey.refused(Finding.UNKNOWN);
        return inspect(w,owner,village,proposed.centre(),proposed.plant() ? null : proposed.root(),
                proposed.face(),proposed.shelter().ground(),rules);
    }

    static boolean loadedForAssistance(ServerLevel w,Site proposed) { return areaReady(w,proposed.centre()) && marksTicking(w,proposed); }

    private static boolean marksTicking(ServerLevel w,Site proposed) {
        for (BlockPos mark : List.of(proposed.root(),proposed.teacher(),proposed.horse(),proposed.approach(),proposed.tetherFeet(),
                proposed.shelter().ground(),proposed.shelter().teacherFeet(),proposed.shelter().horseFeet()))
            if (!w.isPositionEntityTicking(mark)) return false;
        if (proposed.plant()) {
            for (int dx=-2;dx<=2;dx+=4) for (int dz=-2;dz<=2;dz+=4)
                if (!w.isPositionEntityTicking(proposed.root().offset(dx,0,dz))) return false;
        }
        return true;
    }

    private static boolean sameMarks(Site planned,@Nullable Site now) {
        return now!=null && now.plant()==planned.plant() && samePositions(planned,now);
    }

    private static boolean samePositions(Site planned,Site now) {
        return horizontalDistanceSquared(planned.centre(),now.centre())==0 && now.face()==planned.face()
                && now.root().equals(planned.root()) && now.teacher().equals(planned.teacher())
                && now.horse().equals(planned.horse()) && now.approach().equals(planned.approach())
                && now.tetherFeet().equals(planned.tetherFeet()) && now.shelter().equals(planned.shelter());
    }

    /** Survey and planting use the same static template, block and protection checks. */
    private static @Nullable List<StructureTemplate.StructureBlockInfo> checkedTreeBlocks(ServerPlayer p, BlockPos root) {
        ServerLevel w = p.serverLevel();
        if (!p.mayBuild()) return null;
        var template = w.getStructureManager().get(OAK).orElse(null);
        if (template == null) return null;
        BlockPos origin = root.offset(-2, -1, -2);
        var size = template.getSize();
        AABB volume = new AABB(origin).expandTowards(4, 8, 4);
        if (size.getX() != 5
                || size.getY() != 9
                || size.getZ() != 5
                || !NpcLoadedChunks.ready(w, volume)) return null;
        for (int x = 0; x < 5; x++)
            for (int y = 1; y < 9; y++)
                for (int z = 0; z < 5; z++) {
                    BlockPos at = origin.offset(x, y, z);
                    if (w.isOutsideBuildHeight(at)
                            || !w.getWorldBorder().isWithinBounds(at)
                            || !grass(w.getBlockState(at))
                            || !w.mayInteract(p, at)
                            || w.getBlockEntity(at) != null) return null;
                }
        var blocks = new ArrayList<StructureTemplate.StructureBlockInfo>();
        var settings = new StructurePlaceSettings();
        blocks.addAll(template.filterBlocks(origin, settings, Blocks.OAK_LOG));
        blocks.addAll(template.filterBlocks(origin, settings, Blocks.OAK_LEAVES));
        return blocks.isEmpty() ? null : blocks;
    }

    /** A passing body is relevant only when planting. Actors may stand in authored air. */
    private static boolean treeOccupied(ServerPlayer p, BlockPos root, List<StructureTemplate.StructureBlockInfo> blocks) {
        ServerLevel w = p.serverLevel();
        AABB volume = new AABB(root).inflate(2, 0, 2).expandTowards(0, 7, 0);
        var occupants = w.getEntities((Entity) null, volume,
                entity -> !entity.isRemoved() && !entity.isSpectator()
                        && (entity.blocksBuilding || entity instanceof LivingEntity));
        for (var b : blocks) {
            // Both ordinary oak logs and these oak leaves fill their voxel when placed.
            AABB solid = new AABB(b.pos());
            if (!p.isSpectator() && solid.intersects(p.getBoundingBox())) return true;
            for (Entity entity : occupants) if (solid.intersects(entity.getBoundingBox())) return true;
        }
        return false;
    }

    private static Landing plantTree(ServerPlayer p, Site site,@Nullable BooleanSupplier movePair) {
        ServerLevel w = p.serverLevel();
        if (w.captureBlockSnapshots || w.restoringBlockSnapshots) return Landing.RESELECT;
        var blocks = checkedTreeBlocks(p, site.root());
        if (blocks == null) return Landing.RESELECT;
        if (treeOccupied(p, site.root(), blocks)) return Landing.WAIT;
        List<BlockSnapshot> snapshots = new ArrayList<>();
        int baseline = w.capturedBlockSnapshots.size();
        boolean done = false;
        try {
            w.captureBlockSnapshots = true;
            try {
                for (var b : blocks) {
                    if (!w.setBlock(b.pos(), b.state(), Block.UPDATE_ALL)) return Landing.RESELECT;
                }
            } finally {
                w.captureBlockSnapshots = false;
                var captured =
                        w.capturedBlockSnapshots.subList(baseline, w.capturedBlockSnapshots.size());
                snapshots.addAll(captured);
                captured.clear();
            }
            if (EventHooks.onMultiBlockPlace(p, snapshots, Direction.UP)) return Landing.RESELECT;
            for (var b : blocks)
                if (!w.getBlockState(b.pos()).equals(b.state()) || !w.mayInteract(p, b.pos()))
                    return Landing.RESELECT;
            if (!GraduationShelterGround.valid(w, site, site.shelter())) return Landing.RESELECT;
            if (treeOccupied(p, site.root(), blocks) || GraduationShelterGround.occupied(w, site.shelter(), p,
                    ExcursionTravel.teacher(w), ExcursionTravel.horse(w))) return Landing.WAIT;
            // A synchronous placement veto, changed landing or failed pair preflight leaves neither
            // a committed replacement tree nor a remembered examination site.
            if (movePair!=null && !movePair.getAsBoolean()) return Landing.WAIT;
            done = true;
        } finally {
            if (!done) {
                w.restoringBlockSnapshots = true;
                try {
                    Map<BlockPos, BlockState> expected = new HashMap<>();
                    for (var b : blocks) expected.put(b.pos(), b.state());
                    for (int i = snapshots.size() - 1; i >= 0; i--) {
                        var s = snapshots.get(i);
                        if (w.getBlockState(s.getPos()).equals(expected.get(s.getPos())))
                            s.restore(
                                    Block.UPDATE_CLIENTS
                                            | Block.UPDATE_KNOWN_SHAPE
                                            | Block.UPDATE_SUPPRESS_DROPS);
                    }
                } finally {
                    w.restoringBlockSnapshots = false;
                }
            }
        }
        for (var s : snapshots) {
            BlockPos at = s.getPos();
            var now = w.getBlockState(at);
            w.markAndNotifyBlock(
                    at,
                    w.getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4),
                    s.getState(),
                    now,
                    Block.UPDATE_ALL,
                    512);
        }
        return new Landing(site, false);
    }

    static final class Memory extends SavedData {
        private static final Factory<Memory> FACTORY = new Factory<>(Memory::new, Memory::load);
        @Nullable UUID village;
        @Nullable BlockPos centre, root, shelterGround;
        @Nullable Direction face;
        @Nullable CompoundTag invalid;

        static @Nullable Memory read(ServerLevel w) {
            return w.getDataStorage().get(FACTORY, DATA);
        }

        static Memory load(CompoundTag tag, HolderLookup.Provider registries) {
            Memory m = new Memory();
            if (tag.getInt("format") != 1
                    || !tag.hasUUID("village")
                    || !tag.contains("field", Tag.TAG_LONG)
                    || !tag.contains("tree", Tag.TAG_LONG)) m.invalid = tag.copy();
            else {
                m.village = tag.getUUID("village");
                m.centre = BlockPos.of(tag.getLong("field"));
                m.root = BlockPos.of(tag.getLong("tree"));
                if (tag.contains("shelter_ground", Tag.TAG_LONG))
                    m.shelterGround = BlockPos.of(tag.getLong("shelter_ground"));
                if (tag.contains("tie_face")) {
                    m.face = Direction.byName(tag.getString("tie_face"));
                    if (m.face == null
                            || m.face.getAxis().isVertical()
                            || !tag.contains("tie_block", Tag.TAG_LONG)
                            || !BlockPos.of(tag.getLong("tie_block")).equals(m.root.above()))
                        m.invalid = tag.copy();
                }
            }
            return m;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            if (invalid != null) return invalid.copy();
            if (village != null) {
                tag.putInt("format", 1);
                tag.putUUID("village", village);
                tag.putLong("field", centre.asLong());
                tag.putLong("tree", root.asLong());
                if (shelterGround != null) tag.putLong("shelter_ground", shelterGround.asLong());
                if (face != null) {
                    tag.putString("tie_face", face.getSerializedName());
                    tag.putLong("tie_block", root.above().asLong());
                }
            }
            return tag;
        }
    }

    private GraduationField() {}
}
