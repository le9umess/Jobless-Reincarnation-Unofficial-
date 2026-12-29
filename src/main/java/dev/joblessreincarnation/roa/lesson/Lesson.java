package dev.joblessreincarnation.roa.lesson;

import static dev.joblessreincarnation.roa.lesson.RoaLessons.*;

import dev.joblessreincarnation.compat.epic.SchoolSkills;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.roa.RoaGuidance;
import dev.joblessreincarnation.roa.RoaStory;
import dev.joblessreincarnation.training.SchoolForm;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.IntPredicate;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.entitypatch.player.ServerPlayerPatch;

/** A short, cancellable lesson. Only the last response or completed drill can commit a bit. */
final class Lesson {
    private enum Stage { GATHER, QUESTION, DEMONSTRATE, COURT_DEMO, STEP, APPROACH, CONTACT, EVADE, SEPARATE, RESPOND, ADVANCED }
    private static final int MEET_LIMIT = 1200, PRACTICE_LIMIT = 600;
    private static final int COURT_PHASE_LIMIT = 20 * 180, COURT_LIMIT = 20 * 300;
    final ServerPlayer player;
    final ServerLevel world;
    final RoaActor eris;
    @Nullable final RoaActor ghislaine;
    @Nullable final CampStudy.Seat camp;
    final int course;
    private final AdvancedLesson advanced;
    private final boolean review;
    private boolean settling;
    private final IntPredicate credit;
    private final BlockPos origin;
    private final LessonRoom room;
    private final RoaGuidance guidance;
    private final BlockPos meeting;
    private final LessonWalk erisWalk, teacherWalk;
    private final long started;
    private Stage stage = Stage.GATHER;
    private long since, nextSpaceNotice, nextHint;
    private boolean reminded, firstResponse, secondResponse, askedSword, askedSpace;
    private String hint;
    private UUID coaching;
    private String coachingHint;
    private long revision;
    private int hits, stalled;
    private Vec3 start = Vec3.ZERO, away, withdrawal;
    private CourtDemonstration demo;
    private boolean introduced, invitedAgain;

    Lesson(ServerPlayer player, RoaActor eris, RoaActor ghislaine, BlockPos origin, int course, IntPredicate credit) {
        this(player, eris, ghislaine, origin, course, credit, false, false, false);
    }

    Lesson(ServerPlayer player, RoaActor eris, RoaActor ghislaine, BlockPos origin, int course, IntPredicate credit,
            boolean advanced, boolean review, boolean flashback) {
        this(player, eris, ghislaine, origin, course, credit, advanced, review, flashback, null);
    }

    Lesson(ServerPlayer player, RoaActor eris, CampStudy.Seat camp, int course, IntPredicate credit, boolean advanced) {
        this(player, eris, null, camp.centre(), course, credit, advanced, false, false, camp);
    }

    private Lesson(ServerPlayer player, RoaActor eris, @Nullable RoaActor ghislaine, BlockPos origin, int course,
                   IntPredicate credit, boolean advanced, boolean review, boolean flashback, @Nullable CampStudy.Seat camp) {
        this.camp = camp;
        this.player = player;
        this.world = player.serverLevel();
        this.eris = eris;
        this.ghislaine = ghislaine;
        this.origin = origin;
        this.course = course;
        this.credit = credit;
        room = course == FOOTWORK || course == SPARRING ? LessonRoom.COURT : LessonRoom.STUDY;
        guidance = RoaGuidance.forPlayer(player, origin);
        // Mark open floor facing the pair, not a spot that an actor must occupy.
        meeting = room == LessonRoom.COURT ? origin.offset(94, 4, 57) : origin.offset(62, 4, 58);
        started = since = world.getGameTime();
        erisWalk = camp == null ? new LessonWalk(eris, origin, room, started) : null;
        teacherWalk = camp == null ? new LessonWalk(ghislaine, origin, room, started) : null;
        this.review = review;
        this.advanced = advanced ? new AdvancedLesson(this, flashback) : null;
    }

    BlockPos city() { return origin; }

    boolean includes(RoaActor actor) { return actor == eris || ghislaine != null && actor == ghislaine; }

    RoaActor stepPartner() { return camp == null ? ghislaine : eris; }

    String line(String key) {
        if (camp == null) return key;
        return switch (key) {
            case "cast", "read_question", "count_question", "count_eris", "step", "timeout", "interrupted",
                    "adv_reading.start", "adv_arithmetic.start", "adv_magic.start", "adv_footwork.start", "adv_sparring.start",
                    "adv_magic.step2_question", "adv_magic.step2_opt_stop", "adv_magic.step2_opt_praise",
                    "adv_magic.step2_wrong", "adv_magic.curtain_safe", "adv_magic.done", "adv_reading.done",
                    "adv_footwork.align", "adv_footwork.right", "adv_footwork.left", "adv_footwork.settle", "adv_footwork.done",
                    "adv_sparring.done" -> "camp." + key;
            default -> key;
        };
    }

    private void phase(Stage next) {
        stage = next;
        since = world.getGameTime();
    }

    void advancedPhase() { phase(Stage.ADVANCED); }

    void tell(@Nullable RoaActor speaker, String key, Object... args) {
        if (camp == null) NpcDialogues.narrate(player, speaker, List.of(text(key, args)));
        else NpcDialogues.travelNotice(player, speaker == eris ? eris.getName() : CampStudy.DIARY, text(line(key), args));
    }

    void ask(RoaActor speaker, Component prompt, NpcDialogues.Option... choices) {
        if (camp == null) NpcDialogues.say(player, speaker, prompt, choices);
        else if (!camp.diary().ask(prompt, choices)) stop(this);
    }

    boolean readingQuestion() {
        return camp == null ? NpcDialogues.reading(player) : camp.diary().reading();
    }

    // Only live directions share a revision stream. The introduction, demonstrations,
    // grading and interactive choices must survive when the next move replaces this one.
    void coach(RoaActor speaker, String line, String forHint) {
        if (coaching == null) coaching = UUID.randomUUID();
        coachingHint = forHint;
        PacketDistributor.sendToPlayer(player, new NpcDialoguePayload(NpcDialoguePayload.Mode.NARRATION,
                coaching, ++revision, world.dimension().location(), speaker.getId(), speaker.getUUID(),
                speaker.getName(), List.of(text(line)), List.of()));
    }

    private void dismissCoaching() {
        if (coachingHint == null) return;
        coachingHint = null;
        if (player.serverLevel() != world || player.hasDisconnected()) return;
        // A source-free CLOSE withdraws just this strip (including pages awaiting display).
        PacketDistributor.sendToPlayer(player, new NpcDialoguePayload(NpcDialoguePayload.Mode.CLOSE,
                coaching, ++revision, world.dimension().location(), -1, new UUID(0, 0),
                Component.empty(), List.of(), List.of()));
    }

    private boolean available(RoaActor actor) {
        return actor.isAlive() && !actor.isRemoved() && !actor.inCoach() && actor.level() == world
                && world.getEntity(actor.getUUID()) == actor && actor.distanceToSqr(player) <= 56 * 56;
    }

    private boolean valid() {
        return current(this) && player.serverLevel() == world && world.getEntity(player.getUUID()) == player
                && eligible(player) && available(eris)
                && (camp == null ? available(ghislaine) : camp.held().getAsBoolean());
    }

    private boolean together() {
        if (camp != null) return CampStudy.inside(origin, player) && CampStudy.inside(origin, eris)
                && player.distanceToSqr(eris) <= 64 && player.hasLineOfSight(eris);
        return room.contains(origin, player) && room.contains(origin, eris) && room.contains(origin, ghislaine)
                && player.distanceToSqr(eris) <= 64 && player.distanceToSqr(ghislaine) <= 64
                && player.hasLineOfSight(eris) && player.hasLineOfSight(ghislaine);
    }

    void welcome(RoaActor speaker) {
        if (advanced == null && course == MAGIC && Arrays.stream(SpellCatalog.values()).noneMatch(spell -> spell.knows(player))) {
            if (camp == null) NpcDialogues.say(player, speaker, text("learn_magic"));
            else tell(null, "learn_magic");
            stop(this);
            return;
        }
        if (camp != null) {
            if (!ready()) {
                tell(null, "camp.near");
                stop(this);
            } else if (room == LessonRoom.STUDY) startClass(eris);
            return;
        }
        if (room == LessonRoom.STUDY && together()) {
            startClass(speaker);
        } else {
            directToRoom(started);
        }
    }

    boolean ready() { return valid() && together() && !settling; }

    void remind(RoaActor actor) {
        if (camp != null) {
            if (ready() && !readingQuestion()) ask(eris, text("continue"), choice("resume", () -> {}), choice("stop", () -> stop(this)));
            return;
        }
        if (advanced != null && stage == Stage.ADVANCED) {
            advanced.remind(actor);
            return;
        }
        if ((stage == Stage.GATHER || stage == Stage.QUESTION) && together() && room == LessonRoom.STUDY) {
            startClass(actor);
            return;
        }
        var expected = stage;
        NpcDialogues.scene(player, actor, () -> current(this) && stage == expected, List.of(text("continue")),
                choice("resume", () -> {}), choice("stop", () -> stop(this)));
    }

    void tick() {
        if (!valid()) { stop(this); return; }
        long now = world.getGameTime();
        int limit = room == LessonRoom.COURT ? COURT_LIMIT : MEET_LIMIT + PRACTICE_LIMIT;
        int phaseLimit = room == LessonRoom.COURT ? COURT_PHASE_LIMIT : PRACTICE_LIMIT;
        if (now < since || now - started >= limit
                || stage == Stage.GATHER && now - started >= MEET_LIMIT
                || stage != Stage.GATHER && now - since >= phaseLimit) {
            tell(ghislaine, "timeout");
            stop(this);
            return;
        }
        if (stage == Stage.GATHER) {
            gather(now);
            return;
        }
        if (!together()) { interrupt(); return; }
        if (stage == Stage.COURT_DEMO) {
            if (!canPractise(now)) return;
            if (demo.tick(now) && current(this)) {
                // FINISH already released both demonstrators. Keep releaseDemo() for interruptions.
                demo = null;
                if (!ready()) { stop(this); return; }
                beginPractice();
            }
            return;
        }
        if (stage == Stage.ADVANCED && advanced.sparring()) {
            advanced.tick(now);
            return;
        }
        if (course == SPARRING && advanced == null) {
            if (!canPractise(now)) return;
            if (camp == null) face(ghislaine);
            var towards = player.position().subtract(eris.position());
            float yaw = (float) Math.toDegrees(Math.atan2(-towards.x, towards.z));
            eris.setYRot(Mth.approachDegrees(eris.getYRot(), yaw, 24));
            eris.setYBodyRot(eris.getYRot());
            eris.getLookControl().setLookAt(player, 35, 30);
            practise(now);
            return;
        }
        face(eris);
        if (camp == null) face(ghislaine);
        switch (stage) {
            case QUESTION -> {
                if (!readingQuestion()) stop(this);
            }
            case STEP -> {
                if (canPractise(now)) step(now);
                else if (!woodenSword()) start = player.position();
            }
            case RESPOND -> respond(now);
            case ADVANCED -> advanced.tick(now);
            default -> { }
        }
    }

    private boolean canPractise(long now) {
        boolean reading = NpcDialogues.reading(player);
        if (reading || !woodenSword()) {
            if (!reading) needSword(stepPartner(), now);
            eris.getNavigation().stop();
            if (camp == null) ghislaine.getNavigation().stop();
            return false;
        }
        if ("equip".equals(hint)) clearHint();
        return true;
    }

    private void face(RoaActor actor) {
        actor.getNavigation().stop();
        actor.getLookControl().setLookAt(player, 35, 30);
    }

    private void directToRoom(long now) {
        if (NpcDialogues.reading(player) || together()
                || room.contains(origin, player) && player.position().distanceToSqr(Vec3.atBottomCenterOf(meeting)) <= 9)
            guidance.hide();
        else guidance.route(meeting, text(room == LessonRoom.COURT ? "meet_court" : "meet_study"), now);
    }

    private void gather(long now) {
        if (camp == null) {
            directToRoom(now);
            boolean first = guide(eris, erisWalk, now);
            boolean second = guide(ghislaine, teacherWalk, now);
            if (!first || !second) return;
        } else {
            if (!together()) { interrupt(); return; }
            face(eris);
        }
        if (!together() || NpcDialogues.reading(player)) return;
        guidance.hide();
        if (room == LessonRoom.STUDY) {
            if (camp != null) { startClass(eris); return; }
            if (NpcDialogues.validSpeaker(player, eris)) startClass(eris);
            else if (NpcDialogues.validSpeaker(player, ghislaine)) startClass(ghislaine);
            else if (!reminded) {
                tell(eris, "talk_here");
                reminded = true;
            }
            return;
        }
        if (!woodenSword()) {
            needSword(stepPartner(), now);
            return;
        }
        clearHint();
        if (camp != null) {
            // No second demonstrator at camp. Keep the estate's live drills and scoring.
            if (advanced != null && course == FOOTWORK) tell(null, advanced.opening());
            beginPractice();
            return;
        }
        phase(Stage.COURT_DEMO);
        // Announce this lesson once before either actor moves. The live instruction session
        // may replace a stale step, but must not erase the intro on the very next tick.
        if (advanced != null && course == FOOTWORK) tell(ghislaine, advanced.opening());
        demo = new CourtDemonstration(this, origin, advanced != null);
    }

    private void releaseDemo() {
        if (demo == null) return;
        var active = demo;
        demo = null;
        active.release();
    }

    private void beginPractice() {
        clearHint();
        if (advanced != null) {
            advanced.startCourt();
            return;
        }
        if (course == FOOTWORK) {
            start = player.position();
            phase(Stage.STEP);
            var partner = stepPartner();
            partner.setDemonstrating(true);
            coach(partner, camp == null && knowsArmStrike(player) ? "step_review" : line("step"), line("step"));
        } else {
            phase(Stage.APPROACH);
            eris.setDemonstrating(true);
        }
    }

    private boolean guide(RoaActor actor, LessonWalk walk, long now) {
        var result = walk.tick(world, now);
        if (result == LessonWalk.Result.READY) {
            face(actor);
            return true;
        }
        // Recovered actors still have to pass the ordinary READY and together checks.
        if (result == LessonWalk.Result.OCCUPIED) askForRoom(now);
        return false;
    }

    void needSword(RoaActor actor, long now) {
        if (!askedSword) coach(actor, "equip", "equip");
        askedSword = true;
        hint(now, "", "equip");
    }

    // Keep one current instruction visible at minimal particles. Refresh independently
    // of the short-lived ground marker and send a changed instruction immediately.
    void hint(long now, String arrow, String key) {
        if (coachingHint != null && !key.equals(coachingHint)) dismissCoaching();
        if (key.equals(hint) && now < nextHint) return;
        hint = key;
        nextHint = now + 30;
        var prompt = Component.literal(arrow).withStyle(ChatFormatting.GOLD).append(text(key));
        player.displayClientMessage(prompt, true);
    }

    void clearHint() {
        dismissCoaching();
        if (hint == null) return;
        hint = null;
        if (player.serverLevel() == world && !player.hasDisconnected())
            player.displayClientMessage(Component.empty(), true);
    }

    void clearPreparation() {
        if ("equip".equals(hint) || "room".equals(hint)) clearHint();
    }

    void askForRoom(long now) {
        if (room == LessonRoom.COURT) {
            if (!askedSpace) coach(stepPartner(), "room", "room");
            askedSpace = true;
            hint(now, "", "room");
            return;
        }
        if (now < nextSpaceNotice) return;
        nextSpaceNotice = now + 120;
        tell(ghislaine, "room");
    }

    private void startClass(RoaActor actor) {
        guidance.hide();
        if (!valid() || !together()) { stop(this); return; }
        face(eris);
        if (camp == null) face(ghislaine);
        if (advanced != null) {
            advanced.startStudy(actor);
            return;
        }
        if (course == MAGIC) {
            phase(Stage.DEMONSTRATE);
            tell(ghislaine, "cast");
            return;
        }
        phase(Stage.QUESTION);
        boolean reading = course == READING;
        var right = choice(reading ? "book" : "six", this::answer);
        var wrong = choice(reading ? "horse" : "five", () -> {
            if (!valid() || !together()) { stop(this); return; }
            ask(actor, text(reading ? "read_again" : "count_again"),
                    choice("retry", () -> startClass(actor)), choice("stop", () -> stop(this)));
        });
        ask(actor, text(line(reading ? "read_question" : "count_question")),
                reading ? right : wrong, reading ? wrong : right, choice("stop", () -> stop(this)));
    }

    private void answer() {
        if (!valid() || !together() || stage != Stage.QUESTION) { stop(this); return; }
        phase(Stage.RESPOND);
    }

    void demonstrate() {
        if (stage != Stage.DEMONSTRATE || !valid() || !together()) return;
        phase(Stage.RESPOND);
    }

    private void respond(long now) {
        long age = now - since;
        String topic = switch (course) {
            case READING -> "read";
            case ARITHMETIC -> "count";
            default -> "magic";
        };
        if (age >= 1 && !firstResponse) {
            firstResponse = true;
            eris.swing(InteractionHand.MAIN_HAND);
            tell(eris, course == MAGIC && eris.olderEris() ? "magic_eris.later" : topic + "_eris");
        } else if (age >= 42 && !secondResponse) {
            secondResponse = true;
            if (camp != null) return;
            ghislaine.swing(InteractionHand.MAIN_HAND);
            tell(ghislaine, topic + "_ghislaine");
            if (course == MAGIC) {
                for (var actor : List.of(eris, ghislaine)) {
                    var point = actor.getEyePosition().add(actor.getLookAngle().scale(.55)).add(0, -.3, 0);
                    world.sendParticles(ParticleTypes.ENCHANT, point.x, point.y, point.z, 7, .1, .05, .1, .01);
                }
            }
        } else if (age >= 76 && secondResponse) finish(ghislaine);
    }

    static boolean knowsArmStrike(ServerPlayer player) {
        if (!player.hasData(ModAttachments.SWORD_TRAINING)
                || !player.getData(ModAttachments.SWORD_TRAINING).mastered(SchoolForm.ARM_STRIKE)) return false;
        var patch = EpicFightCapabilities.getEntityPatch(player, ServerPlayerPatch.class);
        return patch != null && patch.getPlayerSkills().hasLearned(SchoolSkills.skill(SchoolForm.ARM_STRIKE));
    }

    boolean woodenSword() {
        return player.getMainHandItem().is(ModContent.PRACTICE_WOODEN_SWORD.get());
    }

    void contact(RoaActor actor) {
        if (actor != eris || !ready()) return;
        if (advanced != null) {
            if (stage == Stage.ADVANCED) advanced.contact();
            return;
        }
        if (course != SPARRING || stage != Stage.CONTACT || !woodenSword() || NpcDialogues.reading(player)
                || !NpcDialogues.validSpeaker(player, eris) || !player.onGround()) return;
        long now = world.getGameTime();
        if (!LessonRoom.clearLane(player, eris)) { askForRoom(now); return; }
        if (now - since < 8 || player.getAttackStrengthScale(.5F) < 1) return;
        if (hits == 1) {
            player.resetAttackStrengthTicker();
            clearHint();
            finish(eris);
            return;
        }
        start = player.position();
        away = start.subtract(eris.position()).multiply(1, 0, 1).normalize();
        if (away.lengthSqr() < .01) { askForRoom(now); return; }
        withdrawal = eris.position().subtract(away.scale(1.15));
        player.resetAttackStrengthTicker();
        hits = 1;
        eris.swing(InteractionHand.MAIN_HAND);
        phase(Stage.EVADE);
        coach(eris, "evade", "evade_cue");
        hint(now, "↓ ", "evade_cue");
    }

    private boolean walkPractice(Vec3 goal, long now) {
        var before = eris.position();
        boolean arrived = CourtDemonstration.move(eris, goal, .125);
        if (arrived || !before.equals(eris.position())) {
            stalled = 0;
            clearHint();
        } else if (++stalled >= 12) askForRoom(now);
        return arrived;
    }

    /** Two real approaches, separated by the learner's dodge and Eris's own withdrawal. */
    private void practise(long now) {
        if (!player.onGround() || !LessonRoom.clearLane(player, eris)) {
            eris.getNavigation().stop();
            if (player.onGround()) askForRoom(now);
            return;
        }
        switch (stage) {
            case APPROACH -> {
                Vec3 direction = eris.position().subtract(player.position()).multiply(1, 0, 1).normalize();
                if (direction.lengthSqr() < .01) { askForRoom(now); return; }
                Vec3 target = new Vec3(player.getX(), eris.getY(), player.getZ()).add(direction.scale(1.35));
                if (!walkPractice(target, now)) return;
                eris.getNavigation().stop();
                phase(Stage.CONTACT);
                if (hits == 0 && !introduced) {
                    introduced = true;
                    coach(eris, "touch", "touch_cue");
                } else if (hits == 1 && !invitedAgain) {
                    invitedAgain = true;
                    coach(eris, "again", "again_cue");
                }
                hint(now, "", hits == 0 ? "touch_cue" : "again_cue");
            }
            case CONTACT -> {
                if (!NpcDialogues.validSpeaker(player, eris)) {
                    phase(Stage.APPROACH);
                    clearHint();
                } else hint(now, "", hits == 0 ? "touch_cue" : "again_cue");
            }
            case EVADE -> {
                hint(now, "↓ ", "evade_cue");
                if (now - since >= 8 && player.position().subtract(start).dot(away) >= 1) {
                    phase(Stage.SEPARATE);
                    clearHint();
                }
            }
            case SEPARATE -> {
                if (eris.swinging) return;
                if (walkPractice(withdrawal, now)) phase(Stage.APPROACH);
            }
            default -> { }
        }
    }

    private void step(long now) {
        if (!player.onGround() || now - since < 8) return;
        var actor = stepPartner();
        if (!LessonRoom.clearLane(player, actor)) { askForRoom(now); return; }
        Vec3 facing = actor.position().subtract(start).multiply(1, 0, 1).normalize();
        if (facing.lengthSqr() < .01) {
            start = player.position();
            return;
        }
        Vec3 moved = player.position().subtract(start);
        if (Math.abs(moved.x * facing.z - moved.z * facing.x) < 1.0) {
            // Re-arm only the action bar if the player leaves the mark or changes equipment.
            if (!line("step").equals(coachingHint)) hint(now, "", line("step"));
            return;
        }
        var toTeacher = actor.position().subtract(player.position()).multiply(1, 0, 1).normalize();
        if (player.isShiftKeyDown() && player.getLookAngle().dot(toTeacher) > .5) finish(ghislaine);
        else hint(now, "◎ ", line("adv_footwork.settle"));
    }

    void finish(@Nullable RoaActor speaker) {
        if (settling) return;
        if (!ready()) { stop(this); return; }
        // The original five bits describe basic lessons only. Advanced credit is a separate transaction.
        boolean replay = review || (advanced == null && (RoaStory.lessons(player) & course) != 0);
        settling = true;
        try {
            if (!replay && !credit.test(course)) return;
            String result = replay ? "reviewed" : "done";
            if (current(this)) tell(speaker, advanced == null ? result : advanced.key(result));
        } finally {
            stop(this);
        }
    }

    void interrupt() {
        tell(ghislaine, "interrupted");
        stop(this);
    }

    void release() {
        guidance.hide();
        releaseDemo();
        if (advanced != null) advanced.release();
        clearHint();
        if (camp != null) {
            camp.diary().dismiss();
            if (!eris.isRemoved() && eris.level() == world) eris.setDemonstrating(false);
            camp.release().run();
            return;
        }
        for (var actor : List.of(eris, ghislaine)) {
            if (!actor.isRemoved() && actor.level() == world) {
                actor.getNavigation().stop();
                actor.setDemonstrating(false);
            }
        }
    }
}
