package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.ManaReaderItem;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import java.io.IOException;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MobSpawnType;

/** Private Buena follow-up. Only the saved introduction counts, even if the visitor later graduates. */
public final class MigurdNews {
    private MigurdNews() {}

    /** Called after the excursion and departure checks, before the ordinary lesson/appointment reply. */
    public static boolean offer(ServerPlayer p, RoxyTutorEntity tutor) {
        if (!eligible(p, tutor)) return false;
        MigurdProgress offered;
        try {
            offered = MigurdProgress.read(p);
            // read admits HOME and AT_CAMP. Physically reaching Buena while still on
            // an AT_CAMP pass must not offer a turn that cannot be committed.
            if (offered.step() != MigurdProgress.Step.TRAVEL || !offered.canReport()
                    || FirstFireProgress.visiting(p)) return false;
        } catch (IOException unavailable) {
            // OPEN can also have residents who have never travelled or reached the village.
            return false;
        }
        // Never poll the progress file from the per-tick dialogue validity check.
        NpcDialogues.say(p, tutor, Component.translatable("message.jobless_reincarnation.tutor.idle_greeting"),
                RoxyDialogues.option("tell_migurd_parents", () -> tell(p, tutor, offered)),
                RoxyDialogues.option("skip_migurd_parents", () -> {
                    if (eligible(p, tutor) && !GraduationExam.reply(p, tutor, null)) TutorLessons.consult(p, tutor);
                }));
        return true;
    }

    private static boolean eligible(ServerPlayer p, RoxyTutorEntity tutor) {
        return !p.isFakePlayer() && !VoyageService.hasTrip(p)
                && DemonWorlds.phase(p.serverLevel()) == DemonWorlds.Phase.OPEN
                && canListen(p, tutor);
    }

    static boolean canListen(ServerPlayer p, RoxyTutorEntity tutor) {
        // Follow the same main-hand priorities at both the offer and the reply, including a late item swap.
        if (TutorLessons.asksAboutCourse(p) || ManaReaderItem.inMainHand(p) || !tutor.validConversationPlayer(p)
                || tutor.getSpawnType() == MobSpawnType.SPAWN_EGG || tutor.getSpawnType() == MobSpawnType.DISPENSER
                || IcicleLesson.isDemonstrating(tutor) || GraduationExcursion.observeTeacherOccupied(p.serverLevel())
                || GraduationJourney.departing(tutor)) return false;
        var plan = GraduationJourney.villagePlan(p.serverLevel());
        if (plan == null || !GraduationJourney.plannedTutorId(plan).equals(tutor.getUUID())) return false;
        var bounds = plan.bounds();
        if (!bounds.isInside(tutor.blockPosition()) || !bounds.isInside(p.blockPosition())) return false;
        var calendar = GraduationExamData.existing(p.serverLevel());
        return calendar == null || (calendar.readable() && !calendar.teacherMissing()
                && !calendar.giftPending(p.getUUID())
                && !calendar.observesDeparture(p.getUUID(), p.serverLevel().getDayTime()));
    }

    private static void tell(ServerPlayer p, RoxyTutorEntity tutor, MigurdProgress offered) {
        if (!eligible(p, tutor)) return;
        try {
            // report validates the home pass and compares this exact checkpoint with the file.
            offered.report(p);
        } catch (IOException error) {
            JoblessReincarnation.LOGGER.warn("Could not record the Migurd news", error);
            p.sendSystemMessage(Component.translatable("message.jobless_reincarnation.voyage.record_invalid"));
            return;
        }
        NpcDialogues.show(p, tutor, replies());
    }

    static List<Component> replies() {
        return List.of(Component.translatable(RoxyDialogues.PREFIX + "migurd_reply_1"),
                Component.translatable(RoxyDialogues.PREFIX + "migurd_reply_2"),
                Component.translatable(RoxyDialogues.PREFIX + "migurd_reply_3"));
    }
}
