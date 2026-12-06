package dev.joblessreincarnation.training;

import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.npc.FamilyResidentEntity;
import dev.joblessreincarnation.npc.NpcAnimations;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.encounter.PaulDuel;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Routed only after the existing family interaction has validated a real main-hand query. */
public final class SwordLessonGuidance {
    private static final String PREFIX = "message.jobless_reincarnation.sword_lesson.";

    private static final String PAUL = "dialogue.jobless_reincarnation.paul.";

    public static boolean reply(ServerPlayer player, FamilyResidentEntity resident) {
        if (resident.member() != FamilyResidentEntity.Member.PAUL) return false;
        if (player.getMainHandItem().is(Items.PAPER) && !player.isFakePlayer() && player.hasData(ModAttachments.SWORD_TRAINING)
                && player.getData(ModAttachments.SWORD_TRAINING).recognized()) {
            offerFirstNote(player,resident);
            return true;
        }
        if (!player.getMainHandItem().is(ModContent.PRACTICE_WOODEN_SWORD.get())) return false;
        if (player.isFakePlayer()) return true;
        var progress = player.getData(ModAttachments.SWORD_TRAINING);
        var phase = progress.phase();
        String dialogue = switch (phase) {
            case NOT_STARTED -> { progress.start(); yield "start"; }
            case PRACTICING -> "practicing";
            case READY -> {
                if (progress.recognize()) StoryAdvancements.onSwordLessonRecognized(player);
                yield "ready";
            }
            case DONE -> "done";
        };
        var first = Component.translatable(PREFIX + "dialogue." + dialogue);
        var pages = phase == SwordTrainingProgress.Phase.DONE ? List.<Component>of(first)
                : List.<Component>of(first, Component.translatable(PREFIX + "dialogue." + dialogue + "_2"));
        NpcDialogues.show(player, resident, pages, option("practice", () -> {
            if (!stillStudying(player,resident)) return;
            var current = player.getData(ModAttachments.SWORD_TRAINING);
            Component rule;
            if (current.recognized()) {
                String key = current.auraAwakened() ? "done" : current.auraDrill() ? "aura_combat" : "aura_start";
                rule = Component.translatable(PAUL + "practice." + key);
            } else if (phase == SwordTrainingProgress.Phase.NOT_STARTED && current.hits() == 0) {
                rule = Component.translatable(PAUL + "practice.start", SwordTrainingProgress.GOAL);
            } else {
                rule = Component.translatable(PAUL + "practice.practicing", current.hits(), SwordTrainingProgress.GOAL);
            }
            NpcDialogues.show(player, resident, current.recognized() && !current.firstNoteCopied()
                    ? List.of(rule, Component.translatable(PAUL + "practice.paper_hint")) : List.of(rule));
        }), option("progress", () -> {
            if (!stillStudying(player,resident)) return;
            var current = player.getData(ModAttachments.SWORD_TRAINING);
            NpcDialogues.say(player, resident, Component.translatable(PAUL + "progress", current.hits(),
                    SwordTrainingProgress.GOAL, yesNo(current.recognized()), yesNo(current.auraAwakened())));
        }), option("done", () -> {}));
        NpcAnimations.playSwordDemo(resident);
        return true;
    }

    private static boolean stillStudying(ServerPlayer player, FamilyResidentEntity paul) {
        return !PaulDuel.occupied(paul) && player.getMainHandItem().is(ModContent.PRACTICE_WOODEN_SWORD.get());
    }
    private static Component yesNo(boolean value) {
        return Component.translatable("screen.jobless_reincarnation.journal.courses." + (value ? "yes" : "no"));
    }
    private static Option option(String key, Runnable action) {
        return new Option(Component.translatable(PAUL + "choice." + key), action);
    }
    private static void offerFirstNote(ServerPlayer player, FamilyResidentEntity paul) {
        if (player.getData(ModAttachments.SWORD_TRAINING).firstNoteCopied()) {
            NpcDialogues.say(player, paul, Component.translatable(PAUL + "notebook.already"));
            return;
        }
        var choices = new ArrayList<Option>();
        for (var form : SchoolForm.FIRST_LESSONS)
            choices.add(new Option(form.note().getDescription(), () -> copyFirstNote(player,paul,form)));
        choices.add(option("notebook_later", () -> {}));
        NpcDialogues.say(player, paul, Component.translatable(PAUL + "notebook.ask"), choices.toArray(Option[]::new));
    }
    private static void copyFirstNote(ServerPlayer player, FamilyResidentEntity paul, SchoolForm form) {
        var progress = player.getData(ModAttachments.SWORD_TRAINING);
        if (!progress.recognized() || progress.firstNoteCopied() || !player.getMainHandItem().is(Items.PAPER)
                || PaulDuel.occupied(paul)) return;
        ItemStack note = new ItemStack(form.note());
        ItemStack paper = player.getMainHandItem();
        if (paper.getCount() == 1 && !player.getAbilities().instabuild) {
            player.setItemInHand(InteractionHand.MAIN_HAND, note);
        } else {
            if (player.getInventory().getFreeSlot() < 0 || !player.addItem(note)) {
                player.sendSystemMessage(Component.translatable("message.jobless_reincarnation.school.need_space"));
                return;
            }
            if (!player.getAbilities().instabuild) paper.shrink(1);
        }
        progress.copiedFirstNote();
        player.sendSystemMessage(Component.translatable("message.jobless_reincarnation.school.copied", form.note().getDescription()));
    }

    private SwordLessonGuidance() {}
}
