package dev.joblessreincarnation.roa;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.PaulDuelProgress;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RoaProgress.Line;
import dev.joblessreincarnation.roa.RoaProgress.Ride;
import dev.joblessreincarnation.roa.RoaProgress.Stage;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Tests the actual attachment codec and the handoff rules, not a simulated network reconnect. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaProgressGameTests {
    private static final Ride FIRST = new Ride(new UUID(1, 1), Line.ESCORT);
    private static final Ride SECOND = new Ride(new UUID(2, 2), Line.ESCORT);
    private static final Ride RETURN = new Ride(new UUID(3, 3), Line.TO_BUENA);

    private static RoaProgress reload(GameTestHelper h, RoaProgress before) {
        var tag = RoaProgress.CODEC.encodeStart(NbtOps.INSTANCE, before).getOrThrow();
        var after = RoaProgress.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        h.assertValueEqual(after, before, "Private NBT round trip at " + before.stage());
        return after;
    }

    private static FakePlayer player(GameTestHelper h) {
        return new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "RoaReader"));
    }

    @GameTest(template = "empty", batch = "roaProgress")
    public static void legacyPlayerAndUnboundWorldDoNotStartAStory(GameTestHelper h) {
        var p = player(h);
        p.setData(ModAttachments.PAUL_DUEL_PROGRESS, new PaulDuelProgress(true));
        h.assertValueEqual(RoaProgress.CODEC.parse(NbtOps.INSTANCE, new CompoundTag()).getOrThrow(),
                RoaProgress.EMPTY, "No fields means no visit, journey, letter or course");
        h.assertValueEqual(RoaStory.read(p), RoaProgress.EMPTY, "Player without the new attachment");
        // The native GameTest overworld has no admitted city, just like a generator without a Roa layout.
        h.assertTrue(RoaStory.world(h.getLevel()) == null, "An unbound overworld has no story entrance");
        var paul = ModContent.PAUL_GREYRAT.get().create(h.getLevel());
        h.assertTrue(paul != null && !RoaStory.offer(p, paul) && !p.hasData(ModAttachments.ROA),
                "An existing duel win and a conversation cannot create a Roa receipt here");
        var stranded = RoaProgress.EMPTY.depart();
        p.setData(ModAttachments.ROA, stranded);
        h.assertTrue(!RoaStory.offer(p, paul) && RoaStory.read(p).equals(stranded),
                "Even an imported unfinished departure cannot offer an escort without a city");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaProgress")
    public static void malformedStageOrLineReturnsAnErrorInsteadOfThrowing(GameTestHelper h) {
        var tag = (CompoundTag) RoaProgress.CODEC.encodeStart(NbtOps.INSTANCE, RoaProgress.EMPTY.depart().board(FIRST)).getOrThrow();
        var bad = tag.copy();
        bad.putString("stage", "UNKNOWN");
        h.assertTrue(RoaProgress.CODEC.parse(NbtOps.INSTANCE, bad).error().isPresent(), "Unknown story stage rejected");
        tag.getCompound("ride").putString("line", "UNKNOWN");
        h.assertTrue(RoaProgress.CODEC.parse(NbtOps.INSTANCE, tag).error().isPresent(), "Unknown coach line rejected");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaProgress")
    public static void walkingInFirstUnlocksTravelWithoutSkippingPaul(GameTestHelper h) {
        var origin = new BlockPos(-271, 67, 393);
        h.assertTrue(!RoaStory.inside(origin, origin.offset(-8, 4, 87))
                && RoaStory.inside(origin, origin.offset(24, 4, 87)), "Skip landing stays outside, the stop is inside");
        var home = RoaProgress.EMPTY;
        h.assertTrue(home.board(FIRST) == home && home.board(RETURN) == home, "No unearned ride");
        var walked = reload(h, home.visit());
        h.assertTrue(!walked.departed() && walked.canTravel() && walked.admit() == walked, "Visit alone grants no job");
        var returning = reload(h, walked.board(RETURN));
        h.assertTrue(!returning.canTravel() && returning.depart() == returning && returning.readLetter(RETURN.id()) == returning,
                "A public coach cannot double as an escort");
        var back = returning.arrive(RETURN.id());
        h.assertValueEqual(back, walked, "Returning does not consume the invitation");
        var departure = back.depart();
        h.assertTrue(departure.visited() && departure.escorting() && !departure.canTravel()
                && departure.board(RETURN) == departure, "The original visit survives Paul's departure");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaProgress")
    public static void interruptionRetainsOnlyTheUnusedFareAcrossLessonsAndOtherTrips(GameTestHelper h) {
        var admitted = RoaProgress.EMPTY.depart().board(FIRST).readLetter(FIRST.id()).arrive(FIRST.id()).admit();
        var saved = reload(h, admitted.board(RETURN).interrupt(RETURN.id()).keepLetter()
                .challenge().showMagic().appoint().finish(1));
        h.assertTrue(saved.prepaid(Line.TO_BUENA) && !saved.prepaid(Line.TO_ROA), "A lesson cannot spend a fare");
        var other = new Ride(UUID.randomUUID(), Line.TO_ROA);
        var back = reload(h, saved.board(other).arrive(other.id()));
        h.assertTrue(back.prepaid(Line.TO_BUENA) && !back.prepaid(Line.TO_ROA), "One credit per direction");
        h.assertTrue(!back.board(RETURN).arrive(RETURN.id()).prepaid(Line.TO_BUENA), "Used on safe arrival only");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaProgress")
    public static void interruptedLetterAndReboardRejectStaleTickets(GameTestHelper h) {
        var awake = reload(h, RoaProgress.EMPTY.depart().board(FIRST));
        h.assertTrue(awake.matches(FIRST.id(), Line.ESCORT) && !awake.matches(FIRST.id(), Line.TO_ROA)
                && awake.arrive(FIRST.id()) == awake && awake.keepLetter() == awake, "Must read before arrival or receipt");
        var restart = reload(h, awake.interrupt(FIRST.id())).board(SECOND);
        h.assertTrue(!restart.visited() && restart.readLetter(FIRST.id()) == restart
                && restart.interrupt(FIRST.id()) == restart && restart.board(FIRST) == restart, "Invalidated first ride");
        var read = reload(h, restart.readLetter(SECOND.id()));
        h.assertTrue(read.stage() == Stage.LETTER_READ && read.arrive(FIRST.id()) == read, "Stale arrivals cannot advance");
        var next = new Ride(new UUID(4, 4), Line.ESCORT);
        var resumed = reload(h, read.interrupt(SECOND.id())).board(next);
        h.assertTrue(resumed.readLetter(next.id()) == resumed && !resumed.letter()
                        && resumed.arrive(next.id()).stage() == Stage.AT_ESTATE,
                "A completed reading survives a lost vehicle, without giving out the item");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaProgress")
    public static void privateTicketsAndCourseBitsNeverCrossPlayers(GameTestHelper h) {
        var a = player(h);
        var b = player(h);
        a.setData(ModAttachments.ROA, RoaProgress.EMPTY.depart().board(FIRST));
        b.setData(ModAttachments.ROA, RoaProgress.EMPTY.depart().board(SECOND));
        var foreign = RoaStory.read(b);
        h.assertTrue(!foreign.matches(FIRST.id(), Line.ESCORT) && foreign.readLetter(FIRST.id()) == foreign
                && foreign.interrupt(FIRST.id()) == foreign, "A's ticket has no authority over B");
        var gate = RoaStory.read(a).readLetter(FIRST.id()).arrive(FIRST.id());
        h.assertTrue(gate.appoint() == gate && gate.finish(RoaLessons.MAGIC) == gate, "No shortcut past the introduction");
        var tutor = reload(h, gate.admit().challenge().showMagic().appoint());
        h.assertTrue(tutor.tutor() && !tutor.lessonStarted() && tutor.finish(0) == tutor && tutor.finish(3) == tutor
                && tutor.finish(32) == tutor && tutor.finish(65536) == tutor, "A lesson grants one valid bit at a time");
        var travelling = tutor.board(RETURN);
        h.assertTrue(travelling.finish(RoaLessons.MAGIC) == travelling, "No lessons on the move");
        for (int bit : List.of(RoaLessons.READING, RoaLessons.ARITHMETIC, RoaLessons.MAGIC,
                RoaLessons.FOOTWORK, RoaLessons.SPARRING)) {
            tutor = reload(h, tutor.finish(bit));
            h.assertTrue(tutor.finish(bit) == tutor, "Repeating a class never credits twice");
        }
        a.setData(ModAttachments.ROA, tutor);
        h.assertTrue(RoaStory.lessons(a) == 31 && tutor.lessonStarted() && RoaStory.lessons(b) == 0
                && RoaStory.read(b).equals(foreign), "Five independent receipts belong only to A");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaProgress")
    public static void fullInventoryDoesNotConsumePaulsLetter(GameTestHelper h) {
        for (boolean creative : List.of(false, true)) {
            var p = player(h);
            p.getAbilities().instabuild = creative;
            var read = RoaProgress.EMPTY.depart().board(FIRST).readLetter(FIRST.id());
            p.setData(ModAttachments.ROA, read);
            var inv = p.getInventory();
            for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) inv.setItem(i, new ItemStack(Items.STONE, 64));
            RoaTravel.giveLetter(p);
            h.assertTrue(RoaStory.read(p).equals(read) && inv.countItem(Items.STONE) == 64 * Inventory.INVENTORY_SIZE,
                    "A full pack keeps both the inventory and the right to collect the letter, creative=" + creative);
            inv.setItem(7, ItemStack.EMPTY);
            RoaTravel.giveLetter(p);
            p.setData(ModAttachments.ROA, reload(h, RoaStory.read(p)));
            inv.setItem(8, ItemStack.EMPTY);
            RoaTravel.giveLetter(p);
            var book = inv.getItem(7).get(DataComponents.WRITTEN_BOOK_CONTENT);
            h.assertTrue(RoaStory.read(p).letter() && inv.countItem(Items.WRITTEN_BOOK) == 1 && inv.getItem(8).isEmpty()
                    && book != null && book.pages().size() == 2, "One readable letter, retry safe after saving");
        }
        h.succeed();
    }
}
