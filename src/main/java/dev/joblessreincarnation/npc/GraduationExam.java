package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.GraduationAnswerPayload;
import dev.joblessreincarnation.network.OpenGraduationInvitePayload;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/** Personal appointments and server-validated handoff from the real gate meeting to the excursion. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class GraduationExam {
    private static final String TEACHER = "roxy_tutor";
    private static final String MESSAGE = "message.jobless_reincarnation.graduation.";
    private static final long DAY = 24_000L;

    private static @Nullable UUID registeredTeacher(ServerLevel world, @Nullable BuenaVillagePlan plan, @Nullable GraduationExamData calendar) {
        if (plan == null || (calendar != null && (!calendar.readable() || calendar.teacherMissing()))) return null;
        UUID id = GraduationJourney.plannedTutorId(plan);
        BuenaVillageData village = BuenaVillageData.get(world);
        return village != null && id.equals(village.residents().get(TEACHER)) ? id : null;
    }

    public static GraduationView view(ServerPlayer player) {
        return view(player, true);
    }

    /** Reading a diary observes the same arrangements without settling the calendar or narrating an arrival. */
    public static GraduationView observe(ServerPlayer player) {
        return view(player, false);
    }

    private static GraduationView view(ServerPlayer player, boolean updateCalendar) {
        ServerLevel world = player.serverLevel().getServer().overworld();
        var personal = personalView(player, world, updateCalendar);
        return teacherReturning(world, updateCalendar)
                ? new GraduationView(personal.stage(), personal.revision(), personal.appointmentDay(),
                        personal.today(), personal.approachingDawn(), true)
                : personal;
    }

    private static GraduationView personalView(ServerPlayer player, ServerLevel world, boolean updateCalendar) {
        long time = world.getDayTime();
        long today = Math.floorDiv(time, DAY);
        GraduationExamData data = GraduationExamData.existing(world);
        if (data != null && !data.readable()) return new GraduationView(GraduationView.Stage.CALENDAR_UNAVAILABLE, 0, -1, today);
        UUID who = player.getUUID();
        if (data != null && updateCalendar) data.reconcile(time);
        var record = data == null ? null : updateCalendar ? data.scheduledEntry(who) : data.observedEntry(who, time);
        if (data != null && data.passed(who))
            return new GraduationView(data.giftPending(who) ? GraduationView.Stage.GIFT_PENDING : GraduationView.Stage.PASSED,
                    record.revision(), record.day(), today);
        var live = updateCalendar ? GraduationExcursion.viewStage(player) : GraduationExcursion.observeStage(player);
        if (live != null) {
            return new GraduationView(live, record == null ? 0 : record.revision(), record == null ? -1 : record.day(), today);
        }
        BuenaVillagePlan plan = GraduationJourney.villagePlan(world);
        boolean met = record != null && record.stage() == GraduationExamData.Stage.MET;
        UUID teacherId = registeredTeacher(world, plan, data);
        if (met && teacherId == null)
            return new GraduationView(GraduationView.Stage.MET_UNAVAILABLE, record.revision(), record.day(), today);
        if (plan == null) return new GraduationView(GraduationView.Stage.UNAVAILABLE, 0, -1, today);
        if (teacherId == null) return new GraduationView(GraduationView.Stage.NO_TEACHER, 0, -1, today);
        if (!IcicleLesson.qualified(player)) return new GraduationView(GraduationView.Stage.LOCKED, 0, -1, today);
        if (data == null) return new GraduationView(GraduationView.Stage.READY, 0, -1, today);
        GraduationExamData.Entry entry = record;
        boolean beforeDawn = entry.stage() == GraduationExamData.Stage.BOOKED
                && GraduationExamData.beforeScheduledDawn(time, entry.day());
        GraduationView.Stage stage = switch (entry.stage()) {
            case UNSEEN -> GraduationView.Stage.READY;
            case INVITED -> GraduationView.Stage.INVITED;
            case POSTPONED, CANCELLED -> GraduationView.Stage.POSTPONED;
            case LAPSED -> GraduationView.Stage.LAPSED;
            case TEACHER_LATE -> GraduationView.Stage.TEACHER_LATE;
            case MET -> (updateCalendar ? data.canDepart(who, time) : data.observesDeparture(who, time)) ? GraduationView.Stage.MET
                    : data.demonstrationSeen(who) ? GraduationView.Stage.DEMONSTRATION_SEEN : GraduationView.Stage.MET_REBOOK;
            case BOOKED -> {
                if (today != entry.day() && !beforeDawn) yield GraduationView.Stage.BOOKED;
                if (teacherReturning(world, updateCalendar)) yield GraduationView.Stage.BOOKED;
                if (updateCalendar ? GraduationExcursion.occupiesTeacher(world)
                        : GraduationExcursion.observeTeacherOccupied(world)) yield GraduationView.Stage.AT_HOME;
                if (world.getEntity(teacherId) instanceof RoxyTutorEntity teacher) {
                    if (GraduationJourney.atGate(teacher)) {
                        if (beforeDawn) yield GraduationView.Stage.WAIT_DAWN;
                        // A dawn snapshot taken before the next world tick must agree with the expiry decision.
                        if (updateCalendar && !entry.teacherArrived()) recordArrival(world, data, player.getUUID(), time, teacher);
                        yield GraduationView.Stage.AT_GATE;
                    }
                    if (GraduationJourney.departing(teacher)) {
                        yield GraduationJourney.delayed(teacher) ? GraduationView.Stage.DELAYED : GraduationView.Stage.EN_ROUTE;
                    }
                }
                yield beforeDawn ? GraduationView.Stage.BOOKED : GraduationView.Stage.AT_HOME;
            }
        };
        return new GraduationView(stage, entry.revision(), entry.day(), today, beforeDawn);
    }

    private static boolean teacherReturning(ServerLevel world, boolean updateCalendar) {
        return updateCalendar ? ExcursionTravel.returning(world) : ExcursionTravel.observesReturning(world);
    }

    /** Handles the owner's current exam conversation before ordinary spell guidance. */
    static boolean reply(ServerPlayer player, RoxyTutorEntity teacher, @Nullable Component preface) {
        if (!IcicleLesson.qualified(player) || !GraduationJourney.isVillageTutor(teacher)) return false;
        // Meeting the planned resident is also proof of her existence after upgrading an older save.
        // Persist a missing observation so Course Notes still works when her chunk unloads.
        var village = BuenaVillageData.get(player.serverLevel());
        if (village == null || village.plan() == null) return false;
        if (!teacher.getUUID().equals(village.residents().get(TEACHER)))
            village.residentSeen(village.plan().id, TEACHER, teacher.getUUID());
        GraduationExamData data = GraduationExamData.get(player.serverLevel());
        if (!data.readable()) return false;
        UUID who = player.getUUID();
        data.inviteOnce(who);
        GraduationView latest = view(player);
        Component body;
        NpcDialogues.Option[] options = {};
        switch (latest.stage()) {
            case INVITED -> {
                body = line("invite");
                options = new NpcDialogues.Option[]{
                        appointment(player, teacher, latest, "accept", GraduationAnswerPayload.Action.ACCEPT),
                        appointment(player, teacher, latest, "postpone", GraduationAnswerPayload.Action.POSTPONE)};
            }
            case BOOKED, AT_HOME -> body = line("booked", latest.dayLabel());
            case EN_ROUTE -> { player.sendSystemMessage(line("on_way")); return true; }
            case DELAYED -> body = line("delayed");
            case WAIT_DAWN -> body = line("before_dawn");
            case AT_GATE -> body = line("gate_wait");
            case MET -> body = line("met");
            case POSTPONED, LAPSED, TEACHER_LATE, MET_REBOOK, DEMONSTRATION_SEEN -> {
                boolean continuation = latest.stage() == GraduationView.Stage.MET_REBOOK
                        || latest.stage() == GraduationView.Stage.DEMONSTRATION_SEEN;
                if (continuation && !data.canRebook(who, player.serverLevel().getDayTime())) return false;
                body = Component.translatable(RoxyDialogues.PREFIX + "rebook_question");
                options = new NpcDialogues.Option[]{
                        appointment(player, teacher, latest, "rebook", continuation
                                ? GraduationAnswerPayload.Action.REBOOK : GraduationAnswerPayload.Action.ACCEPT),
                        RoxyDialogues.dismiss("later")};
            }
            case GIFT_PENDING -> {
                body = Component.translatable(RoxyDialogues.PREFIX + "gift_claim_question");
                options = new NpcDialogues.Option[]{RoxyDialogues.option("claim_gift", () -> {
                    switch (data.tryGiveGift(player, teacher)) {
                        case GIVEN -> NpcDialogues.say(player, teacher, line("exam.gift_claimed"));
                        case FULL -> NpcDialogues.say(player, teacher, line("exam.gift_full"));
                        default -> {}
                    }
                }), RoxyDialogues.dismiss("claim_later")};
            }
            default -> { return false; }
        }
        NpcDialogues.show(player, teacher, preface == null ? List.of(body) : List.of(preface, body), options);
        return true;
    }

    private static NpcDialogues.Option appointment(ServerPlayer p, RoxyTutorEntity tutor, GraduationView offered,
            String label, GraduationAnswerPayload.Action action) {
        return RoxyDialogues.option(label, () -> {
            if (!GraduationJourney.isVillageTutor(tutor) || GraduationExcursion.occupiesTeacher(p.serverLevel())) return;
            GraduationView current = view(p);
            if (current.stage() != offered.stage() || current.revision() != offered.revision()) return;
            Component result = apply(p, new GraduationAnswerPayload(action, offered.revision()));
            if (result != null) NpcDialogues.say(p, tutor, result);
        });
    }

    static void offerDeparture(ServerPlayer p, RoxyTutorEntity tutor, boolean justMet) {
        long revision = view(p).revision();
        Component prompt = Component.translatable(RoxyDialogues.PREFIX + "depart_prompt");
        NpcDialogues.show(p, tutor, justMet ? List.of(line("met"), prompt) : List.of(prompt),
                RoxyDialogues.option("depart", () -> {
                    if (view(p).revision() == revision && !IcicleLesson.isDemonstrating(tutor))
                        GraduationExcursion.tryStart(p, tutor);
                }), RoxyDialogues.dismiss("prepare"));
    }

    /** Course Notes is remote. Its existing calendar authority does not require a loaded or nearby teacher. */
    public static void answer(ServerPlayer player, GraduationAnswerPayload answer) {
        Component result = apply(player, answer);
        if (result != null) player.sendSystemMessage(RoxyDialogues.attributed(null, result));
    }

    private static @Nullable Component apply(ServerPlayer player, GraduationAnswerPayload answer) {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator() || !IcicleLesson.qualified(player)) return null;
        ServerLevel world = player.serverLevel().getServer().overworld();
        GraduationExamData data = GraduationExamData.existing(world);
        if (data == null || registeredTeacher(world, GraduationJourney.villagePlan(world), data) == null) return null;
        UUID who = player.getUUID();
        long time = world.getDayTime();
        data.reconcile(time);
        switch (answer.action()) {
            case ACCEPT -> {
                if (data.accept(who, answer.revision(), time)) return line("accept", view(player).dayLabel());
            }
            case POSTPONE -> {
                if (data.postpone(who, answer.revision())) return line("postpone");
            }
            case CANCEL -> {
                if (data.cancel(who, answer.revision(), time)) return line("cancel");
            }
            case REINVITE -> {
                if (answer.requestId() != 0 && data.reinvite(who, answer.revision()))
                    open(player, data.entry(who), answer.requestId());
            }
            case REBOOK -> {
                if (data.rebook(who, answer.revision(), time)) {
                    long day = data.scheduledEntry(who).day();
                    return line("accept", new GraduationView(GraduationView.Stage.BOOKED, 0, day, Math.floorDiv(time, DAY),
                            GraduationExamData.beforeScheduledDawn(time, day)).dayLabel());
                }
            }
        }
        return null;
    }

    public static boolean shouldWaitAtGate(RoxyTutorEntity teacher) {
        if (!(teacher.level() instanceof ServerLevel world) || world.dimension() != Level.OVERWORLD) return false;
        GraduationExamData data = GraduationExamData.existing(world);
        return data != null && data.journeyShouldTravel(world.getDayTime()) && GraduationJourney.isVillageTutor(teacher)
                && !GraduationExcursion.occupiesTeacher(world);
    }

    public static void reachedGate(RoxyTutorEntity teacher) {
        if (!(teacher.level() instanceof ServerLevel world) || world.dimension() != Level.OVERWORLD) return;
        GraduationExamData data = GraduationExamData.existing(world);
        if (data == null) return;
        long time = world.getDayTime();
        UUID who = data.ownerInWindow(time);
        if (who != null && !data.scheduledEntry(who).teacherArrived() && !GraduationExcursion.occupiesTeacher(world)
                && GraduationJourney.atGate(teacher))
            recordArrival(world, data, who, time, teacher);
    }

    private static void recordArrival(ServerLevel world, GraduationExamData data, UUID who, long time, RoxyTutorEntity teacher) {
        if (data.markTeacherArrived(who, time)) {
            ServerPlayer owner = world.getServer().getPlayerList().getPlayer(who);
            if (owner != null) RoxyDialogues.narrate(owner, teacher, line("gate_wait"));
        }
    }

    static boolean meet(ServerPlayer player, RoxyTutorEntity teacher) {
        if (teacher.level().dimension() != Level.OVERWORLD || !IcicleLesson.qualified(player)) return false;
        ServerLevel world = player.serverLevel();
        GraduationExamData data = GraduationExamData.existing(world);
        long now = world.getDayTime();
        if (data == null || !player.getUUID().equals(data.ownerInWindow(now)) || GraduationExcursion.occupiesTeacher(world)
                || !GraduationJourney.isVillageTutor(teacher)
                || !data.meet(player.getUUID(), now, GraduationJourney.atGate(teacher))) return false;
        return true;
    }

    /** Caller has already checked the initial native interaction. Recheck the live teacher for the final handoff. */
    public static boolean canDepart(ServerPlayer player, RoxyTutorEntity teacher) {
        ServerLevel world = player.serverLevel();
        if (world.dimension() != Level.OVERWORLD || !IcicleLesson.qualified(player) || !teacher.validConversationPlayer(player))
            return false;
        var data = GraduationExamData.existing(world);
        return data != null && data.canDepart(player.getUUID(), world.getDayTime()) && GraduationJourney.atGate(teacher);
    }

    public static long consumeDeparture(ServerPlayer player, RoxyTutorEntity teacher) {
        if (!canDepart(player, teacher)) return 0;
        return GraduationExamData.get(player.serverLevel()).consumeDeparture(player.getUUID(), player.serverLevel().getDayTime());
    }

    /** The scene controller additionally checks the participant's presence at the final healing cue. */
    public static boolean finishDemonstration(ServerPlayer player, long token) {
        ServerLevel world = player.serverLevel();
        if (world.dimension() != Level.OVERWORLD || world.getEntity(player.getUUID()) != player
                || !player.isAlive() || player.isRemoved() || player.isSpectator()) return false;
        var data = GraduationExamData.existing(world);
        return data != null && data.finishDemonstration(player.getUUID(), token);
    }

    public static void endDeparture(ServerLevel level, UUID owner, long token) {
        var data = GraduationExamData.existing(level);
        if (data != null) data.endDeparture(owner, token);
    }

    private static void open(ServerPlayer player, GraduationExamData.Entry entry, int requestId) {
        PacketDistributor.sendToPlayer(player, new OpenGraduationInvitePayload(entry.revision(), requestId));
    }

    private static Component line(String key, Object... arguments) {
        return Component.translatable(MESSAGE + key, arguments);
    }

    private static void deliverNotice(GraduationExamData data, ServerPlayer player) {
        var expired = data.takeExpiryNotice(player.getUUID());
        if (expired != null) RoxyDialogues.narrate(player, null, line(expired == GraduationExamData.Stage.LAPSED ? "lapsed" : "teacher_late"));
    }

    @SubscribeEvent public static void teacherLeft(EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof RoxyTutorEntity teacher) || !(event.getLevel() instanceof ServerLevel world)
                || world.dimension() != Level.OVERWORLD) return;
        Entity.RemovalReason reason = teacher.getRemovalReason();
        if (reason != Entity.RemovalReason.KILLED && reason != Entity.RemovalReason.DISCARDED
                && reason != Entity.RemovalReason.CHANGED_DIMENSION) return;
        var village = BuenaVillageData.get(world);
        if (village != null && village.plan() != null
                && GraduationJourney.plannedTutorId(village.plan()).equals(teacher.getUUID()))
            GraduationExamData.get(world).teacherLeft();
    }

    /** Called after successful addition, not from the cancellable pre-join event. */
    static void teacherAdded(RoxyTutorEntity teacher) {
        if (!(teacher.level() instanceof ServerLevel world) || world.dimension() != Level.OVERWORLD) return;
        GraduationExamData data = GraduationExamData.existing(world);
        if (data == null || !data.teacherMissing()) return;
        var plan = GraduationJourney.villagePlan(world);
        if (plan != null && GraduationJourney.plannedTutorId(plan).equals(teacher.getUUID())) data.teacherReturned();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        ServerLevel world = event.getServer().overworld();
        GraduationExamData data = GraduationExamData.existing(world);
        if (data == null) return;
        // Arrival belongs to the Overworld clock, even if a loaded resident is outside entity-ticking range.
        // No ticket is created: look up only the planned tutor already present in the entity index.
        long time = world.getDayTime();
        UUID owner = data.ownerInWindow(time);
        if (owner != null && !data.scheduledEntry(owner).teacherArrived() && !GraduationExcursion.occupiesTeacher(world)) {
            var village = BuenaVillageData.get(world);
            if (village != null && village.plan() != null) {
                var entity = world.getEntity(GraduationJourney.plannedTutorId(village.plan()));
                // atGate rechecks the compatible plan, exact resident and live collision surface.
                if (entity instanceof RoxyTutorEntity teacher && GraduationJourney.atGate(teacher))
                    recordArrival(world, data, owner, time, teacher);
            }
        }
        if (world.getGameTime() % 20 == 0) {
            for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) deliverNotice(data, player);
        }
    }

    private static void rejoin(PlayerEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ServerLevel world = player.serverLevel().getServer().overworld();
        GraduationExamData data = GraduationExamData.existing(world);
        if (data != null) {
            data.reconcile(world.getDayTime());
            deliverNotice(data, player);
        }
    }

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) { rejoin(event); }
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent event) { rejoin(event); }
    @SubscribeEvent public static void changedDimension(PlayerEvent.PlayerChangedDimensionEvent event) { rejoin(event); }

    private GraduationExam() {}
}
