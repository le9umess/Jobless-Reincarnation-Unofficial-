package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.magic.TrainingStaffItem;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.training.FireTrainingTrials;
import dev.joblessreincarnation.training.TrainingTrials;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/** Main-hand lesson selection is read-only and never normalizes the player's stored spell. */
public final class TutorLessons {
    /** Whether the main hand holds something that asks about a course: one of the tomes or either wand. */
    public static boolean asksAboutCourse(Player player) {
        ItemStack held = player.getMainHandItem();
        return held.is(ModContent.WATER_TOME.get()) || held.is(ModContent.WATER_SHIELD_TOME.get()) || held.is(ModContent.MIRE_TOME.get())
            || held.is(ModContent.STONE_CANNON_TOME.get()) || held.is(ModContent.FIRE_TOME.get()) || held.is(ModContent.EARTH_TOME.get())
            || held.is(ModContent.AIR_TOME.get()) || held.is(ModContent.HEALING_TOME.get()) || TrainingStaffItem.isWand(held);
    }

    public static SpellCatalog lesson(Player player) {
        ItemStack held = player.getMainHandItem();
        if (held.is(ModContent.WATER_TOME.get())) return SpellCatalog.WATER_BOLT;
        if (held.is(ModContent.WATER_SHIELD_TOME.get())) return SpellCatalog.WATER_SHIELD;
        if (held.is(ModContent.MIRE_TOME.get())) return SpellCatalog.MIRE;
        if (held.is(ModContent.STONE_CANNON_TOME.get())) return SpellCatalog.STONE_CANNON;
        if (held.is(ModContent.FIRE_TOME.get())) return SpellCatalog.FIRE_BALL;
        if (held.is(ModContent.EARTH_TOME.get())) return SpellCatalog.EARTH_WALL;
        if (held.is(ModContent.AIR_TOME.get())) return SpellCatalog.AIR_BURST;
        if (held.is(ModContent.HEALING_TOME.get())) return SpellCatalog.HEALING;
        if (TrainingStaffItem.isWand(held) && player.hasData(ModAttachments.CASTING)) {
            SpellCatalog selected = SpellCatalog.byId(player.getData(ModAttachments.CASTING).selectedSpell());
            if (selected != null) return selected;
        }
        return SpellCatalog.WATER_BOLT;
    }

    private static @Nullable SpellCatalog available(Player player) {
        SpellCatalog lesson = lesson(player);
        boolean holdingTome = player.getMainHandItem().getItem() == lesson.tomeItem();
        if (lesson.tomeItem() == null) return null;
        boolean active = holdingTome || switch (lesson) {
            case WATER_BOLT -> TutorGuidance.snapshot(player).stage() != TutorGuidance.Stage.COMPLETE;
            case FIRE_BALL -> FireTutorGuidance.snapshot(player).stage() != FireTutorGuidance.Stage.COMPLETE;
            default -> BasicTutorGuidance.snapshot(player, lesson).stage() != BasicTutorGuidance.Stage.ADEPT;
        };
        return active ? lesson : null;
    }

    private static Component idle(Player player) {
        if (player.getMainHandItem().is(ModContent.TRAINING_STAFF.get())
                && player instanceof ServerPlayer student && IcicleLesson.progress(student).stage() == 0) {
            return Component.translatable("message.jobless_reincarnation.icicle.lesson.start_hint");
        }
        return Component.translatable("message.jobless_reincarnation.tutor.idle_greeting");
    }

    public static Component message(Player player) {
        var spell = available(player);
        if (spell == null) return idle(player);
        return switch (spell) {
            case WATER_BOLT -> TutorGuidance.message(TutorGuidance.snapshot(player));
            case FIRE_BALL -> FireTutorGuidance.message(FireTutorGuidance.snapshot(player));
            default -> BasicTutorGuidance.message(BasicTutorGuidance.snapshot(player, spell));
        };
    }

    private record Pages(Component dialogue, Component practice, Component progress) {}

    static void consult(ServerPlayer p, RoxyTutorEntity tutor) {
        var spell = available(p);
        if (spell == null) NpcDialogues.say(p, tutor, idle(p));
        else show(p, tutor, spell, LessonPage.DIALOGUE);
    }

    private enum LessonPage { DIALOGUE, PRACTICE, PROGRESS }

    static void ice(ServerPlayer p, RoxyTutorEntity tutor) {
        show(p, tutor, SpellCatalog.ICICLE_FIELD, LessonPage.DIALOGUE);
    }

    private static void show(ServerPlayer p, RoxyTutorEntity tutor, SpellCatalog spell, LessonPage page) {
        if (page != LessonPage.DIALOGUE) {
            if (GraduationJourney.isVillageTutor(tutor) && GraduationExcursion.occupiesTeacher(p.serverLevel())) return;
            if (spell == SpellCatalog.ICICLE_FIELD ? !IcicleLesson.asks(p) : available(p) != spell) return;
        }
        Pages pages = pages(p, spell);
        Component line = switch (page) {
            case DIALOGUE -> pages.dialogue();
            case PRACTICE -> pages.practice();
            case PROGRESS -> pages.progress();
        };
        NpcDialogues.say(p, tutor, line,
                RoxyDialogues.option("practice", () -> show(p, tutor, spell, LessonPage.PRACTICE)),
                RoxyDialogues.option("progress", () -> show(p, tutor, spell, LessonPage.PROGRESS)),
                RoxyDialogues.dismiss("done"));
    }

    private static Pages pages(ServerPlayer p, SpellCatalog spell) {
        String progress = RoxyDialogues.PREFIX + "progress.";
        return switch (spell) {
            case WATER_BOLT -> {
                var s = TutorGuidance.snapshot(p);
                yield new Pages(TutorGuidance.dialogue(s), TutorGuidance.rule(s), Component.translatable(progress + "water",
                        Math.min(s.casts(), TrainingTrials.CAST_GOAL), TrainingTrials.CAST_GOAL,
                        Math.min(s.hits(), TrainingTrials.HIT_GOAL), TrainingTrials.HIT_GOAL,
                        Component.translatable("screen.jobless_reincarnation.journal.courses." + (s.charged() ? "yes" : "no"))));
            }
            case FIRE_BALL -> {
                var s = FireTutorGuidance.snapshot(p);
                yield new Pages(FireTutorGuidance.dialogue(s), FireTutorGuidance.rule(s), Component.translatable(progress + "fire",
                        Math.min(s.casts(), FireTrainingTrials.CAST_GOAL), FireTrainingTrials.CAST_GOAL,
                        Math.min(s.hits(), FireTrainingTrials.HIT_GOAL), FireTrainingTrials.HIT_GOAL));
            }
            case ICICLE_FIELD -> {
                var s = IcicleLesson.snapshot(p);
                String instruction = switch (s.stage()) {
                    case 0 -> "start_hint"; case 1 -> "freeze"; case 2 -> "combo"; case 3 -> "return"; default -> "done";
                };
                yield new Pages(Component.translatable(RoxyDialogues.PREFIX + "ice_check_in"), IcicleLesson.line(instruction),
                        Component.translatable(progress + "ice", s.primary(), s.primaryTarget(), s.secondary(), s.secondaryTarget()));
            }
            default -> {
                var s = BasicTutorGuidance.snapshot(p, spell);
                yield new Pages(BasicTutorGuidance.dialogue(s), BasicTutorGuidance.rule(s), BasicTutorGuidance.progress(s));
            }
        };
    }

    private TutorLessons() {}
}
