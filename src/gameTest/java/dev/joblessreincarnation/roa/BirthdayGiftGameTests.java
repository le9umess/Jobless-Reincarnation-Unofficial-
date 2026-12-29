package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.MountedTestPlayer;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RoaStudy.Checkpoint;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Native player inventory and save boundary. No world era, live family or sky is installed in the test world. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BirthdayGiftGameTests {
    private static RoaProgress applicant() {
        UUID id = UUID.randomUUID();
        return RoaProgress.EMPTY.depart().board(new RoaProgress.Ride(id, RoaProgress.Line.ESCORT))
                .readLetter(id).arrive(id).keepLetter().admit().challenge().showMagic();
    }

    private static RoaProgress tutor() {
        var result = applicant().appoint();
        for (int course : List.of(1, 2, 4, 8, 16)) result = result.finish(course);
        return result;
    }

    private static RoaStudy invited(RoaProgress history) {
        return RoaStudy.EMPTY.study(history, 2).ledger(history).dance().give(false).give(true).align();
    }

    private static MountedTestPlayer guest(GameTestHelper h, int x) {
        var p = new MountedTestPlayer(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(x, 2, 6))));
        p.getInventory().clearContent();
        var history = tutor();
        p.setData(ModAttachments.ROA, history);
        p.setData(ModAttachments.ROA_STUDY, invited(history).birthday());
        return p;
    }

    private static int staves(ServerPlayer p) {
        return p.getInventory().countItem(ModContent.AQUA_HEARTIA.get());
    }

    private static ListTag bag(ServerPlayer p) {
        return p.getInventory().save(new ListTag());
    }

    /** Erase the live values before reading the player's own NBT. A missing attachment cannot pass accidentally. */
    private static void restorePlayer(ServerPlayer p, CompoundTag saved) {
        p.removeData(ModAttachments.ROA);
        p.removeData(ModAttachments.ROA_STUDY);
        p.getInventory().clearContent();
        p.load(saved.copy());
    }

    private static void reload(GameTestHelper h, ServerPlayer p) {
        var history = RoaStory.read(p);
        var study = RoaStudy.read(p);
        var contents = bag(p);
        restorePlayer(p, p.saveWithoutId(new CompoundTag()));
        if (study.afterJump()) RoaEra.login(new PlayerEvent.PlayerLoggedInEvent(p));
        h.assertValueEqual(RoaStory.read(p), history, "The original journey and course bits survive");
        h.assertValueEqual(RoaStudy.read(p), study, "The exact personal receipt survives player NBT");
        h.assertValueEqual(bag(p), contents, "Inventory slots survive independently of the receipt");
    }

    private static boolean give(ServerPlayer player) {
        return Birthday.give(player, () -> RoaEra.Receipt.NEW) == Birthday.Delivery.GIVEN;
    }

    @GameTest(template = "empty", batch = "roaBirthdayGift")
    public static void failedCheckpointsNeverPublishYearsOrIssueAnItem(GameTestHelper h) {
        UUID village = UUID.randomUUID();
        var era = RoaEra.initial(village);
        era.setDirty();
        var original = era.save(new CompoundTag(), h.getLevel().registryAccess());
        h.assertFalse(era.publishYears(next -> {
            h.assertTrue(next.getBoolean("two_years") && !era.later(), "The live record stays early during I/O");
            return false;
        }), "A failed publication vetoes the transition");
        h.assertTrue(!era.later() && era.isDirty()
                && original.equals(era.save(new CompoundTag(), h.getLevel().registryAccess())),
                "A failed write keeps the old snapshot including dirty flags");
        h.assertTrue(era.publishYears(next -> true) && !era.isDirty() && era.later(), "Retry may commit once");
        h.assertFalse(era.publishYears(next -> { throw new AssertionError(); }), "Already late");
        try (var player = guest(h, 6)) {
            var pending = RoaStudy.read(player);
            var items = bag(player);
            var result = Birthday.give(player, () -> era.recordStaff(player.getUUID(), next -> false));
            h.assertTrue(result == Birthday.Delivery.UNAVAILABLE && !era.hasStaff(player.getUUID())
                            && items.equals(bag(player)) && pending.equals(RoaStudy.read(player)),
                    "Both inventory and claim are unchanged if the durable receipt failed");
            for (int i = 0; i < 36; i++) player.getInventory().setItem(i, new ItemStack(Items.STONE));
            h.assertValueEqual(Birthday.give(player, () -> { throw new AssertionError("No receipt for full bags"); }),
                    Birthday.Delivery.FULL, "Capacity is checked before publication");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaBirthdayGift")
    public static void olderPlayerFileKeepsOneRealClaimAfterTheWorldCheckpoint(GameTestHelper h) {
        UUID village = UUID.randomUUID();
        var era = RoaEra.initial(village);
        h.assertTrue(era.publishYears(next -> true), "Start in the later era");
        try (var player = guest(h, 6); var peer = guest(h, 8)) {
            var pending = RoaStudy.read(player);
            var id = player.getUUID();
            player.getInventory().setItem(0, new ItemStack(Items.BOOK, 2));
            var preClaim = player.saveWithoutId(new CompoundTag());
            var serialized = new java.util.concurrent.atomic.AtomicReference<CompoundTag>();
            var result = Birthday.give(player, () -> era.recordStaff(id, next -> {
                h.assertTrue(!RoaStudy.read(player).claimed() && staves(player) == 0,
                        "Record UUID before making inventory or personal receipt visible");
                serialized.set(next.copy());
                return true;
            }));
            h.assertTrue(result == Birthday.Delivery.GIVEN && staves(player) == 1, "One genuine gift");
            var restored = new RoaEra(serialized.get());
            h.assertTrue(restored.valid(village) && restored.hasStaff(id) && !restored.hasStaff(peer.getUUID())
                    && !restored.valid(UUID.randomUUID()), "The receipt belongs to this world and owner");
            // Crash after the world checkpoint, before the inventory and ROA_STUDY were saved together.
            restorePlayer(player, preClaim);
            RoaEra.Checkpoint noWrite = next -> { throw new AssertionError("Unexpected world write"); };
            restored.rememberStaff(player, noWrite);
            restored.rememberStaff(peer, noWrite);
            h.assertTrue(player.getUUID().equals(id) && staves(player) == 0 && RoaStudy.read(player).equals(pending)
                    && VoyageEstate.pendingStaff(RoaStory.read(player), RoaStudy.read(player))
                    && !RoaStudy.read(peer).claimed() && staves(peer) == 0 && !restored.hasStaff(peer.getUUID()),
                    "Contact alone cannot claim either birthday or hide the camp option");
            h.assertTrue(Birthday.give(player, () -> restored.recordStaff(id, noWrite)) == Birthday.Delivery.GIVEN
                    && staves(player) == 1 && player.getInventory().getItem(1).is(ModContent.AQUA_HEARTIA.get())
                    && player.getInventory().getItem(0).getCount() == 2
                    && RoaStudy.read(player).equals(pending.claim())
                    && RoaStudy.read(player).omen().checkpoint() == Checkpoint.OMEN,
                    "Reuse the existing world entry and put the gift into a real slot");
            h.assertValueEqual(restored.save(new CompoundTag(), h.getLevel().registryAccess()), serialized.get(),
                    "Recovery never appends an owner twice");
            reload(h, player);
            refuse(h, player, "Saving the recovered inventory and receipt closes the claim");
            h.assertFalse(VoyageEstate.pendingStaff(RoaStory.read(player), RoaStudy.read(player)),
                    "No second camp claim");
            player.setData(ModAttachments.ROA_STUDY, invited(RoaStory.read(player)));
            restored.rememberStaff(player, noWrite);
            h.assertTrue(!RoaStudy.read(player).claimed()
                    && Birthday.give(player, () -> restored.recordStaff(id, noWrite)) == Birthday.Delivery.UNAVAILABLE
                    && staves(player) == 1, "A world entry cannot skip the personal party");
            h.assertTrue(Birthday.give(peer, () -> restored.recordStaff(peer.getUUID(), next -> true))
                    == Birthday.Delivery.GIVEN && restored.hasStaff(id) && restored.hasStaff(peer.getUUID()),
                    "Another player still receives their own staff");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaBirthdayGift")
    public static void rolledBackFullBagCanClaimOnlyAfterFreeingASlot(GameTestHelper h) {
        for (var mode : List.of(GameType.SURVIVAL, GameType.CREATIVE)) try (var p = guest(h, 6)) {
            var era = RoaEra.initial(UUID.randomUUID());
            h.assertTrue(era.publishYears(next -> true)
                    && era.recordStaff(p.getUUID(), next -> true) == RoaEra.Receipt.NEW, "World receipt exists");
            p.setGameMode(mode);
            var inv = p.getInventory();
            for (int i = 0; i < 36; i++) inv.setItem(i, new ItemStack(Items.STONE, i + 1));
            var items = bag(p);
            var study = RoaStudy.read(p);
            reload(h, p);
            era.rememberStaff(p, next -> { throw new AssertionError("Existing world receipt"); });
            h.assertTrue(Birthday.give(p, () -> { throw new AssertionError("Full bag"); }) == Birthday.Delivery.FULL
                    && bag(p).equals(items) && RoaStudy.read(p).equals(study)
                    && VoyageEstate.pendingStaff(RoaStory.read(p), study), "Keep pending in " + mode);
            inv.setItem(35, ItemStack.EMPTY);
            h.assertTrue(Birthday.give(p, () -> era.recordStaff(p.getUUID(), next -> false)) == Birthday.Delivery.GIVEN
                    && inv.getItem(35).is(ModContent.AQUA_HEARTIA.get()) && staves(p) == 1
                    && RoaStudy.read(p).claimed(), "One staff in the sole free slot");
            h.assertTrue(Birthday.give(p, () -> { throw new AssertionError("Replayed claim"); })
                    == Birthday.Delivery.UNAVAILABLE, "Already claimed wins over FULL");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaBirthdayGift")
    public static void claimedPlayerRestoresAnOlderWorldIndexAndDeathDoesNotReopenIt(GameTestHelper h) {
        try (var p = guest(h, 6); var replacement = guest(h, 8)) {
            var era = RoaEra.initial(UUID.randomUUID());
            h.assertTrue(era.publishYears(next -> true) && give(p), "Player saved ahead of the world index");
            p.getInventory().clearContent();
            reload(h, p);
            era.rememberStaff(p, next -> false);
            h.assertFalse(era.hasStaff(p.getUUID()), "Failed legacy backfill remains retryable");
            refuse(h, p, "An absent world entry cannot revoke a personal claim");
            era.rememberStaff(p, next -> true);
            h.assertTrue(era.hasStaff(p.getUUID()) && staves(p) == 0, "Only the legacy index is repaired");
            // Use NeoForge's death-copy filter on a fresh player instance, with no inventory transfer.
            replacement.removeData(ModAttachments.ROA);
            replacement.removeData(ModAttachments.ROA_STUDY);
            replacement.copyAttachmentsFrom(p, true);
            h.assertTrue(RoaStudy.read(replacement).equals(RoaStudy.read(p)) && RoaStory.read(replacement).tutor()
                    && staves(replacement) == 0, "The claimed bit outlives a lost inventory");
            refuse(h, replacement, "No gift from death or a transferred host receipt");
            h.assertFalse(VoyageEstate.pendingStaff(RoaStory.read(replacement), RoaStudy.read(replacement)),
                    "Death does not restore the diary option");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaBirthdayGift")
    public static void corruptOrUnknownWorldGiftRecordsAreOpaque(GameTestHelper h) {
        var village = UUID.randomUUID();
        var era = RoaEra.initial(village);
        var registry = h.getLevel().registryAccess();
        var early = era.save(new CompoundTag(), registry);
        early.putLongArray("staff_claims", new long[]{1,2});
        h.assertFalse(new RoaEra(early).valid(village), "No pre-transition receipt");
        h.assertTrue(era.publishYears(next -> true), "The older four-key format is still legal");
        var late = era.save(new CompoundTag(), registry);
        h.assertTrue(new RoaEra(late).valid(village), "Existing development saves need no conversion");
        for (int i = 0; i < 5; i++) {
            var bad = late.copy();
            switch (i) {
                case 0 -> bad.putString("staff_claims", "foreign");
                case 1 -> bad.putLongArray("staff_claims", new long[]{3});
                case 2 -> bad.putLongArray("staff_claims", new long[]{1,2,1,2});
                case 3 -> bad.putByte("hosts", (byte) 2);
                case 4 -> bad.putInt("version", 2);
            }
            var decoded = new RoaEra(bad);
            h.assertTrue(!decoded.valid(village)
                    && decoded.recordStaff(UUID.randomUUID(), next -> { throw new AssertionError(); }) == RoaEra.Receipt.UNAVAILABLE
                    && decoded.save(new CompoundTag(), registry).equals(bad), "Reject and preserve invalid era #" + i);
        }
        h.succeed();
    }

    private static void refuse(GameTestHelper h, ServerPlayer p, String why) {
        var study = RoaStudy.read(p);
        var history = RoaStory.read(p);
        var contents = bag(p);
        h.assertFalse(give(p), why);
        h.assertTrue(RoaStudy.read(p).equals(study) && RoaStory.read(p).equals(history)
                && bag(p).equals(contents), "Refusal must leave both attachments and all slots alone: " + why);
    }

    @GameTest(template = "empty", batch = "roaBirthdayGift")
    public static void oneFreeSlotOnePersonalStaffEvenOnRepeatedAcceptance(GameTestHelper h) {
        try (var owner = guest(h, 5); var neighbour = guest(h, 9)) {
            var before = RoaStudy.read(owner);
            var items = owner.getInventory();
            items.setItem(0, new ItemStack(ModContent.TRAINING_STAFF.get()));
            items.setItem(2, new ItemStack(Items.BOOK, 2));
            h.assertTrue(give(owner), "The first free slot accepts the birthday gift");
            h.assertTrue(items.getItem(1).is(ModContent.AQUA_HEARTIA.get()) && staves(owner) == 1
                    && items.getItem(0).is(ModContent.TRAINING_STAFF.get()) && items.getItem(2).getCount() == 2
                    && RoaStudy.read(owner).equals(before.claim()), "Delivery preserves the original items and receipts");
            refuse(h, owner, "Double click");
            reload(h, owner);
            refuse(h, owner, "Stored gift cannot be claimed on reconnect");
            h.assertTrue(staves(neighbour) == 0 && RoaStudy.read(neighbour).equals(before),
                    "One player's celebration never issues the other's gift");
            h.assertTrue(give(neighbour) && staves(neighbour) == 1 && staves(owner) == 1,
                    "The second player can still claim independently");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaBirthdayGift")
    public static void fullInventoryStaysPendingInSurvivalAndCreativeUntilARealSlotOpens(GameTestHelper h) {
        for (var mode : List.of(GameType.SURVIVAL, GameType.CREATIVE)) try (var p = guest(h, 6)) {
            p.setGameMode(mode);
            h.assertTrue(p.getAbilities().instabuild == (mode == GameType.CREATIVE), "Exercise actual " + mode);
            var inventory = p.getInventory();
            for (int i = 0; i < 36; ++i) inventory.setItem(i, new ItemStack(Items.STONE, i + 1));
            h.assertTrue(inventory.getFreeSlot() < 0 && p.getOffhandItem().isEmpty(), "No regular inventory space");
            refuse(h, p, "Full " + mode + " bag, including a free offhand");
            var pending = RoaStudy.read(p);
            h.assertTrue(pending.checkpoint() == Checkpoint.BIRTHDAY && !pending.claimed() && pending.omen() == pending,
                    "The party is complete, but the ending requires actual delivery");
            reload(h, p);
            refuse(h, p, "Still full after loading the pending birthday");
            h.assertTrue(p.serverLevel().getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(3),
                    e -> e.getItem().is(ModContent.AQUA_HEARTIA.get())).isEmpty(), "No staff drops for a bystander");
            inventory.setItem(35, ItemStack.EMPTY);
            h.assertTrue(inventory.getFreeSlot() == 35 && give(p) && inventory.getItem(35).is(ModContent.AQUA_HEARTIA.get())
                    && staves(p) == 1 && RoaStudy.read(p).equals(pending.claim()), "One late claim into the only free slot");
            for (int i = 0; i < 35; ++i) h.assertTrue(inventory.getItem(i).is(Items.STONE)
                    && inventory.getItem(i).getCount() == i + 1, "No other slot changed at " + i);
            refuse(h, p, "Repeated late claim");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaBirthdayGift")
    public static void lostStaffAndOmenReceiptSurviveWithoutAnotherItem(GameTestHelper h) {
        try (var p = guest(h, 6)) {
            h.assertTrue(give(p) && staves(p) == 1, "Begin with a genuine claim");
            h.assertTrue(p.getInventory().removeItemNoUpdate(0).is(ModContent.AQUA_HEARTIA.get()), "Lose that staff");
            reload(h, p);
            refuse(h, p, "A lost staff is not an unclaimed birthday");
            var claimed = RoaStudy.read(p);
            h.assertTrue(claimed.claimed() && claimed.checkpoint() == Checkpoint.BIRTHDAY && staves(p) == 0,
                    "The player still qualifies for the lost-staff branch");
            p.getInventory().setItem(0, new ItemStack(Items.BOOK));
            var original = bag(p);
            h.assertTrue(OmenGesture.start(p, true), "A player who lost the gift can use the borrowed cue");
            try {
                reload(h, p);
                h.assertTrue(RoaStudy.read(p).equals(claimed) && bag(p).equals(original) && staves(p) == 0,
                        "Saving during a borrowed gesture persists neither the prop nor an early ending");
            } finally { OmenGesture.stop(p); }
            // The director owns the final choice. Exercise only its durable transition here.
            var ending = claimed.omen();
            h.assertTrue(ending.checkpoint() == Checkpoint.OMEN && ending.claimed() && ending.bothGiven()
                    && ending.advancedCourses() == 2, "Finish once without undoing earlier credit");
            p.setData(ModAttachments.ROA_STUDY, ending);
            reload(h, p);
            var done = RoaStudy.read(p);
            h.assertTrue(done.omen() == done && done.align() == done && done.birthday() == done
                    && done.claim() == done && staves(p) == 0, "No replay, replacement or stored prop after the ending");
            refuse(h, p, "The completed chapter never issues a second gift");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaBirthdayGift")
    public static void noGiftForWrongHistoryAnActiveRideOrOccupiedMenus(GameTestHelper h) {
        try (var p = guest(h, 6)) {
            var history = RoaStory.read(p);
            var birthday = RoaStudy.read(p);
            p.setData(ModAttachments.ROA, applicant());
            p.setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY.align().birthday());
            refuse(h, p, "Reaching the later era cannot appoint a tutor");
            p.setData(ModAttachments.ROA, history);
            p.setData(ModAttachments.ROA_STUDY, invited(history));
            p.getInventory().setItem(3, new ItemStack(ModContent.AQUA_HEARTIA.get()));
            refuse(h, p, "Owning a staff is not a completed birthday");
            p.getInventory().setItem(3, ItemStack.EMPTY);
            p.setData(ModAttachments.ROA_STUDY, birthday);
            p.setData(ModAttachments.ROA, history.board(new RoaProgress.Ride(UUID.randomUUID(), RoaProgress.Line.TO_BUENA)));
            h.assertTrue(RoaStory.read(p).ride().isPresent(), "The ride really is active");
            refuse(h, p, "On a coach");
            p.setData(ModAttachments.ROA, history);
            p.inventoryMenu.setCarried(new ItemStack(Items.APPLE));
            refuse(h, p, "Cursor occupied");
            h.assertTrue(p.inventoryMenu.getCarried().is(Items.APPLE), "Leave the carried item alone");
            p.inventoryMenu.setCarried(ItemStack.EMPTY);
            p.containerMenu = ChestMenu.threeRows(3, p.getInventory());
            try { refuse(h, p, "Another inventory is open"); }
            finally { p.containerMenu = p.inventoryMenu; }
            h.assertTrue(give(p) && staves(p) == 1, "Temporary refusals do not burn the receipt");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaBirthdayGift")
    public static void unknownAndContradictoryReceiptsNeverReopenAGift(GameTestHelper h) {
        try (var p = guest(h, 6)) {
            var raw = (CompoundTag) RoaStudy.SERIALIZER.write(RoaStudy.read(p), p.registryAccess());
            var future = raw.copy();
            future.putInt("version", 7);
            future.putString("extension", "keep");
            var flag = raw.copy();
            flag.putInt("aqua_heartia_claimed", 0);
            var ending = raw.copy();
            ending.putString("checkpoint", "OMEN");
            for (var original : List.of(future, flag, ending)) {
                var unknown = RoaStudy.SERIALIZER.read(p, original.copy(), p.registryAccess());
                h.assertFalse(unknown.usable(RoaStory.read(p)), "A future or damaged receipt is locked");
                p.setData(ModAttachments.ROA_STUDY, unknown);
                refuse(h, p, "Unreadable personal data");
                reload(h, p);
                refuse(h, p, "Unreadable receipt survives saving");
                h.assertValueEqual(RoaStudy.SERIALIZER.write(RoaStudy.read(p), p.registryAccess()), original,
                        "Preserve the unknown NBT exactly");
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaBirthdayGift")
    public static void missedYearsPreserveActualHistoryAndAllowALaterPersonalBirthday(GameTestHelper h) {
        try (var p = guest(h, 6)) {
            var late = applicant();
            p.setData(ModAttachments.ROA, late);
            p.setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY.align());
            reload(h, p);
            refuse(h, p, "An offline applicant cannot claim on login");
            p.setData(ModAttachments.ROA, late.appoint());
            var aligned = RoaStudy.read(p);
            h.assertTrue(aligned.usable(RoaStory.read(p)) && aligned.missedAt() == Checkpoint.NONE
                    && !aligned.wroteLedger() && !aligned.attendedDance() && RoaStory.lessons(p) == 0,
                    "Appointment after the shared jump does not invent classes, receipts or a party");
            refuse(h, p, "A late tutor must still celebrate");
            p.setData(ModAttachments.ROA_STUDY, aligned.birthday());
            h.assertTrue(give(p), "A late tutor may receive the personal birthday gift without five old classes");
            reload(h, p);
            h.assertTrue(RoaStudy.read(p).claimed() && !RoaStudy.read(p).bothGiven()
                    && RoaStudy.read(p).missedAt() == Checkpoint.NONE && staves(p) == 1, "No retroactive gifts");
        }
        try (var p = guest(h, 8)) {
            var interrupted = RoaStudy.EMPTY.ledger(RoaStory.read(p)).dance().give(true);
            p.setData(ModAttachments.ROA_STUDY, interrupted.align().birthday());
            h.assertTrue(give(p), "A single old handover does not block a later birthday");
            p.setData(ModAttachments.ROA_STUDY, RoaStudy.read(p).omen());
            reload(h, p);
            var done = RoaStudy.read(p);
            h.assertTrue(done.checkpoint() == Checkpoint.OMEN && done.missedAt() == Checkpoint.DANCE
                    && done.givenEris() && !done.givenGhislaine() && staves(p) == 1, "Keep exactly the handover that happened");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaBirthdayGift")
    public static void substituteErisCannotCollectAnOtherwiseValidClaim(GameTestHelper h) {
        try (var p = guest(h, 6)) {
            var actor = ModContent.ROA_ERIS.get().create(h.getLevel());
            actor.moveTo(p.position().add(0, 0, 2));
            h.assertTrue(h.getLevel().addFreshEntity(actor), "Stand-in is a real character of the correct type");
            try {
                var pending = RoaStudy.read(p);
                h.assertTrue(NpcDialogues.validSpeaker(p, actor) && actor.isEris()
                        && actor != RoaEstate.actor(h.getLevel(), true), "Close enough to speak but not the estate's resident");
                Birthday.collect(p, actor);
                h.assertTrue(staves(p) == 0 && RoaStudy.read(p).equals(pending), "A stand-in cannot issue the gift");
            } finally { actor.discard(); }
        }
        h.succeed();
    }

    private BirthdayGiftGameTests() {}
}
