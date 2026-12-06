package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.HealingSpell;
import dev.joblessreincarnation.magic.GraduationStormCasting;
import dev.joblessreincarnation.network.GraduationStudentPayload;
import dev.joblessreincarnation.network.StudentField;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationScenePayload.Phase;
import dev.joblessreincarnation.network.GraduationSkyPayload;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

/**
 * One Overworld teacher and horse. Only the field trip and performance are transient; travel owns
 * recovery.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class GraduationExcursion {
    private static final Map<ServerLevel, Session> ACTIVE = new IdentityHashMap<>();
    private static final int SEARCH_LIMIT = 12_000;
    private static final int DIALOGUE_BEAT = 60;
    private static final int READY_REMINDER_DELAY = 600;
    private static final String MESSAGE = "message.jobless_reincarnation.graduation.trip.";
    private static final String EXAM = "message.jobless_reincarnation.graduation.exam.";

    public static boolean occupiesTeacher(ServerLevel w) {
        return ACTIVE.containsKey(w) || ExcursionTravel.busy(w);
    }

    public static boolean observeTeacherOccupied(ServerLevel world) {
        return ACTIVE.containsKey(world) || ExcursionTravel.observesBusy(world);
    }

    public static boolean intercept(ServerPlayer p, RoxyTutorEntity tutor) {
        if (!GraduationJourney.isVillageTutor(tutor) || !occupiesTeacher(p.serverLevel()))
            return false;
        var session = ACTIVE.get(p.serverLevel());
        if (ExcursionTravel.returning(p.serverLevel())) reply(p, tutor, "returning");
        else if (session != null && session.owner.equals(p.getUUID())) {
            if (session.phase == Phase.AWAITING_READY && session.readyPromptAt >= 0 && !session.confirmed) {
                long revision = session.revision;
                NpcDialogues.say(p, tutor, Component.translatable(RoxyDialogues.PREFIX + "ready_question"),
                        RoxyDialogues.option("start", () -> {
                            if (ACTIVE.get(p.serverLevel()) == session && session.revision == revision
                                    && session.phase == Phase.AWAITING_READY && session.readyPromptAt >= 0
                                    && session.owner.equals(p.getUUID()) && tutor == ExcursionTravel.teacher(p.serverLevel())
                                    && !ExcursionTravel.returning(p.serverLevel())) session.confirmed = true;
                        }), RoxyDialogues.dismiss("wait"));
            } else if (session.phase == Phase.STUDENT_TURN) {
                NpcDialogues.say(p, tutor, Component.translatable(RoxyDialogues.PREFIX + "exam_check_in"),
                        RoxyDialogues.option("exam_how", () -> session.consult(p, tutor, false)),
                        RoxyDialogues.option("exam_hint", () -> session.consult(p, tutor, true)),
                        RoxyDialogues.dismiss("exam_close"));
            } else reply(p, tutor, session.phase == Phase.LEADING ? "owner_follow" : "owner_watch");
        }
        else reply(p, tutor, "busy");
        return true;
    }

    public static @Nullable GraduationView.Stage viewStage(ServerPlayer p) {
        return viewStage(p, false);
    }

    static @Nullable GraduationView.Stage observeStage(ServerPlayer player) {
        return viewStage(player, true);
    }

    private static @Nullable GraduationView.Stage viewStage(ServerPlayer p, boolean observing) {
        ServerLevel w = p.serverLevel().getServer().overworld();
        Session s = ACTIVE.get(w);
        if (s != null && s.phase != Phase.RETURNING && p.getUUID().equals(s.owner)) {
            return switch (s.phase) {
                case LEADING -> (observing ? s.waitingTree(p, true) : s.waitingTree(p)) != null
                        ? GraduationView.Stage.READY_TO_DEMO : GraduationView.Stage.EXCURSION;
                case HANDOFF, SHELTER, STUDENT_TURN -> GraduationView.Stage.EXAMINING;
                case AWAITING_READY -> s.readyPromptAt < 0
                        ? GraduationView.Stage.DEMONSTRATING : GraduationView.Stage.READY_TO_DEMO;
                default -> GraduationView.Stage.DEMONSTRATING;
            };
        }
        return null;
    }

    public static boolean tryStart(ServerPlayer p, RoxyTutorEntity tutor) {
        ServerLevel w = p.serverLevel();
        if (occupiesTeacher(w) || !GraduationExam.canDepart(p, tutor)) return false;
        BuenaVillagePlan village = GraduationJourney.villagePlan(w);
        if (village == null) return false;
        var horse = ExcursionTravel.availableHorse(w);
        if (horse == null) {
            reply(p, tutor, "horse_unavailable");
            return true;
        }
        UUID id = UUID.randomUUID();
        if (!ExcursionTravel.begin(w, id, tutor, horse)) {
            reply(p, tutor, "horse_unavailable");
            return true;
        }
        long token = GraduationExam.consumeDeparture(p, tutor);
        if (token <= 0) {
            ExcursionTravel.beginReturn(w, id);
            return true;
        }
        if (!ExcursionTravel.bindStudent(w,id,p.getUUID())) {
            GraduationExam.endDeparture(w,p.getUUID(),token);
            ExcursionTravel.beginReturn(w,id);
            return true;
        }
        ACTIVE.put(w, new Session(w, village, id, p.getUUID(), token));
        reply(p, tutor, "depart");
        return true;
    }

    static boolean beforeDusk(long departureDay, long now) {
        long day = Math.floorDiv(now, 24_000L);
        return day == departureDay && Math.floorMod(now, 24_000L) < 12_000L;
    }

    static boolean shouldWaitForStudent(Vec3 tutor, Vec3 student, BlockPos waypoint) {
        Vec3 offset = student.subtract(tutor);
        if (offset.lengthSqr() <= 12 * 12) return false;
        // Scout waypoints can be columns at Y=0. Measure the student's lead along the ground.
        Vec3 forward = Vec3.atBottomCenterOf(waypoint).subtract(tutor).multiply(1, 0, 1).normalize();
        return offset.dot(forward) < 5;
    }

    enum TreeMeeting { NONE, TYING, WAITING }

    static final class Session implements GraduationStormCasting.Listener {
        final ServerLevel world;
        final UUID id, owner;
        final long token, day, begun;
        final BuenaVillagePlan village;
        final GraduationField.Search search;
        final ExcursionPathBlockage pathBlockage = new ExcursionPathBlockage();
        final GraduationPairRescue.Stall travelStall=new GraduationPairRescue.Stall();
        TreeMeeting treeMeeting=TreeMeeting.NONE;
        @Nullable private GraduationField.Site observedMeadow, retryMeadow;
        private long retryTetherAt, nextWarmCheck=-1;
        private long lastTreeContactCheck=Long.MIN_VALUE;
        private final Map<UUID,Long> nextTreeNotice=new HashMap<>();
        final Set<UUID> viewers = new HashSet<>(), pastViewers = new HashSet<>();
        final Set<UUID> skyViewers = new HashSet<>();
        Phase phase = Phase.LEADING;
        long phaseStart, revision = 1, nextSurvey, lastCueAt;
        boolean pickedUp;
        long readyPromptAt = -1;
        boolean readyReminded, confirmed, homeNoticePending;
        int rescueAttempts, lostContactTicks;
        final Map<UUID,Long> nextHealingNotice = new HashMap<>();
        @Nullable Phase loggedHealingWait;
        int healingContactTicks;
        long lastHealingContactTick = Long.MIN_VALUE;
        @Nullable GraduationField.Site site;
        @Nullable GraduationField.Site obstructedPlanting;
        @Nullable GraduationStormCasting turn;
        int hintLevel;
        boolean directAttempt, handoffSpoken, reminded, passSpoken, rewardAttempted;
        long raisedAt = -1, openedAt = -1, passedAt = -1, stoppedAt = -1, privateRevision;
        StudentField.Cloud lastCloud = StudentField.Cloud.NONE;
        @Nullable StudentField.Result result;
        @Nullable BlockPos step, companionStep;
        @Nullable MeadowApproach approach;
        final Set<BlockPos> detours = new HashSet<>();
        @Nullable GraduationScenePayload.Tree tree;
        @Nullable Vec3 rescueFrom;
        @Nullable GraduationScenePayload lastPacket;
        @Nullable String lastHint;
        long lastDayTime;

        Session(ServerLevel w, BuenaVillagePlan village, UUID id, UUID owner, long token) {
            this.village = village;
            this.world = w;
            this.id = id;
            this.owner = owner;
            this.token = token;
            lastDayTime = w.getDayTime();
            day = Math.floorDiv(w.getDayTime(), 24_000L);
            begun = phaseStart = w.getGameTime();
            if(w.getChunkSource().getGenerator() instanceof dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator fixed)
                search=new GraduationField.Search(new BlockPos(village.originX+88,0,village.originZ+175),fixed.examinationFields(w));
            else search=new GraduationField.Search(village);
        }

        void hint(ServerPlayer p, String key, long now) {
            int interval = key.equals(lastHint) ? 200 : 60;
            if (lastHint != null && now - lastCueAt < interval) return;
            tell(p, key);
            lastHint = key;
            lastCueAt = now;
        }

        private void askToScout(ServerPlayer student, RoxyTutorEntity tutor, BlockPos ahead, long now) {
            // The spoken hint refers to "ahead". Show that bearing even while the pathfinder is idle.
            if (ahead.getX() != tutor.getBlockX() || ahead.getZ() != tutor.getBlockZ()) {
                ExcursionTravel.face(tutor, new Vec3(ahead.getX() + .5, tutor.getEyeY(), ahead.getZ() + .5));
            }
            hint(student, "scout", now);
        }

        private BlockPos outboundWaypoint(BlockPos teacher) {
            if (step != null) return step;
            if (site == null) return search.direction(teacher);
            BlockPos frontier = approach == null ? null : approach.explorationTarget();
            if (frontier != null) return frontier;
            return site.approach();
        }

        void phase(Phase next, long now) {
            phase = next;
            phaseStart = now;
            revision++;
            lostContactTicks = 0;
            lastHint = null;
        }

        @Nullable BlockPos waitingTree(ServerPlayer student) {
            return waitingTree(student, false);
        }

        private @Nullable BlockPos waitingTree(ServerPlayer student, boolean observing) {
            long now=world.getGameTime();
            if (!owner.equals(student.getUUID()) || phase!=Phase.LEADING || treeMeeting!=TreeMeeting.WAITING
                    || site==null || tree==null || world.getPlayerByUUID(owner)!=student || !student.isAlive() || student.isRemoved() || student.isSpectator()
                    || !beforeDusk(day,world.getDayTime()) || now<begun || now-begun>=SEARCH_LIMIT) return null;
            boolean live = observing ? ExcursionTravel.observesLiveSession(world, id)
                    : id.equals(ExcursionTravel.sessionId(world)) && !ExcursionTravel.returning(world);
            if (!live) return null;
            var data=ExcursionTravelData.existing(world);
            if(!recordedMeeting(data) || !owner.equals(data.student)
                    || !presentOrCold(ExcursionTravel.teacher(world),site.tetherFeet())
                    || !presentOrCold(ExcursionTravel.horse(world),site.horse())) return null;
            return !world.isPositionEntityTicking(site.root()) || areaIntact(world,site,tree) ? site.root() : null;
        }

        private boolean recordedMeeting(@Nullable ExcursionTravelData data) {
            return site!=null && data!=null && !data.teacherLost && !data.tripHorseLost && data.outboundBreak!=null
                    && data.outboundBreak.teacherTo().equals(site.tetherPose())
                    && data.outboundBreak.horseTo().equals(Vec3.atBottomCenterOf(site.horse()));
        }

        private boolean presentOrCold(@Nullable Mob original,BlockPos mark) {
            return original!=null ? original.isAlive() && !original.isRemoved() && original.level()==world
                    : !world.isPositionEntityTicking(mark) || !world.areEntitiesLoaded(new ChunkPos(mark).toLong());
        }

        void tick(ServerLevel w) {
            long now = w.getGameTime();
            ServerPlayer p =
                    w.getPlayerByUUID(owner) instanceof ServerPlayer student ? student : null;
            RoxyTutorEntity tutor = ExcursionTravel.teacher(w);
            var horse = ExcursionTravel.horse(w);
            if (phase == Phase.RETURNING) {
                if (homeNoticePending && now - phaseStart >= DIALOGUE_BEAT) {
                    homeNoticePending = false;
                    if (p != null && p.isAlive() && !p.isRemoved() && !p.isSpectator()) tell(p, "go_home_passed");
                }
                if (!ExcursionTravel.busy(w) || !id.equals(ExcursionTravel.sessionId(w))) {
                    close(w);
                    return;
                }
                if (tutor != null && horse != null && (ExcursionTravel.leadingOnReturn(w) || fading(now)))
                    broadcast(w, tutor, horse, now);
                else if (!viewers.isEmpty() || !skyViewers.isEmpty()) endVisual(w);
                return;
            }
            if (p == null
                    || p.serverLevel() != w
                    || p.isRemoved()
                    || !p.isAlive()
                    || p.isSpectator()
                    || !id.equals(ExcursionTravel.sessionId(w))
                    || w.getDayTime() < lastDayTime
                    || Math.floorDiv(w.getDayTime(), 24_000L) != day) {
                finish(w, p, "aborted");
                return;
            }
            lastDayTime = w.getDayTime();
            boolean meeting=phase==Phase.LEADING && treeMeeting!=TreeMeeting.NONE;
            if (tutor==null || horse==null) {
                // The student is walking to a recorded pair. An unloaded landing is inconclusive;
                // a lost registration, a missing actor in a ticking chunk or dusk still ends the trip.
                var data=ExcursionTravelData.existing(w);
                if (meeting && recordedMeeting(data) && presentOrCold(tutor,site.tetherFeet()) && presentOrCold(horse,site.horse())
                        && beforeDusk(day,w.getDayTime()) && now>=begun && now-begun<SEARCH_LIMIT) return;
                finish(w,p,"aborted");
                return;
            }
            if (tutor.level()!=w || horse.level()!=w || !tutor.isAlive() || !horse.isAlive()
                    || !meeting && (studentStage() && site!=null
                        ? p.position().subtract(Vec3.atBottomCenterOf(site.centre())).horizontalDistanceSqr()>48*48
                        : tutor.distanceToSqr(p)>48*48)) {
                finish(w,p,"aborted");
                return;
            }
            // The lesson clock begins on the student's confirmation. Until then the field
            // visit shares the outbound deadline, including on worlds with a stationary sun.
            boolean beforeShow = phase == Phase.LEADING || phase == Phase.TETHERED || phase == Phase.AWAITING_READY;
            if (beforeShow && (!beforeDusk(day, w.getDayTime()) || now - begun >= SEARCH_LIMIT || now < begun))
                finish(w, p, "aborted");
            else if (phase == Phase.LEADING) outbound(w, p, tutor, horse, now);
            else if (studentStage()) performStudent(w, p, tutor, horse, now);
            else perform(w, p, tutor, horse, now);
            if (phase != Phase.END
                    && (phase != Phase.RETURNING || ExcursionTravel.leadingOnReturn(w) || fading(now)))
                broadcast(w, tutor, horse, now);
        }

        void outbound(
                ServerLevel w,
                ServerPlayer p,
                RoxyTutorEntity tutor,
                CaravaggioEntity horse,
                long now) {
            if (treeMeeting!=TreeMeeting.NONE) {
                meetAtTree(w,p,tutor,horse,now);
                return;
            }
            BlockPos waypoint = outboundWaypoint(tutor.blockPosition());
            if (shouldWaitForStudent(tutor.position(), p.position(), waypoint)) {
                travelStall.pause();
                ExcursionTravel.pause(w, id);
                hint(p, "wait_player", now);
                return;
            }
            if (!pickedUp) {
                travelStall.pause();
                var pickup = ExcursionTravel.pickup(w, id);
                if (pickup == ExcursionTravel.Motion.BLOCKED) finish(w, p, "blocked");
                else if (pickup == ExcursionTravel.Motion.ARRIVED) pickedUp = true;
                return;
            }
            if (retryMeadow!=null && (tree==null && step==null || !retryMeadow.equals(search.selectedForAssistance(site)))) {
                retryMeadow=null; nextWarmCheck=-1;
            }
            if (retryMeadow!=null && nextWarmCheck>=0) {
                if (now>=nextWarmCheck) {
                    var ground=search.assistanceGround(p,village,retryMeadow,tree!=null);
                    if (ground==GraduationField.Finding.UNKNOWN) nextWarmCheck=now+40;
                    else {
                        nextWarmCheck=-1;
                        if(ground!=GraduationField.Finding.VALID) {
                            if(tree!=null) { finish(w,p,"blocked"); return; }
                            search.reject(retryMeadow); retryMeadow=site=null; step=companionStep=null; approach=null;
                        }
                    }
                }
                if (nextWarmCheck>=0) {
                    travelStall.pause(); ExcursionTravel.pause(w,id); askToScout(p,tutor,retryMeadow.approach(),now);
                    return;
                }
            }
            if (tree != null) {
                if (site==null) { finish(w,p,"aborted"); return; }
                if (w.getChunkSource().getChunkNow(site.strike().getX()>>4,site.strike().getZ()>>4)==null) {
                    travelStall.pause(); ExcursionTravel.pause(w,id); return;
                }
                if (!areaIntact(w, site, tree)) { finish(w,p,"aborted"); return; }
                if (p.position().distanceToSqr(Vec3.atBottomCenterOf(site.centre())) > 16 * 16) {
                    travelStall.pause();
                    ExcursionTravel.pause(w,id);
                    hint(p,"wait_player",now);
                    return;
                }
                if (now<retryTetherAt) { travelStall.pause(); return; }
                var tying = ExcursionTravel.stageTether(w,id,site);
                boolean active=observeTravel(w,p,tutor,horse,site.tetherFeet(),tying,ExcursionTravel.RendezvousResult.NONE,now);
                if (treeMeeting!=TreeMeeting.NONE) return;
                if (tying == ExcursionTravel.Motion.BLOCKED) {
                    if (active && retainObstructedField(w,p,now)) {
                        // A gap starts a fresh native fine approach instead of repeatedly reading
                        // an already exhausted pose timer. The skipped tick contributes nothing.
                        retryTetherAt=now+2;
                    } else finish(w,p,"blocked");
                }
                else if (tying == ExcursionTravel.Motion.ARRIVED) {
                    phase(Phase.TETHERED, now);
                    tell(p,"arrive");
                }
                return;
            }
            if (site == null && retryMeadow==null && now >= nextSurvey) {
                site = search.poll(w, p, village, tutor.blockPosition());
                nextSurvey = now + 1;
                if (site != null) {
                    obstructedPlanting = null;
                    step = companionStep = null;
                    approach = null;
                    detours.clear();
                }
                if (search.exhausted() && site == null) {
                    finish(w, p, search.blockedExit() ? "blocked" : "no_site");
                    return;
                }
            }
            if (step == null) {
                BlockPos goal =
                        site == null ? search.direction(tutor.blockPosition()) : site.approach();
                int dx = goal.getX() - tutor.getBlockX(), dz = goal.getZ() - tutor.getBlockZ();
                double length = Math.hypot(dx, dz);
                if (site != null && length <= 15) {
                    step = site.approach();
                    companionStep = site.horse();
                } else if (site != null) {
                    if (approach == null)
                        approach = new MeadowApproach(tutor.blockPosition(), goal, detours);
                    approach.survey(w);
                    var leg = approach.next();
                    if (leg != null) {
                        step = leg;
                    } else if (approach.failed()) {
                        BlockPos frontier = approach.explorationTarget();
                        if (approach.budgetLimited()) {
                            step = approach.shortPrefix(point -> ExcursionTravel.canWalkPrefix(w, point));
                            if (step == null) {
                                search.deferRoute(site, tutor.blockPosition());
                                site = null;
                            }
                            approach = null;
                        } else if (frontier != null) {
                            askToScout(p, tutor, frontier, now);
                            // Let the owner bring the next piece of natural terrain into view.
                            if (now % 80 == 0) approach = null;
                        } else {
                            search.deferRoute(site, tutor.blockPosition());
                            site = null;
                            approach = null;
                        }
                    }
                } else if (length > 1) {
                    step = search.scoutStep(w, tutor.blockPosition(), now);
                }
            }
            if (step == null) {
                travelStall.pause();
                if (site == null && search.waitingForTerrain()) askToScout(p, tutor, search.direction(tutor.blockPosition()), now);
                return;
            }
            if (pathBlockage.shouldWait(tutor, p, step, now, ExcursionTravel.isWaitingForHorse(w, id))) {
                travelStall.pause();
                ExcursionTravel.pause(w, id);
                return;
            }
            ExcursionTravel.Motion motion;
            if (companionStep == null) {
                motion = ExcursionTravel.walkWaypoint(w, id, step);
            } else if (site != null && site == obstructedPlanting) {
                motion = ExcursionTravel.walkToPlantingMarks(w, id, site);
            } else {
                motion = ExcursionTravel.walk(w, id, step, companionStep);
            }
            var reunion=motion==ExcursionTravel.Motion.BLOCKED ? ExcursionTravel.takeRendezvousResult(w,id,step) : ExcursionTravel.RendezvousResult.NONE;
            boolean active=observeTravel(w,p,tutor,horse,step,motion,reunion,now);
            if (treeMeeting!=TreeMeeting.NONE) return;
            if (motion == ExcursionTravel.Motion.BLOCKED) {
                boolean lastRoute=site!=null ? step.equals(site.approach()) || detours.size()>=3 : search.alreadyTriedBlockedLeg();
                if (active && reunion!=ExcursionTravel.RendezvousResult.REJOINED
                        && (reunion==ExcursionTravel.RendezvousResult.UNABLE || lastRoute || retryMeadow!=null)
                        && retainObstructedField(w,p,now)) return;
                retryMeadow=null;
                if (reunion == ExcursionTravel.RendezvousResult.UNABLE) {
                    finish(w, p, "blocked");
                    return;
                }
                if (reunion == ExcursionTravel.RendezvousResult.REJOINED) {
                    search.rejoinedAt(w, tutor.blockPosition(), step, now);
                    if (site != null) {
                        detours.add(step);
                        approach = null;
                    }
                    step = companionStep = null;
                    return;
                }
                if (site != null) {
                    if (step.equals(site.approach()) || detours.size() >= 3) {
                        search.deferRoute(site, tutor.blockPosition());
                        site = null;
                    } else detours.add(step);
                    approach = null;
                    step = companionStep = null;
                    return;
                }
                // While the survey still has other sites, a blocked scout step is not
                // proof that every route out of the village is obstructed.
                search.scoutBlocked(w, tutor.blockPosition(), step, now);
                step = companionStep = null;
                if (search.waitingForTerrain()) askToScout(p, tutor, search.direction(tutor.blockPosition()), now);
                return;
            }
            if (motion != ExcursionTravel.Motion.ARRIVED) {
                if (ExcursionTravel.isWaitingForHorse(w, id)) hint(p, "wait_horse", now);
                return;
            }
            retryMeadow=null;
            boolean atSite =
                    site != null
                            && step.equals(site.approach())
                            && site.horse().equals(companionStep);
            step = companionStep = null;
            if (!atSite) return;
            if (p.position().distanceToSqr(Vec3.atBottomCenterOf(site.centre())) > 16 * 16) {
                ExcursionTravel.pause(w,id);
                hint(p, "wait_player", now);
                return;
            }
            var landing = search.land(p, village, site, now);
            if (landing.waitingForSpace()) {
                // Give the original pair a chance to clear a future trunk before asking the student to move.
                if (site.plant() && obstructedPlanting != site) obstructedPlanting = site;
                else hint(p, "tree_occupied", now);
                return;
            }
            obstructedPlanting = null;
            site = landing.site();
            if (site == null) return;
            recordTree(w,site);
        }

        private void recordTree(ServerLevel w,GraduationField.Site landing) {
            BlockPos strike=landing.strike();
            tree=new GraduationScenePayload.Tree(strike,landing.face(),Block.getId(w.getBlockState(strike)),landing.knot());
        }

        private boolean retainObstructedField(ServerLevel w,ServerPlayer student,long now) {
            if(observedMeadow==null) return false;
            var finding=search.assistanceGround(student,village,observedMeadow,tree!=null);
            if(finding!=GraduationField.Finding.VALID && finding!=GraduationField.Finding.UNKNOWN) return false;
            retryMeadow=observedMeadow;
            nextWarmCheck=finding==GraduationField.Finding.UNKNOWN ? now+40 : -1;
            if(nextWarmCheck>=0) travelStall.reset();
            // A previously refused local leg gets a fresh native attempt; a cold destination
            // waits for natural loading without consuming those attempts or commissioning a ticket.
            ExcursionTravel.pause(w,id);
            return true;
        }

        /** True only for a real native travel attempt on a loaded leg toward a complete selected site. */
        private boolean observeTravel(ServerLevel w,ServerPlayer p,RoxyTutorEntity tutor,CaravaggioEntity horse,BlockPos attempted,
                ExcursionTravel.Motion motion,ExcursionTravel.RendezvousResult reunion,long now) {
            var selected=search.selectedForAssistance(site);
            if (!java.util.Objects.equals(observedMeadow,selected)) {
                travelStall.reset();
                retryMeadow=null;
                nextWarmCheck=-1;
                observedMeadow=selected;
            }
            var data=ExcursionTravelData.existing(w);
            boolean waitingHorse=ExcursionTravel.isWaitingForHorse(w,id);
            if (selected==null || data==null || !id.equals(data.session) || data.teacherLost || data.tripHorseLost
                    || data.outboundBreak!=null || data.trail.size()>=767 || !tutor.getUUID().equals(data.teacher) || !horse.getUUID().equals(data.horse)
                    || !ExcursionTravel.protectsOutboundCrops(w,tutor) || !ExcursionTravel.protectsOutboundCrops(w,horse)
                    || motion==ExcursionTravel.Motion.ARRIVED || reunion==ExcursionTravel.RendezvousResult.REJOINED
                    || motion==ExcursionTravel.Motion.WAITING && !waitingHorse
                    || !ExcursionFeet.ticking(tutor) || !ExcursionFeet.ticking(horse)
                    || !loadedLeg(w,tutor,horse,attempted)
                    || tree!=null && (GraduationShelterGround.passageOccupied(w,tutor,horse,selected.tetherPose())
                        || GraduationShelterGround.passageOccupied(w,horse,tutor,Vec3.atBottomCenterOf(selected.horse())))
                    || (waitingHorse || reunion==ExcursionTravel.RendezvousResult.UNABLE)
                        && GraduationShelterGround.passageOccupied(w,tutor,horse,horse.position())) {
                travelStall.pause();
                return false;
            }
            if (!GraduationField.loadedForAssistance(w,selected)) { travelStall.pause(); return true; }
            if (travelStall.observe(now,tutor.position(),horse.position(),motion==ExcursionTravel.Motion.BLOCKED)) {
                var existingTree=tree;
                var landing=GraduationPairRescue.prepareField(w,id,tutor,horse,selected,
                        ()->phase==Phase.LEADING && pickedUp && tree==existingTree && treeMeeting==TreeMeeting.NONE
                                && selected.equals(search.selectedForAssistance(site)) && beforeDusk(day,w.getDayTime())
                                && w.getGameTime()>=begun && w.getGameTime()-begun<SEARCH_LIMIT
                                && p.isAlive() && !p.isRemoved() && !p.isSpectator() && p.serverLevel()==w && w.getPlayerByUUID(owner)==p
                                && tutor.distanceToSqr(p)<=48*48 && !shouldWaitForStudent(tutor.position(),p.position(),attempted)
                                && (existingTree==null || p.position().distanceToSqr(Vec3.atBottomCenterOf(selected.centre()))<=16*16)
                                && (existingTree==null || areaIntact(w,selected,existingTree))
                                && search.matchesForAssistance(p,village,selected,true));
                if (landing!=null) {
                    java.util.function.BooleanSupplier move=()->ExcursionTravel.positionForAssistedTether(w,id,selected,landing);
                    boolean transferred=existingTree!=null ? move.getAsBoolean() : search.assistedLanding(p,village,selected,move).site()!=null;
                    if (transferred) {
                        site=selected;
                        recordTree(w,site);
                        treeMeeting=TreeMeeting.TYING;
                        retryMeadow=obstructedPlanting=null;
                        step=companionStep=null;
                        approach=null;
                        detours.clear();
                        JoblessReincarnation.LOGGER.info("Graduation assisted field transfer trip={} student={} tutor={} horse={} tree={}",
                                id,owner,tutor.getUUID(),horse.getUUID(),site.root());
                    }
                }
            }
            return true;
        }

        private static boolean loadedLeg(ServerLevel w,RoxyTutorEntity tutor,CaravaggioEntity horse,BlockPos mark) {
            AABB area=tutor.getBoundingBox().minmax(horse.getBoundingBox()).minmax(new AABB(mark)).inflate(3,0,3);
            if (!NpcLoadedChunks.ready(w,area)) return false;
            for (int x=(int)Math.floor(area.minX)>>4;x<=(int)Math.floor(area.maxX)>>4;x++)
                for (int z=(int)Math.floor(area.minZ)>>4;z<=(int)Math.floor(area.maxZ)>>4;z++)
                    if (!w.isPositionEntityTicking(new BlockPos(x<<4,mark.getY(),z<<4)) || !w.areEntitiesLoaded(ChunkPos.asLong(x,z))) return false;
            return true;
        }

        private void meetAtTree(ServerLevel w,ServerPlayer student,RoxyTutorEntity tutor,CaravaggioEntity horse,long now) {
            if (site==null || tree==null) { finish(w,student,"aborted"); return; }
            if (!GraduationField.loadedForAssistance(w,site)) return;
            if (!areaIntact(w,site,tree)) { finish(w,student,"aborted"); return; }
            if (treeMeeting==TreeMeeting.TYING) {
                var tie=ExcursionTravel.stageTether(w,id,site);
                if (tie==ExcursionTravel.Motion.BLOCKED) finish(w,student,"blocked");
                else if (tie==ExcursionTravel.Motion.ARRIVED) {
                    if (!search.matchesForAssistance(student,village,site,true)) { finish(w,student,"blocked"); return; }
                    treeMeeting=TreeMeeting.WAITING;
                    JoblessReincarnation.LOGGER.info("Graduation assisted field arrival trip={} student={} tree={}",id,owner,site.root());
                    GraduationAssistNotices.atTree(student,id,site.root());
                }
                return;
            }
            if (waitForTreeOccupants(w,tutor,horse,now)) {
                lostContactTicks=0;
                lastTreeContactCheck=now;
                ExcursionTravel.pause(w,id);
                return;
            }
            var holding=ExcursionTravel.holdTether(w,id,site);
            if (holding!=ExcursionTravel.Motion.ARRIVED) {
                if (now!=lastTreeContactCheck) {
                    lostContactTicks=lastTreeContactCheck==now-1 ? lostContactTicks+1 : 1;
                    lastTreeContactCheck=now;
                }
                if (lostContactTicks>=60) finish(w,student,"blocked");
                return;
            }
            lostContactTicks=0;
            lastTreeContactCheck=now;
            if (student.position().distanceToSqr(Vec3.atBottomCenterOf(site.centre()))<=16*16) {
                treeMeeting=TreeMeeting.NONE;
                phase(Phase.TETHERED,now);
            }
        }

        /** Only a player actually occupying a usable knot or horse mark interrupts the waiting pair. */
        private boolean waitForTreeOccupants(ServerLevel w,RoxyTutorEntity tutor,CaravaggioEntity horse,long now) {
            AABB tutorBox=tutor.getDimensions(tutor.getPose()).makeBoundingBox(site.tetherPose());
            AABB horseBox=horse.getDimensions(horse.getPose()).makeBoundingBox(Vec3.atBottomCenterOf(site.horse()));
            AABB knot=tutorBox.deflate(.033,.12,.033), hooves=horseBox.deflate(.14,.12,.14);
            var blockers=w.getEntitiesOfClass(ServerPlayer.class,knot.minmax(hooves),p->p.isAlive() && !p.isRemoved()
                    && !p.isSpectator() && !p.noPhysics && (knot.intersects(p.getBoundingBox()) && EntitySelector.pushableBy(tutor).test(p)
                    || hooves.intersects(p.getBoundingBox()) && EntitySelector.pushableBy(horse).test(p)));
            if (blockers.isEmpty() || !GraduationField.safeMark(w,site.centre(),tutorBox) || !GraduationField.safeMark(w,site.centre(),horseBox)) return false;
            for (var blocker:blockers) if (now>=nextTreeNotice.getOrDefault(blocker.getUUID(),Long.MIN_VALUE)) {
                tell(blocker,"step_aside");
                nextTreeNotice.put(blocker.getUUID(),now+200);
            }
            return true;
        }

        void perform(
                ServerLevel w,
                ServerPlayer p,
                RoxyTutorEntity tutor,
                CaravaggioEntity horse,
                long now) {
            if (site == null
                    || tree == null
                    || !areaIntact(w, site, tree)
                    || horse.position().distanceToSqr(Vec3.atBottomCenterOf(site.horse())) > 16
                    || !w.isPositionEntityTicking(horse.blockPosition())
                    || !w.isPositionEntityTicking(tutor.blockPosition())) {
                finish(w, p, "aborted");
                return;
            }
            long elapsed = now - phaseStart;
            ExcursionTravel.faceTetherWhenParked(horse,site);
            if (phase == Phase.RESCUE || phase == Phase.HEALING) {
                if (elapsed >= GraduationStormCasting.TURN_TICKS) { finish(w,p,"blocked"); return; }
                var blockers = ExcursionTravel.healingApproachPlayers(w,id,site,tutor,horse);
                if (!blockers.isEmpty()) {
                    ExcursionTravel.pauseHealingApproach(tutor,horse);
                    for (var blocker : blockers) if (now >= nextHealingNotice.getOrDefault(blocker.getUUID(),Long.MIN_VALUE)) {
                        tell(blocker,"step_aside");
                        nextHealingNotice.put(blocker.getUUID(),now+200);
                        if (loggedHealingWait != phase) {
                            JoblessReincarnation.LOGGER.info("Graduation healing step-aside issued trip={} phase={} gameTick={} blocker={} tutor={} horse={}",
                                    id,phase,now,blocker.getUUID(),tutor.getUUID(),horse.getUUID());
                            loggedHealingWait = phase;
                        }
                    }
                    return;
                }
            }
            switch (phase) {
                case TETHERED -> {
                    // The one-shot 76/60s left-hand clip ends before she leaves the trunk.
                    if (elapsed - lostContactTicks < 30) {
                        contactReady(w,p,ExcursionTravel.holdTether(w,id,site));
                    } else if (GraduationExamData.get(w).demonstrationSeen(owner)) {
                        directAttempt = true;
                        phase(Phase.HANDOFF, now);
                    } else {
                        var walk = ExcursionTravel.takeDemonstrationMark(w,id,site);
                        if (walk == ExcursionTravel.Motion.BLOCKED || elapsed - lostContactTicks > 270) finish(w,p,"blocked");
                        else if (walk == ExcursionTravel.Motion.ARRIVED && elapsed >= DIALOGUE_BEAT) {
                            tell(p,"explain");
                            phase(Phase.AWAITING_READY,now);
                        }
                    }
                }
                case AWAITING_READY -> {
                    var mark = ExcursionTravel.takeDemonstrationMark(w, id, site);
                    if (mark == ExcursionTravel.Motion.BLOCKED) {
                        finish(w, p, "blocked");
                    } else if (mark == ExcursionTravel.Motion.ARRIVED) {
                        if (confirmed) phase(Phase.CHANT, now);
                        else if (readyPromptAt < 0 && elapsed >= DIALOGUE_BEAT) {
                            tell(p, "ready_prompt");
                            readyPromptAt = now;
                        } else if (readyPromptAt >= 0 && !readyReminded && now - readyPromptAt >= READY_REMINDER_DELAY) {
                            tell(p, "ready_remind");
                            readyReminded = true;
                        }
                    }
                }
                case CHANT -> {
                    ExcursionTravel.face(tutor,Vec3.atCenterOf(site.strike()));
                    if (elapsed >= GraduationScenePayload.CHANT_TICKS) phase(Phase.RAIN, now);
                }
                case RAIN -> {
                    ExcursionTravel.face(tutor,Vec3.atCenterOf(site.strike()));
                    if (elapsed >= GraduationScenePayload.RAIN_TICKS) {
                        rescueFrom = tutor.position();
                        phase(Phase.RESCUE, now);
                        tell(p, "alarm");
                    }
                }
                case RESCUE -> {
                    var approaching = ExcursionTravel.approachHorse(w, id, site.face().getCounterClockWise());
                    if (approaching == ExcursionTravel.Motion.BLOCKED || ++rescueAttempts > 180) {
                        finish(w, p, "blocked");
                    } else if (elapsed >= GraduationScenePayload.APPROACH_TICKS
                            && approaching == ExcursionTravel.Motion.ARRIVED
                            && rescueFrom != null && tutor.position().subtract(rescueFrom).horizontalDistance() >= 1.8) {
                        phase(Phase.HEALING, now);
                        tell(p, "heal");
                        HealingSpell.showHealing(w, horse);
                    }
                }
                case HEALING -> {
                    if (!contactReady(w,p,ExcursionTravel.holdHealing(w,id,site))) return;
                    if (lastHealingContactTick != now) {
                        lastHealingContactTick = now;
                        healingContactTicks++;
                    }
                    if (healingContactTicks >= GraduationScenePayload.HEAL_TICKS) {
                        if (!GraduationExam.finishDemonstration(p, token)) {
                            finish(w, p, "aborted");
                            return;
                        }
                        tell(p, "secret");
                        phase(Phase.HANDOFF, now);
                    }
                }
                default -> {}
            }
        }

        boolean studentStage() {
            return phase == Phase.HANDOFF || phase == Phase.SHELTER || phase == Phase.STUDENT_TURN || phase == Phase.GRADUATION;
        }

        boolean fading(long now) {
            return stoppedAt >= 0 && now - stoppedAt < 20;
        }

        void consult(ServerPlayer p, RoxyTutorEntity tutor, boolean hint) {
            if (ACTIVE.get(world) != this || phase != Phase.STUDENT_TURN || !p.getUUID().equals(owner)
                    || tutor != ExcursionTravel.teacher(world)) return;
            String key = "start";
            if (hint) {
                hintLevel = Math.min(3, hintLevel + 1);
                key = "hint" + hintLevel;
            }
            NpcDialogues.say(p, tutor, Component.translatable(EXAM + key));
        }

        void examLine(ServerPlayer p, String key) {
            RoxyDialogues.narrate(p, ExcursionTravel.teacher(world), Component.translatable(EXAM + key));
        }

        void performStudent(ServerLevel w, ServerPlayer p, RoxyTutorEntity tutor, CaravaggioEntity horse, long now) {
            if (site == null || site.shelter() == null || !w.isPositionEntityTicking(tutor.blockPosition())
                    || !w.isPositionEntityTicking(horse.blockPosition())) {
                finish(w, p, "blocked");
                return;
            }
            long elapsed = now - phaseStart;
            switch (phase) {
                case HANDOFF -> {
                    // A permanently occupied pad still has a bounded lesson, even with a frozen sun.
                    if (elapsed >= GraduationStormCasting.TURN_TICKS) {
                        finish(w, p, "aborted");
                        return;
                    }
                    if (elapsed < (directAttempt ? 0 : DIALOGUE_BEAT)) return;
                    if (!handoffSpoken) {
                        handoffSpoken = true;
                        examLine(p, directAttempt ? "rebook_direct" : "handoff");
                    }
                    var movement = ExcursionTravel.enterShelter(w, id, site);
                    if (movement == ExcursionTravel.Motion.WAITING && ExcursionTravel.waitingForShelterOccupant(w,id,now))
                        hint(p,"shelter_occupied",now);
                    if (movement == ExcursionTravel.Motion.BLOCKED || elapsed - ExcursionTravel.shelterWaitTicks(w,id) > 320) {
                        finish(w, p, "blocked");
                    } else if (movement == ExcursionTravel.Motion.ARRIVED) {
                        raisedAt = now;
                        phase(Phase.SHELTER, now);
                        examLine(p, "fortress");
                    }
                }
                case SHELTER, STUDENT_TURN -> {
                    // Once the dome is up the student can walk inside to talk. Keep both actors'
                    // real standing marks and any recovery movement clear.
                    var holding = ExcursionTravel.holdShelter(w, id, site, phase == Phase.SHELTER);
                    if (phase == Phase.SHELTER) {
                        if (elapsed >= GraduationStormCasting.TURN_TICKS) { finish(w, p, "aborted"); return; }
                        if (holding == ExcursionTravel.Motion.WAITING && ExcursionTravel.waitingForShelterOccupant(w,id,now)) {
                            hint(p,"shelter_occupied",now);
                            return;
                        }
                    }
                    if (holding == ExcursionTravel.Motion.BLOCKED
                            || (holding != ExcursionTravel.Motion.ARRIVED && ++lostContactTicks > 60)) {
                        finish(w, p, "blocked");
                        return;
                    }
                    if (holding == ExcursionTravel.Motion.ARRIVED) lostContactTicks = 0;
                    if (phase == Phase.SHELTER) {
                        if (holding != ExcursionTravel.Motion.ARRIVED || elapsed < 30) return;
                        var field = new GraduationStormCasting.Field(w, Vec3.atBottomCenterOf(site.centre()),
                                site.root(), site.shelter().ground().above());
                        turn = GraduationStormCasting.openTurn(p, id, field, this);
                        if (turn == null) { finish(w, p, "aborted"); return; }
                        openedAt = now;
                        phase(Phase.STUDENT_TURN, now);
                        examLine(p, "start");
                        sendPrivate(p);
                        return;
                    }
                    if (now - openedAt >= GraduationStormCasting.TURN_TICKS) {
                        examLine(p, "timeout");
                        finish(w, p, "exam_timeout");
                        return;
                    }
                    turn.tick();
                    if (phase != Phase.STUDENT_TURN) return;
                    if (!GraduationStormCasting.active(p)) {
                        finish(w, p, "aborted");
                        return;
                    }
                    if (!reminded && !turn.snapshot().everFormed() && now - openedAt >= 2400) {
                        reminded = true;
                        examLine(p, "idle_remind");
                    }
                    if ((now - openedAt) % 20 == 0) sendPrivate(p);
                }
                case GRADUATION -> finishCeremony(w, p, tutor, now);
                default -> {}
            }
        }

        void finishCeremony(ServerLevel w, ServerPlayer p, RoxyTutorEntity tutor, long now) {
            long age = now - passedAt;
            boolean clever = result == StudentField.Result.CLEVER;
            if (clever && age < 40) return;
            var movement = ExcursionTravel.exitShelter(w, id, site, p, clever);
            // Qualification has already been saved; a blocked path cannot revoke it.
            if (!passSpoken && (movement == ExcursionTravel.Motion.ARRIVED || age >= 100)) {
                passSpoken = true;
                examLine(p, clever ? "pass_clever" : "pass_sustain");
                examLine(p, "water_saint");
            }
            if (!rewardAttempted && age >= 160) {
                rewardAttempted = true;
                switch (GraduationExamData.get(w).tryGiveGift(p, tutor, token)) {
                    case GIVEN -> {
                        examLine(p, "gift_given");
                        examLine(p, "gift_note");
                    }
                    case FULL -> examLine(p, "gift_full");
                    default -> {}
                }
            }
            if (age >= (clever ? 240 : 200)) {
                homeNoticePending = true;
                finish(w, p, "go_home");
            }
        }

        @Nullable ServerPlayer student() {
            return world.getPlayerByUUID(owner) instanceof ServerPlayer p ? p : null;
        }

        @Override public boolean commitPass(UUID session, long attempt, GraduationStormCasting.Method method) {
            ServerPlayer p = student();
            var tutor = ExcursionTravel.teacher(world);
            long now = world.getGameTime();
            if (p == null || tutor == null || !id.equals(session) || phase != Phase.STUDENT_TURN || turn == null
                    || turn.snapshot().attempt() != attempt || now - openedAt >= GraduationStormCasting.TURN_TICKS
                    || p.position().subtract(Vec3.atBottomCenterOf(site.centre())).horizontalDistanceSqr() >
                            GraduationStormCasting.CAST_RADIUS * GraduationStormCasting.CAST_RADIUS
                    || !GraduationExamData.get(world).markPassed(p, token)) return false;
            var s = turn.snapshot();
            lastCloud = new StudentField.Cloud((int) attempt, StudentField.CloudForm.FEEDING,
                    s.formedAt() - GraduationStormCasting.CHANT_TICKS, s.phaseStart(), s.formedAt());
            result = method == GraduationStormCasting.Method.COMBINATION ? StudentField.Result.CLEVER : StudentField.Result.ENDURANCE;
            passedAt = now;
            phase(Phase.GRADUATION, now);
            closeTurn();
            if (result == StudentField.Result.CLEVER) examLine(p, "clever_emerge");
            GraduationRainMarks.finishRain(world, Vec3.atBottomCenterOf(site.centre()), site.shelter().ground(), p, tutor);
            return true;
        }

        @Override public void failed(UUID session, long attempt, GraduationStormCasting.Failure failure) {
            var p = student();
            if (p == null || phase != Phase.STUDENT_TURN || !id.equals(session)) return;
            if (lastCloud.attempt() == attempt && lastCloud.formedAt() >= 0)
                dissipateCloud(world.getGameTime());
            examLine(p, failure == GraduationStormCasting.Failure.NO_MANA ? "out_of_mana" : "release_expired");
        }

        @Override public void notice(UUID session, GraduationStormCasting.Notice cause, int openingCost) {
            var p = student();
            if (p == null || phase != Phase.STUDENT_TURN || !id.equals(session)) return;
            p.sendSystemMessage(cause == GraduationStormCasting.Notice.NEED_MANA
                    ? Component.translatable("message.jobless_reincarnation.not_enough_mana", openingCost)
                    : Component.translatable(EXAM + "out_of_range"));
        }

        @Override public void changed(UUID session) {
            if (phase != Phase.STUDENT_TURN || turn == null || !id.equals(session)) return;
            var p = student();
            if (p != null) sendPrivate(p);
        }

        void sendPrivate(ServerPlayer p) {
            var s = turn.snapshot();
            var state = switch (s.phase()) {
                case READY -> GraduationStudentPayload.Phase.READY;
                case CHANTING -> GraduationStudentPayload.Phase.CHANTING;
                case CHANNELING -> GraduationStudentPayload.Phase.FEEDING;
                case GRACE -> GraduationStudentPayload.Phase.GRACE;
                case PASSED -> GraduationStudentPayload.Phase.END;
            };
            PacketDistributor.sendToPlayer(p, new GraduationStudentPayload(id, ++privateRevision, world.dimension().location(),
                    world.getGameTime(), state, s.phaseStart(), (int) s.attempt(), s.infusedTicks(),
                    GraduationStormCasting.INFUSION_TICKS, state == GraduationStudentPayload.Phase.GRACE
                    ? s.phaseStart() + GraduationStormCasting.GRACE_TICKS : 0, openedAt + GraduationStormCasting.TURN_TICKS,
                    s.temporarySlot(), s.selected(), s.previous(), s.selectionRevision(), s.openingCost()));
        }

        @Override public void retired(UUID session, ServerPlayer recipient) {
            PacketDistributor.sendToPlayer(recipient, GraduationStudentPayload.end(session, ++privateRevision,
                    world.dimension().location(), world.getGameTime()));
        }

        void closeTurn() {
            if (turn == null) return;
            var closing = turn;
            turn = null;
            closing.close();
        }

        StudentField.Cloud transitionCloud(StudentField.CloudForm form, long since) {
            return new StudentField.Cloud(lastCloud.attempt(), form, lastCloud.chantStart(), since, lastCloud.formedAt());
        }

        private void dissipateCloud(long now) {
            // A failure and the subsequent departure can end the same cloud.
            if (lastCloud.form() != StudentField.CloudForm.NONE && lastCloud.form() != StudentField.CloudForm.DISSIPATING)
                lastCloud = transitionCloud(StudentField.CloudForm.DISSIPATING, now);
        }

        @Nullable StudentField fieldState(long now) {
            if (lastCloud.form() == StudentField.CloudForm.DISSIPATING && now - lastCloud.phaseStart() >= 20)
                lastCloud = StudentField.Cloud.NONE;
            if (raisedAt < 0 || site == null || site.shelter() == null || !studentStage() && !fading(now)) return null;
            long collapseAt = stoppedAt >= 0 ? stoppedAt : passedAt < 0 ? -1
                    : passedAt + (result == StudentField.Result.CLEVER ? 40 : 0);
            var shelterForm = collapseAt >= 0 && now >= collapseAt
                    ? now - collapseAt < 20 ? StudentField.ShelterForm.COLLAPSING : StudentField.ShelterForm.NONE
                    : now - raisedAt < 30 ? StudentField.ShelterForm.RISING : StudentField.ShelterForm.UP;
            long shelterSince = switch (shelterForm) {
                case RISING -> raisedAt;
                case UP -> raisedAt + 30;
                case COLLAPSING -> collapseAt;
                case NONE -> collapseAt + 20;
            };
            var shelter = new StudentField.Shelter(site.shelter().ground(), shelterForm, shelterSince);
            var cloud = lastCloud;
            StudentField.Hotspot hot = null;
            if (passedAt >= 0) {
                cloud = result == StudentField.Result.CLEVER && now < passedAt + 40
                        ? transitionCloud(StudentField.CloudForm.SUPERCELL, passedAt)
                        : transitionCloud(StudentField.CloudForm.CLEARING, passedAt + (result == StudentField.Result.CLEVER ? 40 : 0));
            } else if (turn != null) {
                var s = turn.snapshot();
                var form = switch (s.phase()) {
                    case CHANTING -> StudentField.CloudForm.CHANTING;
                    case CHANNELING -> StudentField.CloudForm.FEEDING;
                    case GRACE -> StudentField.CloudForm.GRACE;
                    default -> StudentField.CloudForm.NONE;
                };
                if (form != StudentField.CloudForm.NONE) {
                    long chant = s.formedAt() >= 0 ? s.formedAt() - GraduationStormCasting.CHANT_TICKS : s.phaseStart();
                    cloud = new StudentField.Cloud((int) s.attempt(), form, chant, s.phaseStart(), s.formedAt());
                } else if (cloud.form() != StudentField.CloudForm.DISSIPATING) {
                    cloud = StudentField.Cloud.NONE;
                }
                lastCloud = cloud;
                if (s.hotspot() != null && s.hotUntil() > now) hot = new StudentField.Hotspot(s.hotspot(), s.hotUntil());
            }
            return new StudentField(shelter, cloud, hot, result == null ? null : new StudentField.Outcome(result, passedAt));
        }

        private boolean contactReady(ServerLevel w, ServerPlayer p, ExcursionTravel.Motion motion) {
            if (motion == ExcursionTravel.Motion.ARRIVED) return true;
            // A few seconds of walking/landing are allowed inside this phase, never replaying
            // its cue. The same total bound applies to one obstruction or repeated shoves.
            if (++lostContactTicks >= 60) finish(w,p,"blocked");
            return false;
        }

        void finish(ServerLevel w, @Nullable ServerPlayer p, String reason) {
            if (phase == Phase.RETURNING || phase == Phase.END) return;
            if (raisedAt >= 0 && passedAt < 0) {
                stoppedAt = w.getGameTime();
                dissipateCloud(stoppedAt);
            }
            closeTurn();
            if (reason.equals("blocked") && tree != null) reason = "field_blocked";
            JoblessReincarnation.LOGGER.info("Graduation return started trip={} student={} phase={} reason={} gameTick={} dayTick={} field={}",
                    id, owner, phase, reason, w.getGameTime(), Math.floorMod(w.getDayTime(), 24000L), site == null ? null : site.centre());
            // Only the completed healing has a visible recovery beat on the way home.
            if (!reason.equals("go_home")) tree = null;
            GraduationExam.endDeparture(w, owner, token);
            if (!homeNoticePending && !reason.equals("exam_timeout") && p != null && p.serverLevel() == w && !p.isRemoved()) tell(p, reason);
            ExcursionTravel.beginReturn(w, id);
            phase(Phase.RETURNING, w.getGameTime());
            if (!fading(w.getGameTime())) {
                endSky(w);
                if (!ExcursionTravel.leadingOnReturn(w)) endVisual(w);
            }
        }

        void broadcast(ServerLevel w, RoxyTutorEntity tutor, CaravaggioEntity horse, long now) {
            var field = fieldState(now);
            boolean changed = lastPacket == null || lastPacket.phase() != phase
                    || !java.util.Objects.equals(field, lastPacket.studentField());
            if (changed && lastPacket != null && lastPacket.revision() == revision) revision++;
            if (!changed && now % 5 != 0) return;
            Vec3 centre =
                    (site == null || phase == Phase.LEADING || phase == Phase.RETURNING && field == null)
                            ? tutor.position()
                            : Vec3.atBottomCenterOf(site.centre());
            var packet =
                    new GraduationScenePayload(
                            id,
                            revision,
                            w.dimension().location(),
                            phase,
                            phaseStart,
                            now,
                            tutor.getUUID(),
                            tutor.getId(),
                            horse.getUUID(),
                            horse.getId(),
                            centre,
                            phase == Phase.LEADING ? null : tree, field);
            lastPacket = packet;
            Set<UUID> visible = new HashSet<>();
            GraduationSkyPayload sky = GraduationSkyPayload.fromScene(packet);
            boolean weather = sky.phase() != GraduationSkyPayload.SkyPhase.END;
            Set<UUID> visibleSky = weather ? new HashSet<>() : Set.of();
            for (ServerPlayer viewer : w.players()) {
                double distance = viewer.position().distanceToSqr(centre);
                UUID who = viewer.getUUID();
                if (weather && distance <= GraduationSkyPayload.VIEW_DISTANCE * GraduationSkyPayload.VIEW_DISTANCE)
                    visibleSky.add(who);
                if (distance <= GraduationScenePayload.VIEW_DISTANCE * GraduationScenePayload.VIEW_DISTANCE) {
                    visible.add(who);
                    if (changed || !viewers.contains(who) || now % 40 == 0) {
                        PacketDistributor.sendToPlayer(viewer, packet);
                        pastViewers.add(who);
                    }
                } else if (visibleSky.contains(who)
                        && (changed || viewers.contains(who) || !skyViewers.contains(who) || now % 80 == 0)) {
                    PacketDistributor.sendToPlayer(viewer, sky);
                }
            }
            skyViewers.removeAll(visibleSky);
            endSky(w);
            skyViewers.addAll(visibleSky);
            viewers.retainAll(visible);
            viewers.addAll(visible);
        }

        /** Also clears previous viewers that moved away just before a cancellation or phase change. */
        void endSky(ServerLevel w) {
            if (skyViewers.isEmpty()) return;
            var stop = GraduationSkyPayload.end(id, revision, w.dimension().location(), w.getGameTime());
            for (UUID who : skyViewers) {
                if (w.getPlayerByUUID(who) instanceof ServerPlayer viewer)
                    PacketDistributor.sendToPlayer(viewer, stop);
            }
            skyViewers.clear();
        }

        void endVisual(ServerLevel w) {
            endSky(w);
            if (lastPacket != null) {
                var old = lastPacket;
                var stop =
                        new GraduationScenePayload(
                                id,
                                ++revision,
                                w.dimension().location(),
                                Phase.END,
                                w.getGameTime(),
                                w.getGameTime(),
                                old.tutorUuid(),
                                old.tutorId(),
                                old.horseUuid(),
                                old.horseId(),
                                old.centre(),
                                null);
                for (UUID who : pastViewers) {
                    var viewer = w.getServer().getPlayerList().getPlayer(who);
                    if (viewer != null && viewer.serverLevel() == w && viewer.position().distanceToSqr(old.centre())
                            <= GraduationScenePayload.VIEW_DISTANCE * GraduationScenePayload.VIEW_DISTANCE)
                        PacketDistributor.sendToPlayer(viewer, stop);
                }
            }
            lastPacket = null;
            viewers.clear();
            pastViewers.clear();
        }

        void close(ServerLevel w) {
            closeTurn();
            endVisual(w);
            phase = Phase.END;
            ACTIVE.remove(w, this);
        }
    }

    private static boolean areaIntact(
            ServerLevel w, GraduationField.Site site, GraduationScenePayload.Tree tree) {
        BlockPos strike = site.strike();
        return w.getChunkSource().getChunkNow(strike.getX() >> 4, strike.getZ() >> 4) != null
                && GraduationField.treeLog(w.getBlockState(strike))
                && w.getBlockState(site.root()).is(w.getBlockState(strike).getBlock())
                && w.getBlockState(site.root().above()).is(w.getBlockState(strike).getBlock())
                && Block.getId(w.getBlockState(strike)) == tree.expectedStateId();
    }

    private static void tell(ServerPlayer p, String line) {
        RoxyDialogues.narrate(p, ExcursionTravel.teacher(p.serverLevel()), Component.translatable(MESSAGE + line));
    }

    private static void reply(ServerPlayer p, RoxyTutorEntity tutor, String line) {
        NpcDialogues.say(p, tutor, Component.translatable(MESSAGE + line));
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        ServerLevel w = event.getServer().overworld();
        Session s = ACTIVE.get(w);
        if (s != null) s.tick(w);
    }

    private static void leave(ServerPlayer p) {
        ServerLevel w = p.getServer().overworld();
        Session s = ACTIVE.get(w);
        if (s == null) return;
        UUID who = p.getUUID();
        s.viewers.remove(who);
        s.skyViewers.remove(who);
        if (s.owner.equals(who)) {
            s.homeNoticePending = false;
            s.closeTurn();
            s.finish(w, null, "aborted");
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) leave(p);
    }

    @SubscribeEvent
    public static void changedDimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) leave(p);
    }

    @SubscribeEvent
    public static void respawned(PlayerEvent.PlayerRespawnEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && !e.isEndConquered()) leave(p);
    }

    @SubscribeEvent
    public static void unload(net.neoforged.neoforge.event.level.LevelEvent.Unload e) {
        if (e.getLevel() instanceof ServerLevel w) {
            var session = ACTIVE.remove(w);
            if (session != null) session.closeTurn();
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent e) {
        var session = ACTIVE.remove(e.getServer().overworld());
        if (session != null) session.closeTurn();
    }

    private GraduationExcursion() {}
}
