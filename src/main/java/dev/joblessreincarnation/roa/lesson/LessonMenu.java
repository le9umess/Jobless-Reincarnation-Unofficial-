package dev.joblessreincarnation.roa.lesson;

import static dev.joblessreincarnation.roa.lesson.RoaLessons.*;

import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.roa.RoaProgress;
import dev.joblessreincarnation.roa.RoaStory;
import dev.joblessreincarnation.roa.RoaStudy;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

/** A menu is only a view. Revalidate both the live speaker and the original receipts on every choice. */
final class LessonMenu {
    private final ServerPlayer player;
    private final RoaActor speaker;
    private final RoaProgress history;
    private final RoaStudy study;
    private final int basic;
    private final int advanced;
    private final @Nullable Option invitation;

    LessonMenu(ServerPlayer player, RoaActor speaker, @Nullable Option invitation) {
        this.player = player;
        this.speaker = speaker;
        history = RoaStory.read(player);
        study = RoaStudy.read(player);
        basic = history.courses() & RoaStudy.COURSES;
        advanced = study.advancedCourses();
        this.invitation = invitation;
    }

    private boolean available() {
        if (!NpcDialogues.validSpeaker(player, speaker) || !eligible(player) || speaker.inCoach()
                || RoaStory.world(player.serverLevel()) == null) return false;
        if (busy(speaker)) {
            NpcDialogues.say(player, speaker, text("busy"));
            return false;
        }
        return history.equals(RoaStory.read(player)) && study.equals(RoaStudy.read(player));
    }

    static Component venueLabel(String key, int mask, int basic, int advanced) {
        if ((basic & RoaStudy.COURSES) == RoaStudy.COURSES)
            return text(key + "_adv", Integer.bitCount(mask & advanced));
        int ready = Integer.bitCount(mask & basic & ~advanced);
        return ready == 0 ? text(key) : text(key + "_ready", ready);
    }

    void top() {
        if (!available()) return;
        if (!study.usable(history)) {
            NpcDialogues.say(player, speaker, Component.translatable("message.jobless_reincarnation.roa_study.corrupt"));
            return;
        }
        var slots = new ArrayList<Option>(4);
        if (invitation != null) slots.add(new Option(invitation.label(), () -> {
            if (available()) invitation.select().run();
        }));
        slots.add(new Option(venueLabel("venue_study", READING | ARITHMETIC | MAGIC, basic, advanced),
                () -> subjects(false)));
        slots.add(new Option(venueLabel("venue_court", FOOTWORK | SPARRING, basic, advanced),
                () -> subjects(true)));
        slots.add(choice("leave", () -> {}));
        var greeting = text(speaker.isEris() ? "eris" : "ghislaine");
        NpcDialogues.show(player, speaker, List.of(greeting,
                text("progress_header", Integer.bitCount(basic), Integer.bitCount(advanced))),
                slots.toArray(Option[]::new));
    }

    private void subjects(boolean court) {
        if (!available()) return;
        var back = choice("choose_back", this::top);
        if (court) NpcDialogues.say(player, speaker, text("court.intro"),
                subject(FOOTWORK, "footwork"), subject(SPARRING, "sparring"), back);
        else NpcDialogues.say(player, speaker, text("study_intro"), subject(READING, "reading"),
                subject(ARITHMETIC, "arithmetic"), subject(MAGIC, "magic"), back);
    }

    private Option subject(int bit, String name) {
        Component label = text(name);
        if ((basic & bit) == 0) return new Option(label, () -> begin(bit, false));
        boolean review = (advanced & bit) != 0;
        return new Option(text(review ? "review_badge" : "ready_badge", label), () -> {
            if (!available()) return;
            NpcDialogues.say(player, speaker, text(review ? "subject_review_prompt" : "subject_prompt"),
                    choice(review ? "choose_review_advanced" : "choose_advanced", () -> begin(bit, true)),
                    choice("choose_review_basic", () -> begin(bit, false)),
                    choice("choose_back", () -> subjects(bit == FOOTWORK || bit == SPARRING)));
        });
    }

    private void begin(int bit, boolean higher) {
        if (!available()) return;
        var city = RoaStory.world(player.serverLevel());
        if (city == null) return;
        boolean review = ((higher ? advanced : basic) & bit) != 0;
        start(player, speaker, city.landmarks().at("city_origin"), bit,
                earned -> earned == bit && history.equals(RoaStory.read(player)) && study.equals(RoaStudy.read(player))
                        && (higher ? RoaStory.completeAdvanced(player, earned) : RoaStory.complete(player, earned)),
                higher, review, study.afterJump());
    }
}
