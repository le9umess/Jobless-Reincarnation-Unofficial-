package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.MountedTestPlayer;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.io.IOException;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real inventory and slots, isolated receipt writer. The journey store has its own storage tests. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdGiftsGameTests {
    private static final MigurdGifts.Gift BLADE = MigurdGifts.Gift.BLADE;
    private static final MigurdGifts.Gift MEAL = MigurdGifts.Gift.MEAL;
    private static final MigurdGifts.Receipt NEVER = () -> {
        throw new AssertionError("An unavailable handover tried to consume a receipt");
    };

    private static MountedTestPlayer guest(GameTestHelper h, int x) {
        var p = new MountedTestPlayer(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(x, 2, 6))));
        p.getInventory().clearContent();
        return p;
    }

    private static MigurdProgress pending(MountedTestPlayer p) {
        return new MigurdProgress(UUID.randomUUID(), UUID.randomUUID(), p.getUUID(),
                MigurdProgress.Step.TRAVEL, MigurdProgress.Introduction.AMULET, false, 7L, true);
    }

    private static MigurdProgress bladeReceipt(MigurdProgress s) {
        return new MigurdProgress(s.world(), s.batch(), s.player(), s.step(), s.introduction(),
                true, s.mealDay(), s.reported());
    }

    private static MigurdProgress mealReceipt(MigurdProgress s, long day) {
        return new MigurdProgress(s.world(), s.batch(), s.player(), s.step(), s.introduction(),
                s.bladeClaimed(), day, s.reported());
    }

    private static ItemStack meal(int size) {
        return new ItemStack(DemonSupplies.get("cooked_tortoise_meat"), size);
    }

    private static void fill(MountedTestPlayer p) {
        for (int slot = 0; slot < 36; slot++) p.getInventory().setItem(slot, new ItemStack(Items.STONE, 64));
    }

    private static ListTag contents(MountedTestPlayer p) {
        return p.getInventory().save(new ListTag());
    }

    @GameTest(template = "empty", batch = "migurdGifts")
    public static void migurdBladeStaysPendingUntilARealSlotOpens(GameTestHelper h) throws IOException {
        try (var p = guest(h, 6)) {
            var inv = p.getInventory();
            var before = pending(p);
            fill(p);
            var crowded = contents(p);
            h.assertTrue(MigurdGifts.deliver(p, before, BLADE, 7, NEVER) == before
                    && crowded.equals(contents(p)), "Full survival inventory leaves the gift pending");
            p.setGameMode(GameType.CREATIVE);
            h.assertTrue(MigurdGifts.deliver(p, before, BLADE, 7, NEVER) == before
                    && crowded.equals(contents(p)), "Creative must not void a full-bag gift either");
            p.setGameMode(GameType.SURVIVAL);
            inv.setItem(35, ItemStack.EMPTY);
            var entitled = bladeReceipt(before);
            var given = MigurdGifts.deliver(p, before, BLADE, 7, () -> {
                h.assertTrue(inv.getItem(35).isEmpty(), "Nothing is visible until the checkpoint commits");
                return entitled;
            });
            var blade = ModContent.ROWIN_CURVED_BLADE.get();
            h.assertTrue(given == entitled && !given.canClaimBlade() && given.reported()
                    && inv.getItem(35).is(blade) && inv.getItem(35).getCount() == 1
                    && inv.countItem(blade) == 1, "Exactly one real pending blade after a report");
            inv.setItem(35, ItemStack.EMPTY);
            h.assertTrue(MigurdGifts.deliver(p, given, BLADE, 8, NEVER) == given && inv.countItem(blade) == 0,
                    "Giving away a blade must not reopen the receipt");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdGifts")
    public static void migurdMealUsesOnlyMatchingPlainStacksAndLaterDays(GameTestHelper h) throws IOException {
        try (var p = guest(h, 6)) {
            var inv = p.getInventory();
            var before = pending(p);
            fill(p);
            var named = meal(2);
            named.set(DataComponents.CUSTOM_NAME, Component.literal("Reserved"));
            inv.setItem(2, named);
            inv.setItem(3, meal(64));
            inv.setItem(40, meal(1));
            var packed = contents(p);
            h.assertTrue(MigurdGifts.deliver(p, before, MEAL, 8, NEVER) == before && contents(p).equals(packed),
                    "No off-hand insertion, renamed stack or full stack");
            var lastSpace = meal(63);
            inv.setItem(31, lastSpace);
            var paid = MigurdGifts.deliver(p, before, MEAL, 11, () -> mealReceipt(before, 11));
            h.assertTrue(paid.mealDay() == 11 && paid.canClaimBlade()
                    && ItemStack.matches(inv.getItem(31), meal(64)) && lastSpace.getCount() == 63
                    && inv.getItem(2) == named && named.getCount() == 2 && inv.getItem(40).getCount() == 1,
                    "One cooked tortoise meat, including after missed days, no prior stack mutated");
            inv.setItem(32, ItemStack.EMPTY);
            var held = contents(p);
            h.assertTrue(MigurdGifts.deliver(p, paid, MEAL, 11, NEVER) == paid
                    && MigurdGifts.deliver(p, paid, MEAL, 10, NEVER) == paid && contents(p).equals(held),
                    "Same day and clock rollback both retain the last real meal");
            var next = MigurdGifts.deliver(p, paid, MEAL, 12, () -> mealReceipt(paid, 12));
            h.assertTrue(next.mealDay() == 12 && ItemStack.matches(inv.getItem(32), meal(1)),
                    "One fresh serving on the next day");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdGifts")
    public static void migurdCheckpointFailureLeavesBothOffersRetryable(GameTestHelper h) throws IOException {
        try (var p = guest(h, 6)) {
            var inv = p.getInventory();
            var snapshot = pending(p);
            var prior = meal(3);
            inv.setItem(7, prior);
            var initial = contents(p);
            for (var kind : new MigurdGifts.Gift[]{BLADE, MEAL}) {
                int[] attempts = {0};
                try {
                    MigurdGifts.deliver(p, snapshot, kind, 8, () -> {
                        attempts[0]++;
                        h.assertTrue(contents(p).equals(initial), "Checkpoint sees the unmodified bag");
                        throw new IOException("fixture: stale or failed receipt");
                    });
                    throw new AssertionError("IOException was swallowed");
                } catch (IOException expected) {
                    h.assertTrue(attempts[0] == 1 && contents(p).equals(initial)
                            && inv.getItem(7) == prior && prior.getCount() == 3, "No premature delivery on failed save");
                }
                h.assertTrue(MigurdGifts.deliver(p, snapshot, kind, 8, () -> snapshot) == snapshot
                        && contents(p).equals(initial), "No handout for an unchanged receipt");
            }
            var day8 = MigurdGifts.deliver(p, snapshot, MEAL, 8, () -> mealReceipt(snapshot, 8));
            var done = MigurdGifts.deliver(p, day8, BLADE, 8, () -> bladeReceipt(day8));
            h.assertTrue(done.bladeClaimed() && done.mealDay() == 8 && done.reported()
                    && inv.countItem(ModContent.ROWIN_CURVED_BLADE.get()) == 1 && ItemStack.matches(inv.getItem(7), meal(4)),
                    "One item per successful retry, independent checkpoints");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdGifts")
    public static void migurdMealAndBladeRespectOwnerCursorAndMenu(GameTestHelper h) throws IOException {
        try (var a = guest(h, 6); var b = guest(h, 8)) {
            var ready = pending(a);
            var left = contents(a);
            var right = contents(b);
            var beforeFarewell = new MigurdProgress(ready.world(), ready.batch(), a.getUUID(),
                    MigurdProgress.Step.FAREWELL, ready.introduction(), false, 7L, false);
            var seated = new MigurdProgress(ready.world(), ready.batch(), a.getUUID(),
                    MigurdProgress.Step.HEARTH, ready.introduction(), false, -1L, false);
            h.assertTrue(MigurdGifts.deliver(a, beforeFarewell, BLADE, 8, NEVER) == beforeFarewell
                    && MigurdGifts.deliver(a, seated, MEAL, 8, NEVER) == seated, "No early rewards");
            h.assertTrue(MigurdGifts.deliver(b, ready, BLADE, 8, NEVER) == ready
                    && MigurdGifts.deliver(b, ready, MEAL, 8, NEVER) == ready, "Other player's snapshot");
            a.inventoryMenu.setCarried(new ItemStack(Items.BOOK));
            try {
                h.assertTrue(MigurdGifts.deliver(a, ready, MEAL, 8, NEVER) == ready, "A busy cursor blocks delivery");
            } finally {
                a.inventoryMenu.setCarried(ItemStack.EMPTY);
            }
            a.containerMenu = ChestMenu.threeRows(3, a.getInventory());
            try {
                h.assertTrue(MigurdGifts.deliver(a, ready, BLADE, 8, NEVER) == ready, "Foreign menu");
            } finally {
                a.containerMenu = a.inventoryMenu;
            }
            h.assertTrue(left.equals(contents(a)) && right.equals(contents(b)), "Both bags unchanged");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdGifts")
    public static void onlyLackOfAnActualSlotJustifiesTheFullBladeNotice(GameTestHelper h) throws IOException {
        try (var a = guest(h, 6); var b = guest(h, 8)) {
            var before = pending(a);
            h.assertFalse(MigurdGifts.attempt(a, before, BLADE, 7, () -> before).full(),
                    "A refused receipt isn't a full bag");
            a.inventoryMenu.setCarried(new ItemStack(Items.STONE));
            try {
                h.assertFalse(MigurdGifts.attempt(a, before, BLADE, 7, NEVER).full(),
                        "A busy cursor isn't a full bag");
            } finally {
                a.inventoryMenu.setCarried(ItemStack.EMPTY);
            }
            fill(a);
            fill(b);
            h.assertFalse(MigurdGifts.attempt(b, before, BLADE, 7, NEVER).full(),
                    "Another reader's claim cannot be diagnosed by inspecting one's own bag");
            var packed = contents(a);
            var blocked = MigurdGifts.attempt(a, before, BLADE, 7, NEVER);
            h.assertTrue(blocked.full() && blocked.progress() == before && contents(a).equals(packed),
                    "A real full bag alone leaves a pending receipt and asks for room");
            a.getInventory().items.set(10, ItemStack.EMPTY);
            var paid = MigurdGifts.attempt(a, before, BLADE, 7, () -> bladeReceipt(before));
            h.assertTrue(!paid.full() && paid.progress().bladeClaimed()
                    && a.getInventory().countItem(ModContent.ROWIN_CURVED_BLADE.get()) == 1,
                    "Normal retry reserves exactly one blade, without a full-bag warning");
        }
        h.succeed();
    }
}
