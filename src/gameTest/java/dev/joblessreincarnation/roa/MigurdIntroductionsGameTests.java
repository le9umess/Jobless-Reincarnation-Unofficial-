package dev.joblessreincarnation.roa;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.GraduationExamData;
import dev.joblessreincarnation.npc.IcicleCourse;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Introduction;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdIntroductionsGameTests {
    private static final List<Introduction> ALL = List.of(Introduction.AMULET, Introduction.TEACHER, Introduction.GUARANTOR);
    private static final List<Introduction> TAUGHT = List.of(Introduction.TEACHER, Introduction.GUARANTOR);
    private static final List<Introduction> OTHER = List.of(Introduction.GUARANTOR);

    @GameTest(template = "empty", batch = "migurdIntroductions")
    public static void anAmuletOrSpellBookCannotMakeSomeoneAStudent(GameTestHelper h) {
        var p = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "Visitor"));
        p.setItemInHand(InteractionHand.MAIN_HAND, ModContent.WATER_TOME.get().getDefaultInstance());
        p.setItemInHand(InteractionHand.OFF_HAND, ModContent.MIGURD_AMULET.get().getDefaultInstance());
        h.assertValueEqual(MigurdIntroductions.available(p), OTHER, "A borrowed amulet is no evidence of graduation");
        h.assertFalse(p.hasData(ModAttachments.ICICLE_COURSE), "Offering answers does not start a lesson");
        h.assertFalse(MigurdIntroductions.allowed(p, Introduction.NONE), "No empty answer");
        h.assertFalse(MigurdIntroductions.allowed(p, null), "No missing answer");
        for (int stage = 1; stage <= 4; stage++) {
            p.setData(ModAttachments.ICICLE_COURSE, new IcicleCourse(stage, stage == 1 ? 0 : 6));
            h.assertValueEqual(MigurdIntroductions.available(p), TAUGHT, "Personal ice demonstration, stage " + stage);
            for (var answer : Introduction.values())
                h.assertTrue(MigurdProgress.canIntroduce(p, answer) == TAUGHT.contains(answer), "Confirmation: " + answer);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdIntroductions")
    public static void aGraduateMustStillHaveTheAmuletWhenAnswering(GameTestHelper h) {
        var p = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "Graduate"));
        var other = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "Other"));
        var charm = ModContent.MIGURD_AMULET.get().getDefaultInstance();
        var shown = calendar(h, p.getUUID(), null);
        var passed = calendar(h, p.getUUID(), "CLAIMED");
        h.assertValueEqual(MigurdIntroductions.available(p, shown), TAUGHT, "Witnessed examination without graduation");
        h.assertValueEqual(MigurdIntroductions.available(p, calendar(h, p.getUUID(), "PENDING")), TAUGHT,
                "A pending gift proves graduation but supplies no amulet");
        h.assertValueEqual(MigurdIntroductions.available(p, passed), TAUGHT, "No item after a successful claim");
        p.getInventory().setItem(30, charm);
        h.assertValueEqual(MigurdIntroductions.available(p, shown), TAUGHT, "A demonstration is not a pass");
        h.assertValueEqual(MigurdIntroductions.available(p, passed), ALL, "Amulet in backpack");
        h.assertTrue(p.getInventory().getItem(30) == charm && charm.getCount() == 1, "Showing never takes the charm");
        p.getInventory().setItem(30, ItemStack.EMPTY);
        other.setItemInHand(InteractionHand.MAIN_HAND, charm);
        h.assertValueEqual(MigurdIntroductions.available(p, passed), TAUGHT, "No stale answer after handing it away");
        h.assertValueEqual(MigurdIntroductions.available(other, passed), OTHER, "The graduation is not transferred");
        other.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        p.getEnderChestInventory().setItem(0, charm);
        h.assertValueEqual(MigurdIntroductions.available(p, passed), TAUGHT, "Remote storage is not carried");
        p.getEnderChestInventory().setItem(0, ItemStack.EMPTY);
        p.setItemInHand(InteractionHand.OFF_HAND, charm);
        h.assertValueEqual(MigurdIntroductions.available(p, passed), ALL, "Offhand counts");
        p.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        p.setItemInHand(InteractionHand.MAIN_HAND, charm);
        h.assertValueEqual(MigurdIntroductions.available(p, passed), ALL, "Hotbar counts");
        h.assertFalse(passed.isDirty(), "No changes to the graduation calendar");
        h.succeed();
    }

    private static GraduationExamData calendar(GameTestHelper h, UUID graduate, String gift) {
        var record = new CompoundTag();
        record.putUUID("player", graduate);
        record.putString("stage", "MET");
        record.putLong("revision", 5L);
        record.putLong("day", 1L);
        record.putBoolean("demonstration_seen", true);
        if (gift != null) record.putString("graduation_gift", gift);
        var records = new ListTag();
        records.add(record);
        var tag = new CompoundTag();
        tag.putInt("format", 3);
        tag.put("players", records);
        var calendar = GraduationExamData.load(tag, h.getLevel().registryAccess());
        h.assertTrue(calendar.readable() && calendar.demonstrationSeen(graduate)
                && calendar.passed(graduate) == (gift != null), "A real, readable graduation record");
        return calendar;
    }
}
