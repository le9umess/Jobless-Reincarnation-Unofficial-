package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Introduction;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Step;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdNewsGameTests {
    @GameTest(template = "graduation_road", skyAccess = true, batch = "migurdNews")
    public static void emptyHandAtTheOriginalVillageTutorOnly(GameTestHelper h) {
        try (var v = new ExcursionTestVillage(h)) {
            v.install();
            var p = v.player("NewsVisitor");
            var tutor = v.teacher;
            tutor.moveTo(Vec3.atBottomCenterOf(v.home.east(2)));
            h.assertTrue(MigurdNews.canListen(p, tutor), "Idle planned teacher inside Buena");
            h.assertFalse(MigurdNews.offer(p, tutor), "A test visitor without a real voyage cannot report");
            p.setItemInHand(InteractionHand.MAIN_HAND, ModContent.WATER_TOME.get().getDefaultInstance());
            h.assertFalse(MigurdNews.canListen(p, tutor), "A book still asks for guidance");
            p.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
            h.assertFalse(MigurdNews.canListen(p, tutor), "Changing to a staff prevents a stale answer");
            p.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            var doubleTutor = ModContent.ROXY_TUTOR.get().create(v.world);
            h.assertTrue(doubleTutor != null, "Tutor type is registered");
            doubleTutor.moveTo(Vec3.atBottomCenterOf(v.home.west(2)));
            try {
                h.assertTrue(v.world.addFreshEntity(doubleTutor) && NpcDialogues.validSpeaker(p, doubleTutor),
                        "Another live Roxy is in reach");
                h.assertFalse(MigurdNews.canListen(p, doubleTutor), "A duplicate cannot receive the private news");
            } finally {
                doubleTutor.discard();
            }
            p.moveTo(Vec3.atBottomCenterOf(v.home.south(7)));
            h.assertFalse(MigurdNews.canListen(p, tutor), "Moving out of reach invalidates the answer");
            p.moveTo(Vec3.atBottomCenterOf(v.home));
            h.assertTrue(MigurdNews.canListen(p, tutor), "No cooldown or receipt from the failed checks");
            var calendar = GraduationExamData.get(v.world);
            var id = p.getUUID();
            h.assertTrue(calendar.inviteOnce(id) && calendar.accept(id, calendar.entry(id).revision(), v.world.getDayTime()),
                    "Make a real appointment");
            var morning = calendar.entry(id).day() * 24000L + 100;
            v.world.setDayTime(morning);
            h.assertTrue(calendar.meet(id, morning, true), "The calendar now has a departure permit");
            h.assertFalse(MigurdNews.canListen(p, tutor), "A departure takes priority over news");
            h.assertTrue(calendar.observesDeparture(id, morning), "The read-only news check preserves the permit");
        }
        h.succeed();
    }

    @GameTest(template = "graduation_road", skyAccess = true, batch = "migurdNewsHands")
    public static void swordsPermitNewsWhileCourseItemsAndTheMeterKeepPriority(GameTestHelper h) {
        try (var v = new ExcursionTestVillage(h)) {
            v.install();
            var p = v.player("NewsHands");
            var tutor = v.teacher;
            tutor.moveTo(Vec3.atBottomCenterOf(v.home.east(2)));
            var off = ModContent.TRAINING_STAFF.get().getDefaultInstance();
            p.setItemInHand(InteractionHand.OFF_HAND, off);
            h.assertTrue(MigurdNews.canListen(p, tutor), "Offhand equipment does not select a course");
            for (var item : List.of(Items.IRON_SWORD, ModContent.ROWIN_CURVED_BLADE.get(),
                    ModContent.PRACTICE_WOODEN_SWORD.get(), Items.BREAD, Items.COBBLESTONE)) {
                var held = item.getDefaultInstance();
                var before = held.copy();
                p.setItemInHand(InteractionHand.MAIN_HAND, held);
                h.assertTrue(MigurdNews.canListen(p, tutor), "Ordinary held item permits news: " + item);
                h.assertFalse(MigurdNews.offer(p, tutor), "Holding an item cannot replace the traveller's receipt");
                h.assertTrue(p.getMainHandItem() == held && ItemStack.matches(before, held) && p.getOffhandItem() == off,
                        "News checks do not use, replace or damage equipment");
            }
            for (var spell : SpellCatalog.values()) {
                var book = spell.tomeItem();
                if (book == null) continue;
                p.setItemInHand(InteractionHand.MAIN_HAND, book.getDefaultInstance());
                h.assertFalse(MigurdNews.canListen(p, tutor), "Teaching takes precedence for " + spell);
            }
            var sword = ModContent.ROWIN_CURVED_BLADE.get().getDefaultInstance();
            for (var priority : List.of(ModContent.TRAINING_STAFF.get(), ModContent.AQUA_HEARTIA.get(),
                    ModContent.MANA_READER.get())) {
                p.setItemInHand(InteractionHand.MAIN_HAND, sword);
                h.assertTrue(MigurdNews.canListen(p, tutor), "Sword restores the ordinary conversation path");
                p.setItemInHand(InteractionHand.MAIN_HAND, priority.getDefaultInstance());
                h.assertFalse(MigurdNews.canListen(p, tutor), "A late swap preserves the item's own action: " + priority);
            }
            p.setItemInHand(InteractionHand.MAIN_HAND, sword);
            p.moveTo(Vec3.atBottomCenterOf(v.home.south(7)));
            h.assertFalse(MigurdNews.canListen(p, tutor), "Holding a sword never bypasses the original reach check");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdNewsRecords")
    public static void recognitionPersistsIndependentlyOfGraduationOrBladeDelivery(GameTestHelper h) {
        var pages = MigurdNews.replies();
        h.assertTrue(pages.size() == 3, "All three pages share one private turn");
        for (int i = 0; i < pages.size(); i++) {
            var key = "dialogue.jobless_reincarnation.roxy.migurd_reply_" + (i + 1);
            h.assertTrue(pages.get(i).getContents() instanceof TranslatableContents line && key.equals(line.getKey()),
                    "Ordered localized Roxy reply " + (i + 1));
        }
        var world = UUID.randomUUID();
        var batch = UUID.randomUUID();
        var player = UUID.randomUUID();
        var observer = new MigurdProgress(world, batch, UUID.randomUUID(), Step.TRAVEL,
                Introduction.GUARANTOR, true, 2L, false);
        for (var answer : new Introduction[]{Introduction.AMULET, Introduction.TEACHER}) {
            var pending = new MigurdProgress(world, batch, player, Step.TRAVEL, answer, false, 2L, false);
            var reported = new MigurdProgress(world, batch, player, Step.TRAVEL, answer, false, 2L, true);
            h.assertTrue(pending.canReport() && pending.canClaimBlade(), "A full inventory cannot block news");
            h.assertFalse(reported.canReport(), "The same traveller cannot report twice");
            h.assertTrue(reported.canClaimBlade(), "News never consumes the pending blade");
            h.assertFalse(observer.canReport(), "A companion on the guarantor path never gets the family reply");
        }
        h.succeed();
    }
}
