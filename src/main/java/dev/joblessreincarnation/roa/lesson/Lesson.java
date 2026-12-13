package dev.joblessreincarnation.roa.lesson;

import static dev.joblessreincarnation.roa.lesson.RoaLessons.*;

import dev.joblessreincarnation.compat.epic.SchoolSkills;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.roa.RoaStory;
import dev.joblessreincarnation.training.SchoolForm;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.entitypatch.player.ServerPlayerPatch;

/** A short, cancellable lesson. Only the last response or completed drill can commit a bit. */
final class Lesson {
    private enum Stage { GATHER, QUESTION, DEMONSTRATE, STEP, CONTACT, EVADE, RESPOND }
    private static final int MEET_LIMIT = 1200, PRACTICE_LIMIT = 600;
    final ServerPlayer player;
    private final ServerLevel world;
    private final RoaActor eris, ghislaine;
    private final int course;
    private final IntPredicate credit;
    private final BlockPos origin;
    private final LessonRoom room;
    private final LessonWalk erisWalk, teacherWalk;
    private final long started;
    private Stage stage = Stage.GATHER;
    private long since, nextSpaceNotice;
    private boolean reminded, firstResponse, secondResponse;
    private int hits;
    private Vec3 start = Vec3.ZERO;

    Lesson(ServerPlayer player, RoaActor eris, RoaActor ghislaine, BlockPos origin, int course, IntPredicate credit) {
        this.player = player;
        this.world = player.serverLevel();
        this.eris = eris;
        this.ghislaine = ghislaine;
        this.origin = origin;
        this.course = course;
        this.credit = credit;
        room = course == FOOTWORK || course == SPARRING ? LessonRoom.COURT : LessonRoom.STUDY;
        started = since = world.getGameTime();
        erisWalk = new LessonWalk(eris, origin, room, started);
        teacherWalk = new LessonWalk(ghislaine, origin, room, started);
    }

    boolean includes(RoaActor actor) { return actor == eris || actor == ghislaine; }

    private void phase(Stage next) {
        stage = next;
        since = world.getGameTime();
    }

    private void tell(RoaActor speaker, String key, Object... args) {
        NpcDialogues.narrate(player, speaker, List.of(text(key, args)));
    }

    private boolean available(RoaActor actor) {
        return actor.isAlive() && !actor.isRemoved() && !actor.inCoach() && actor.level() == world
                && world.getEntity(actor.getUUID()) == actor && actor.distanceToSqr(player) <= 56 * 56;
    }

    private boolean valid() {
        return current(this) && player.serverLevel() == world && world.getEntity(player.getUUID()) == player
                && eligible(player) && available(eris) && available(ghislaine);
    }

    private boolean together() {
        return room.contains(origin, player) && room.contains(origin, eris) && room.contains(origin, ghislaine)
                && player.distanceToSqr(eris) <= 64 && player.distanceToSqr(ghislaine) <= 64
                && player.hasLineOfSight(eris) && player.hasLineOfSight(ghislaine);
    }

    void welcome(RoaActor speaker) {
        if (course == MAGIC && Arrays.stream(SpellCatalog.values()).noneMatch(spell -> spell.knows(player))) {
            NpcDialogues.say(player, speaker, text("learn_magic"));
            stop(this);
            return;
        }
        if (room == LessonRoom.STUDY && together()) {
            startClass(speaker);
        } else {
            var mark = room.mark(origin, speaker.isEris());
            tell(speaker, room == LessonRoom.COURT ? "meet_court" : "meet_study", mark.getX(), mark.getY(), mark.getZ());
        }
    }

    void remind(RoaActor actor) {
        if ((stage == Stage.GATHER || stage == Stage.QUESTION) && together() && room == LessonRoom.STUDY) {
            startClass(actor);
            return;
        }
        NpcDialogues.say(player, actor, text("continue"),
                choice("resume", () -> {}), choice("stop", () -> stop(this)));
    }

    void tick() {
        if (!valid()) { stop(this); return; }
        long now = world.getGameTime();
        if (now < since || now - started >= MEET_LIMIT + PRACTICE_LIMIT
                || stage == Stage.GATHER && now - started >= MEET_LIMIT
                || stage != Stage.GATHER && now - since >= PRACTICE_LIMIT) {
            tell(ghislaine, "timeout");
            stop(this);
            return;
        }
        if (stage == Stage.GATHER) {
            gather(now);
            return;
        }
        if (!together()) { interrupt(); return; }
        face(eris);
        face(ghislaine);
        if (room == LessonRoom.COURT && !woodenSword()) {
            if (!reminded) tell(ghislaine, "equip");
            reminded = true;
            start = player.position();
            return;
        }
        reminded = false;
        switch (stage) {
            case QUESTION -> {
                if (!NpcDialogues.reading(player)) stop(this);
            }
            case STEP, EVADE -> step(now);
            case RESPOND -> respond(now);
            default -> { }
        }
    }

    private void face(RoaActor actor) {
        actor.getNavigation().stop();
        actor.getLookControl().setLookAt(player, 35, 30);
    }

    private void gather(long now) {
        boolean first = guide(eris, erisWalk, now);
        boolean second = guide(ghislaine, teacherWalk, now);
        if (!first || !second || !together() || NpcDialogues.reading(player)) return;
        if (room == LessonRoom.STUDY) {
            if (NpcDialogues.validSpeaker(player, eris)) startClass(eris);
            else if (NpcDialogues.validSpeaker(player, ghislaine)) startClass(ghislaine);
            else if (!reminded) {
                tell(eris, "talk_here");
                reminded = true;
            }
            return;
        }
        if (!woodenSword()) {
            if (!reminded) tell(ghislaine, "equip");
            reminded = true;
            return;
        }
        reminded = false;
        if (course == FOOTWORK) {
            start = player.position();
            phase(Stage.STEP);
            ghislaine.setDemonstrating(true);
            tell(ghislaine, knowsArmStrike(player) ? "step_review" : "step");
        } else {
            phase(Stage.CONTACT);
            eris.setDemonstrating(true);
            tell(eris, "touch");
        }
    }

    private boolean guide(RoaActor actor, LessonWalk walk, long now) {
        var result = walk.tick(world, now);
        if (result == LessonWalk.Result.READY) {
            face(actor);
            return true;
        }
        if (result == LessonWalk.Result.RECOVERED)
            NpcDialogues.travelNotice(player, actor.getName(), text("arrived",
                    walk.target.getX(), walk.target.getY(), walk.target.getZ()));
        if (result == LessonWalk.Result.OCCUPIED) askForRoom(now);
        return false;
    }

    private void askForRoom(long now) {
        if (now < nextSpaceNotice) return;
        nextSpaceNotice = now + 120;
        tell(ghislaine, "room");
    }

    private void startClass(RoaActor actor) {
        if (!valid() || !together()) { stop(this); return; }
        face(eris);
        face(ghislaine);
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
            NpcDialogues.say(player, actor, text(reading ? "read_again" : "count_again"),
                    choice("retry", () -> startClass(actor)), choice("stop", () -> stop(this)));
        });
        NpcDialogues.say(player, actor, text(reading ? "read_question" : "count_question"),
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
            tell(eris, topic + "_eris");
        } else if (age >= 42 && !secondResponse) {
            secondResponse = true;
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

    private boolean woodenSword() {
        return player.getMainHandItem().is(ModContent.PRACTICE_WOODEN_SWORD.get());
    }

    void contact(RoaActor actor) {
        if (course != SPARRING || stage != Stage.CONTACT || actor != eris || !woodenSword()
                || !valid() || !together() || !NpcDialogues.validSpeaker(player, eris)
                || !player.onGround()) return;
        var now = world.getGameTime();
        if (!LessonRoom.clearLane(player, eris)) { askForRoom(now); return; }
        if (now - since < 8 || player.getAttackStrengthScale(.5F) < 1) return;
        player.resetAttackStrengthTicker();
        if (++hits == 2) {
            finish(eris);
            return;
        }
        eris.swing(InteractionHand.MAIN_HAND);
        start = player.position();
        phase(Stage.EVADE);
        tell(eris, "evade");
    }

    private void step(long now) {
        if (!player.onGround() || now - since < 8) return;
        var actor = stage == Stage.STEP ? ghislaine : eris;
        if (!LessonRoom.clearLane(player, actor)) { askForRoom(now); return; }
        Vec3 facing = actor.position().subtract(start).multiply(1, 0, 1).normalize();
        if (facing.lengthSqr() < .01) {
            start = player.position();
            return;
        }
        Vec3 moved = player.position().subtract(start);
        if (stage == Stage.STEP) {
            Vec3 toTeacher = actor.position().subtract(player.position()).multiply(1, 0, 1).normalize();
            if (Math.abs(moved.x * facing.z - moved.z * facing.x) >= 1.0
                    && player.isShiftKeyDown() && player.getLookAngle().dot(toTeacher) > .5) finish(ghislaine);
        } else if (moved.dot(facing) <= -1) {
            phase(Stage.CONTACT);
            tell(eris, "again");
        }
    }

    private void finish(RoaActor speaker) {
        if (!valid() || !together()) { stop(this); return; }
        boolean review = (RoaStory.lessons(player) & course) != 0;
        if (!review && !credit.test(course)) { stop(this); return; }
        tell(speaker, review ? "reviewed" : "done");
        stop(this);
    }

    void interrupt() {
        tell(ghislaine, "interrupted");
        stop(this);
    }

    void release() {
        for (var actor : List.of(eris, ghislaine)) {
            if (!actor.isRemoved() && actor.level() == world) {
                actor.getNavigation().stop();
                actor.setDemonstrating(false);
            }
        }
    }
}
