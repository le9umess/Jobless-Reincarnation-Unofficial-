package dev.joblessreincarnation.magic;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AquaHeartiaGameTests {
    private static final SpellCatalog WATER = SpellCatalog.WATER_BOLT;

    private static final class Caster extends FakePlayer {
        Caster(ServerLevel level) {
            super(level, new GameProfile(UUID.randomUUID(), "AquaCastTest"));
        }

        void hold(GameTestHelper test, int ticks) {
            getMainHandItem().getItem().use(level(), this, InteractionHand.MAIN_HAND);
            test.assertTrue(isUsingItem(), "The native main-hand use started");
            for (int i = 0; i < ticks; i++) updateUsingItem(getUseItem());
        }

        int mana() {
            return getData(ModAttachments.MANA).mana();
        }
    }

    private static Caster caster(GameTestHelper test, Item staff) {
        Caster caster = new Caster(test.getLevel());
        caster.setPos(test.absoluteVec(new Vec3(4, 2, 4)));
        caster.setXRot(-60);
        caster.setYRot(0);
        caster.getAbilities().instabuild = false;
        caster.setItemInHand(InteractionHand.MAIN_HAND, staff.getDefaultInstance());
        caster.getData(ModAttachments.KNOWLEDGE).learn(WATER.id());
        caster.getData(ModAttachments.CASTING).select(WATER.id());
        caster.setData(ModAttachments.MANA, ManaData.full(100));
        return caster;
    }

    @GameTest(template = "empty", batch = "aquaHeartia")
    public static void bothWandsAskTheTutorAboutTheSelectedSpellWithoutCasting(GameTestHelper test) {
        for (var item : java.util.List.of(ModContent.TRAINING_STAFF.get(), ModContent.AQUA_HEARTIA.get())) {
            Caster student = caster(test, item);
            student.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.FIRE_BALL.id());
            test.assertTrue(SpellCasting.select(student, SpellCatalog.FIRE_BALL.id()),
                    "A returning student can select fire");
            var before = student.getData(ModAttachments.CASTING).revision();
            test.assertTrue(dev.joblessreincarnation.npc.TutorLessons.asksAboutCourse(student)
                    && dev.joblessreincarnation.npc.TutorLessons.lesson(student) == SpellCatalog.FIRE_BALL
                    && dev.joblessreincarnation.npc.FireTutorGuidance.isFireLesson(student),
                    "Selected fire must not fall back to water on the long wand");
            test.assertValueEqual(dev.joblessreincarnation.npc.TutorLessons.message(student),
                    dev.joblessreincarnation.npc.FireTutorGuidance.message(
                            dev.joblessreincarnation.npc.FireTutorGuidance.snapshot(student)), "Actual fire guidance");
            test.assertTrue(student.getData(ModAttachments.CASTING).revision() == before
                    && student.mana() == 100 && SpellCatalog.FIRE_BALL.practiceCount(student) == 0,
                    "A consultation does not cast a spell or reset the spell bar");
            student.setItemInHand(InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
            test.assertFalse(dev.joblessreincarnation.npc.TutorLessons.asksAboutCourse(student),
                    "Stored selection never substitutes for a hand-held course item");
        }
        test.succeed();
    }

    @GameTest(template = "empty", batch = "aquaHeartia")
    public static void normalWaterReleaseMovesOnlyTheFirstValidTick(GameTestHelper test) {
        Caster training = caster(test, ModContent.TRAINING_STAFF.get());
        Caster aqua = caster(test, ModContent.AQUA_HEARTIA.get());
        int original = WATER.chantTicks(training);
        int earliest = Math.max(1, original - 1);
        test.assertTrue(aqua.getMainHandItem().is(ModContent.AQUA_HEARTIA.get())
                && !aqua.getMainHandItem().is(ModContent.TRAINING_STAFF.get()),
                "The registered wand cannot match a training staff hand-in");

        training.hold(test, original - 1);
        training.releaseUsingItem();
        aqua.hold(test, earliest - 1);
        aqua.releaseUsingItem();
        test.assertTrue(training.mana() == 100 && aqua.mana() == 100
                && WATER.practiceCount(training) == 0 && WATER.practiceCount(aqua) == 0,
                "Releasing below either boundary is free");

        training.hold(test, original);
        training.releaseUsingItem();
        aqua.hold(test, earliest);
        aqua.releaseUsingItem();
        test.assertTrue(WATER.charge(aqua, earliest) == 0 && aqua.mana() == 100 - WATER.manaCost(0)
                && aqua.mana() == training.mana()
                && WATER.practiceCount(training) == 1 && WATER.practiceCount(aqua) == 1,
                "Both ready releases retain the same unshaped price and one ordinary practice credit");
        test.assertValueEqual(aqua.getData(ModAttachments.MANA).cooldown(),
                training.getData(ModAttachments.MANA).cooldown(), "The wand does not shorten the cooldown");
        for (var user : java.util.List.of(training, aqua)) {
            var timers = user.getCooldowns();
            test.assertTrue(timers.isOnCooldown(ModContent.AQUA_HEARTIA.get())
                            && timers.getCooldownPercent(ModContent.AQUA_HEARTIA.get(), 0.5f)
                            == timers.getCooldownPercent(ModContent.TRAINING_STAFF.get(), 0.5f),
                    "Both hotbar slots show the same remaining time whichever wand was used");
        }
        aqua.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
        aqua.setData(ModAttachments.MANA, ManaData.full(100));
        test.assertFalse(SpellCasting.canBegin(aqua), "The shared wand cooldown survives a swap");
        test.succeed();
    }

    @GameTest(template = "empty", batch = "aquaHeartia")
    public static void selectionAndCancellationKeepTheExistingCastLock(GameTestHelper test) {
        var aqua = ModContent.AQUA_HEARTIA.get();
        var caster = caster(test, aqua);
        var book = caster.getData(ModAttachments.KNOWLEDGE);
        book.learn(SpellCatalog.FIRE_BALL.id());
        var data = caster.getData(ModAttachments.CASTING);
        test.assertTrue(SpellCasting.select(caster, SpellCatalog.FIRE_BALL.id())
                && SpellCasting.moveSlot(caster, WATER.id(), 3, data.revision())
                && SpellCasting.recall(caster, 3, WATER.id(), data.revision())
                && SpellCasting.cycle(caster)
                && SpellCatalog.selected(caster) == SpellCatalog.FIRE_BALL,
                "Journal and recall share the player's assigned spells on the new staff");

        caster.hold(test, SpellCatalog.FIRE_BALL.chantTicks(caster));
        SpellCasting.openJournal(caster);
        test.assertTrue(!caster.isUsingItem() && SpellCatalog.active(caster) == null && caster.mana() == 100,
                "Opening the journal cancels a ready cast without paying");

        test.assertTrue(SpellCasting.select(caster, WATER.id()), "Water can be selected for the stack lock check");
        caster.hold(test, WATER.chantTicks(caster));
        caster.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
        caster.releaseUsingItem();
        test.assertTrue(caster.mana() == 100 && WATER.practiceCount(caster) == 0,
                "Changing wands cannot release the cast started by the previous stack");
        test.succeed();
    }

    @GameTest(template = "empty", batch = "aquaHeartia")
    public static void overdraftAndOutdoorStormKeepTheirOriginalGates(GameTestHelper test) {
        Caster caster = caster(test, ModContent.AQUA_HEARTIA.get());
        caster.setData(ModAttachments.MANA, new ManaData(0, 100, 0, 0));
        int confirm = ManaDepletion.confirmTicks(caster, WATER);
        caster.hold(test, confirm - 1);
        caster.releaseUsingItem();
        test.assertFalse(ManaDepletion.isDepleted(caster), "The wand does not shorten overdraft confirmation");
        caster.hold(test, confirm);
        caster.releaseUsingItem();
        test.assertTrue(ManaDepletion.isDepleted(caster)
                && caster.getData(ModAttachments.MANA).overcastLocked() && WATER.practiceCount(caster) == 0,
                "Confirmed overdraft uses the original debt and no ordinary practice");

        SpellCatalog storm = SpellCatalog.CUMULONIMBUS;
        caster.getData(ModAttachments.KNOWLEDGE).learn(storm.id());
        test.assertFalse(SpellCasting.select(caster, storm.id()), "The birthday staff grants no graduation qualification");
        test.assertValueEqual(SpellCasting.chantTicks(caster, storm, caster.getMainHandItem(), false),
                FieldStorm.CHANT_TICKS, "The outdoor storm's chant is unchanged");
        test.succeed();
    }

    private AquaHeartiaGameTests() {}
}
