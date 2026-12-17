package dev.joblessreincarnation.roa.lesson;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.BossBarPayload;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.lesson.AdvancedLessonGameTests.Fixture;
import dev.joblessreincarnation.roa.lesson.AdvancedLessonGameTests.Tutor;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import yesman.epicfight.gameasset.Animations;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.entitypatch.player.ServerPlayerPatch;

import static dev.joblessreincarnation.roa.lesson.RoaLessons.SPARRING;
import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;

/** Exercise EF's real contact wrapper between the two NeoForge pre-tick priorities.
 * Client input, skill selection and animation geometry are separate live-client checks. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PracticeContactGameTests {
    private static final String PARTNER = "dialogue.jobless_reincarnation.roa.lesson.adv_sparring.partner";

    private static List<Float> scores(Tutor p) {
        return p.payloads.stream().filter(BossBarPayload.class::isInstance).map(BossBarPayload.class::cast)
                .filter(b -> DialogueChannelChecks.contains(b.name(), PARTNER)).map(BossBarPayload::progress).toList();
    }

    private static ServerPlayerPatch prepare(Tutor p) {
        for (int i = 0; i < 25; i++) p.doTick();
        p.setOnGround(true);
        var patch = EpicFightCapabilities.getServerPlayerPatch(p);
        patch.toEpicFightMode(false);
        return patch;
    }

    private static void collision(Fixture f, InteractionHand hand, int times, Runnable beforeReturn) {
        var p = f.owner;
        var patch = EpicFightCapabilities.getServerPlayerPatch(p);
        var scoresBefore = scores(p);
        int[] intercepted = {0};
        Consumer<AttackEntityEvent> observe = attack -> {
            if (attack.getEntity() != p || attack.getTarget() != f.eris) return;
            intercepted[0]++;
            f.h.assertTrue(patch.getEpicFightDamageSource() != null && !p.onGround()
                    && p.getAttackStrengthScale(.5F) == 1, "EF supplies temporary ground and cooldown values");
        };
        Consumer<EntityTickEvent.Pre> collide = event -> {
            if (event.getEntity() != p) return;
            for (int i = 0; i < times; i++)
                patch.attack(patch.getDamageSource(Animations.SWORD_AUTO1, hand), f.eris, hand);
            f.h.assertTrue(patch.getEpicFightDamageSource() == null && scores(p).equals(scoresBefore),
                    "The inner Player.attack cannot settle a practice hit");
            beforeReturn.run();
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, AttackEntityEvent.class, observe);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOW, EntityTickEvent.Pre.class, collide);
        try {
            p.serverLevel().tickNonPassenger(p);
        } finally {
            NeoForge.EVENT_BUS.unregister(collide);
            NeoForge.EVENT_BUS.unregister(observe);
        }
        f.h.assertValueEqual(intercepted[0], times, "Hit the actual EF and NeoForge call path");
    }

    @GameTest(template="empty", batch="roaEfContact", timeoutTicks=480)
    public static void temporaryGroundLossIsNotAJumpAndDoesNotPermitDoubleScoring(GameTestHelper h) {
        var f = new Fixture(h, SPARRING);
        var p = f.owner;
        p.equip();
        f.begin(p,false,false);
        h.onEachTick(() -> {
            if (p.offered("adv_sparring.accept")) { p.choose("adv_sparring.accept"); return; }
            if (scores(p).isEmpty()) return;
            float hp = f.eris.getHealth();
            var item = p.getMainHandItem().copy();
            prepare(p);
            collision(f, MAIN_HAND, 2, () -> {});
            h.assertTrue(p.onGround() && scores(p).equals(List.of(1F,.9F)), "Two contacts during one EF tick score once");
            h.assertTrue(p.getAttackStrengthScale(.5F) < 1 && f.eris.getHealth() == hp
                    && ItemStack.matches(item,p.getMainHandItem()) && f.guest.payloads.stream().noneMatch(BossBarPayload.class::isInstance),
                    "Cooldown paid, other players, real health and equipment untouched");
            RoaLessons.interruptWorld(p.serverLevel());
            h.assertTrue(p.credits.isEmpty(), "A single point is not an advanced receipt");
            f.done();
        });
    }

    @GameTest(template="empty", batch="roaEfReject", timeoutTicks=480)
    public static void cooldownAirOffhandAndInterruptionCannotBecomeContacts(GameTestHelper h) {
        var f = new Fixture(h, SPARRING);
        var p = f.owner;
        p.equip();
        f.begin(p,false,false);
        h.onEachTick(() -> {
            if (p.offered("adv_sparring.accept")) { p.choose("adv_sparring.accept"); return; }
            if (scores(p).isEmpty()) return;
            prepare(p);
            p.resetAttackStrengthTicker();
            collision(f, MAIN_HAND, 1, () -> {});
            h.assertTrue(scores(p).equals(List.of(1F)) && p.getAttackStrengthScale(.5F)<1,
                    "MAX_VALUE cannot bypass an unready attack or survive cancellation");
            prepare(p);
            p.moveTo(f.spot.add(0,.75,0));
            p.setOnGround(false);
            collision(f, MAIN_HAND, 1, () -> {});
            h.assertTrue(scores(p).equals(List.of(1F)), "A real jump is still rejected");
            p.stand(f.spot);
            p.setItemInHand(OFF_HAND, ModContent.PRACTICE_WOODEN_SWORD.get().getDefaultInstance());
            prepare(p);
            collision(f, OFF_HAND, 1, () -> {});
            h.assertTrue(scores(p).equals(List.of(1F)), "A matching second sword cannot impersonate the original main hand");
            p.setItemInHand(OFF_HAND, ItemStack.EMPTY);
            prepare(p);
            collision(f, MAIN_HAND, 1, () -> p.setItemInHand(MAIN_HAND, ItemStack.EMPTY));
            h.assertTrue(scores(p).equals(List.of(1F)), "Removing equipment before settlement retires the hit");
            p.equip();
            prepare(p);
            collision(f, MAIN_HAND, 1, () -> RoaLessons.interruptWorld(p.serverLevel()));
            h.assertTrue(scores(p).equals(List.of(1F)) && p.credits.isEmpty() && !RoaLessons.busy(f.eris),
                    "A stopped lesson cannot consume the old contact");
            f.done();
        });
    }

    @GameTest(template="empty", batch="roaEfBasic", timeoutTicks=510)
    public static void basicEvasionStillNeedsTwoSeparateContactsAcrossModes(GameTestHelper h) {
        var f = new Fixture(h, SPARRING);
        var p = f.owner;
        p.equip();
        RoaLessons.start(p,f.eris,f.origin,SPARRING,p.credits::add);
        long[] touch = {-1}, again = {-1};
        h.onEachTick(() -> {
            if (!p.saw("touch")) return;
            if (touch[0] < 0) touch[0] = h.getTick();
            if (h.getTick() - touch[0] == 12) {
                prepare(p);
                collision(f, MAIN_HAND, 1, () -> {});
                h.assertTrue(p.saw("evade") && p.credits.isEmpty(), "EF contact begins the dodge");
                p.stand(f.spot.add(0,0,1.15));
            }
            if (!p.saw("again")) return;
            if (again[0] < 0) again[0] = h.getTick();
            if (h.getTick() - again[0] < 10) return;
            prepare(p).toVanillaMode(false);
            p.setOnGround(false);
            p.attack(f.eris);
            h.assertTrue(!p.saw("reviewed") && RoaLessons.busy(f.eris), "Vanilla also requires real ground");
            p.tap(f.eris);
            h.assertTrue(p.saw("reviewed") && p.credits.isEmpty() && !RoaLessons.busy(f.eris),
                    "The original basic review finishes once without new credit");
            f.done();
        });
    }

    private PracticeContactGameTests() {}
}
