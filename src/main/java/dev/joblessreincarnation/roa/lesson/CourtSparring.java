package dev.joblessreincarnation.roa.lesson;

import static dev.joblessreincarnation.roa.lesson.RoaLessons.*;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.BossBarPayload;
import dev.joblessreincarnation.network.RemoveBossBarPayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.roa.RoaActor;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** A personal, non-damaging exercise. Only the lesson's existing final response can grant credit. */
final class CourtSparring {
    private enum Phase { OFFER, CONFIRM, REFEREE, APPROACH, CUE, RECOVER, BACK, FINISHED }
    private static final int FULL = 10, HALF = FULL / 2;
    private static final int CUE_TICKS = 15, RECOVER_TICKS = 9, BACK_TICKS = 15;
    private final Lesson lesson;
    private final AdvancedLesson advanced;
    private final ServerPlayer player;
    private final RoaActor eris, teacher;
    private final Vec3 centre;
    private final UUID erisBar = UUID.randomUUID(), playerBar = UUID.randomUUID();
    private final BooleanSupplier confirmation;
    private Phase phase = Phase.OFFER;
    private int learner = FULL, partner = FULL, ticks;
    private long lastTick = Long.MIN_VALUE, lastContact = Long.MIN_VALUE;
    private Vec3 retreat;
    private boolean visible;
    private int stalled;

    CourtSparring(Lesson lesson, BlockPos city, AdvancedLesson advanced) {
        this.lesson = lesson;
        this.advanced = advanced;
        player = lesson.player;
        eris = lesson.eris;
        teacher = lesson.ghislaine;
        centre = Vec3.atBottomCenterOf(lesson.camp == null ? city.offset(95, 4, 55) : city);
        confirmation = () -> phase == Phase.CONFIRM && lesson.ready() && lesson.woodenSword();
    }

    boolean learnerWon() { return partner == HALF; }

    private void offer(long now) {
        if (!NpcDialogues.validSpeaker(player, eris)) {
            lesson.hint(now, "", advanced.key("approach"));
            return;
        }
        lesson.clearHint();
        phase = Phase.CONFIRM;
        NpcDialogues.scene(player, eris, confirmation, List.of(text(advanced.opening())),
                choice(advanced.key("accept"), () -> {
                    if (!confirmation.getAsBoolean() || !NpcDialogues.validSpeaker(player, eris)) return;
                    enter(Phase.REFEREE);
                    eris.setDemonstrating(true);
                }), choice("stop", () -> stop(lesson)));
    }

    void tick(long now) {
        if (lastTick == now || phase == Phase.FINISHED) return;
        lastTick = now;
        if (phase == Phase.CONFIRM) {
            if (!NpcDialogues.readingScene(player, confirmation)) stop(lesson);
            return;
        }
        if (!lesson.ready()) { stop(lesson); return; }
        if (NpcDialogues.reading(player)) {
            lesson.clearHint();
            return;
        }
        if (!lesson.woodenSword()) {
            lesson.needSword(lesson.stepPartner(), now);
            if (phase == Phase.CUE) enter(Phase.APPROACH);
            return;
        }
        if (teacher != null) face(teacher, player.position().lerp(eris.position(), .5));
        face(eris, player.position());
        if (phase == Phase.OFFER) { offer(now); return; }
        if (phase == Phase.REFEREE) {
            // At the estate, wait for the referee to step aside. Camp has no referee.
            Vec3 mark = centre.add(-4, 0, 0);
            if (teacher != null && !move(teacher, mark, .11, now)) return;
            if (!LessonRoom.clearLane(player, eris)) { lesson.askForRoom(now); return; }
            lesson.clearHint();
            enter(Phase.APPROACH);
            showMeters();
            return;
        }
        if (!LessonRoom.clearLane(player, eris)) {
            lesson.askForRoom(now);
            if (phase == Phase.CUE) enter(Phase.APPROACH);
            return;
        }

        var delta = player.position().subtract(eris.position()).multiply(1, 0, 1);
        double distance = delta.horizontalDistance();
        // A blocked approach keeps its own prompt until move() actually succeeds.
        if (phase != Phase.APPROACH || distance <= 1.8) lesson.clearPreparation();
        ticks++;
        switch (phase) {
            case APPROACH -> {
                if (distance <= 1.8 && ticks >= 9) {
                    enter(Phase.CUE);
                    lesson.hint(now, "", advanced.key("cue"));
                } else if (distance > 1.8) {
                    Vec3 goal = eris.position().add(delta.normalize().scale(distance - 1.55));
                    move(eris, goal, .118, now);
                }
            }
            case CUE -> {
                if (ticks < CUE_TICKS) return;
                lesson.clearHint();
                eris.swing(InteractionHand.MAIN_HAND);
                enter(Phase.RECOVER);
            }
            case RECOVER -> {
                if (ticks == 4 && distance <= 2.30 && Math.abs(eris.getY() - player.getY()) < 1.2
                        && eris.hasLineOfSight(player)) {
                    score(false);
                    if (phase == Phase.FINISHED) return;
                }
                if (ticks >= RECOVER_TICKS) {
                    retreat = eris.position().subtract(delta.normalize().scale(1.2));
                    enter(Phase.BACK);
                }
            }
            case BACK -> {
                // A blocked retreat is optional. Do not get stuck trying to back into the wall.
                if (ticks >= BACK_TICKS || retreat.distanceToSqr(centre) > 16
                        || CourtDemonstration.move(eris, retreat, .105)) enter(Phase.APPROACH);
            }
            default -> { }
        }
    }

    private boolean move(RoaActor actor, Vec3 target, double speed, long now) {
        var before = actor.position();
        boolean arrived = CourtDemonstration.move(actor, target, speed);
        if (arrived || !actor.position().equals(before)) {
            stalled = 0;
            lesson.clearHint();
        } else if (++stalled >= 12) lesson.askForRoom(now);
        return arrived;
    }

    private void enter(Phase next) {
        phase = next;
        ticks = 0;
    }

    private static void face(RoaActor actor, Vec3 towards) {
        var d = towards.subtract(actor.position());
        float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        actor.setYRot(Mth.approachDegrees(actor.getYRot(), yaw, 24));
        actor.setYBodyRot(actor.getYRot());
        actor.getLookControl().setLookAt(towards.x, towards.y + 1.2, towards.z, 35, 30);
    }

    void contact() {
        long now = lesson.world.getGameTime();
        if (!visible || phase == Phase.FINISHED || !lesson.ready() || !lesson.woodenSword()
                || !player.onGround() || player.getAttackStrengthScale(.5F) < 1 || NpcDialogues.reading(player)
                || !NpcDialogues.validSpeaker(player, eris) || !LessonRoom.clearLane(player, eris)
                || lastContact != Long.MIN_VALUE && now - lastContact < 8) return;
        lastContact = now;
        player.resetAttackStrengthTicker();
        score(true);
    }

    private void score(boolean byLearner) {
        if (byLearner) partner--;
        else learner--;
        player.playNotifySound(SoundEvents.NOTE_BLOCK_HARP.value(), SoundSource.PLAYERS,
                .48F, byLearner ? 1.35F : .75F);
        showMeters();
        if (learner == HALF || partner == HALF) {
            enter(Phase.FINISHED);
            eris.setDemonstrating(false);
            advanced.respond();
        }
    }

    private void showMeters() {
        visible = true;
        meter(erisBar, "partner", "eris", partner, 0xCC5344);
        meter(playerBar, "learner", "common", learner, 0x419EAD);
    }

    private void meter(UUID id, String name, String emblem, int score, int colour) {
        var icon = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "dialogue/emblem_" + emblem);
        var title = text(advanced.key(name)).copy().append("  " + score * 10 + "%");
        PacketDistributor.sendToPlayer(player, new BossBarPayload(id, lesson.world.dimension().location(), centre,
                true, title, Component.empty(), icon, 1, 0, (float) score / FULL, new int[]{colour},
                false, false, 1, 0, 0, null, 0, 0, 0));
    }

    void release() {
        enter(Phase.FINISHED);
        if (!visible) return;
        visible = false;
        if (player.hasDisconnected()) return;
        PacketDistributor.sendToPlayer(player, new RemoveBossBarPayload(erisBar));
        PacketDistributor.sendToPlayer(player, new RemoveBossBarPayload(playerBar));
    }
}
