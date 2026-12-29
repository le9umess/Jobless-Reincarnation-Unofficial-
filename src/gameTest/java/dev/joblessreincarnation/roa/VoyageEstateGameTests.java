package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.MountedTestPlayer;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RoaProgress.Line;
import dev.joblessreincarnation.roa.RoaProgress.Ride;
import dev.joblessreincarnation.roa.coach.RoaCoachEntity;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class VoyageEstateGameTests {
    @GameTest(template = "empty", batch = "campCompanionSpot")
    public static void aBlockedCampSeatUsesClearLevelGroundAndNeverChangesPlayerBlocks(GameTestHelper h) {
        var world = h.getLevel();
        var centre = h.absolutePos(new BlockPos(2, 2, 1));
        var target = centre.offset(2, 0, 3);
        var partner = ModContent.ROA_ERIS.get().create(world);
        h.assertTrue(partner != null, "Companion can be created");
        partner.grow();
        for (var pos : BlockPos.withinManhattan(target, 2, 0, 2)) {
            world.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 2);
            world.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            world.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), 2);
        }
        h.assertTrue(target.equals(CampCompanion.companionSpot(world, partner, centre)), "Try the original mark first");
        try (var owner = new CampLessonProbe(world, Vec3.atBottomCenterOf(target))) {
            var adjacent = CampCompanion.companionSpot(world, partner, centre);
            h.assertTrue(adjacent != null && !target.equals(adjacent) && adjacent.getZ() > centre.getZ()
                    && adjacent.getY() == centre.getY() && SceneSite.clear(world, partner, adjacent),
                    "A person on the mark leaves a legal alternate off the arrival row");
        }
        var only = target.offset(2, 0, -2);
        for (var pos : BlockPos.withinManhattan(target, 2, 0, 2))
            world.setBlock(pos, Blocks.CRAFTING_TABLE.defaultBlockState(), 2);
        h.assertTrue(CampCompanion.companionSpot(world, partner, centre) == null, "Full area refuses the lesson");
        world.setBlock(only, Blocks.AIR.defaultBlockState(), 2);
        world.setBlock(only.above(), Blocks.STONE.defaultBlockState(), 2);
        h.assertTrue(CampCompanion.companionSpot(world, partner, centre) == null, "An adult cannot fit under the block");
        world.setBlock(only.above(), Blocks.AIR.defaultBlockState(), 2);
        h.assertTrue(only.equals(CampCompanion.companionSpot(world, partner, centre))
                && world.getBlockState(target).is(Blocks.CRAFTING_TABLE), "Keep the player's workbench intact");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "voyageEstate")
    public static void campGiftRequiresThisTutorsUnclaimedBirthday(GameTestHelper h) {
        var ticket = new Ride(UUID.randomUUID(), Line.ESCORT);
        var tutor = RoaProgress.EMPTY.depart().board(ticket).readLetter(ticket.id()).arrive(ticket.id())
                .admit().challenge().showMagic().appoint();
        var late = RoaStudy.EMPTY.align();
        var pending = late.birthday();
        h.assertTrue(!VoyageEstate.pendingStaff(tutor, late) && !VoyageEstate.pendingStaff(RoaProgress.EMPTY, pending)
                && VoyageEstate.pendingStaff(tutor, pending), "Only the personal party counts, even with missed classes");
        h.assertFalse(VoyageEstate.pendingStaff(tutor, pending.claim())
                || VoyageEstate.pendingStaff(tutor, pending.claim().omen())
                || VoyageEstate.pendingStaff(tutor.board(new Ride(UUID.randomUUID(), Line.TO_BUENA)), pending),
                "A receipt, a later event or an active fare cannot open the claim");
        var unreadable = new RoaStudy(0, RoaStudy.Checkpoint.BIRTHDAY, false, false, false,
                RoaStudy.Checkpoint.NONE, new net.minecraft.nbt.CompoundTag());
        h.assertFalse(VoyageEstate.pendingStaff(tutor, unreadable), "Reject opaque player records");
        try (var p = new MountedTestPlayer(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(6, 2, 6))))) {
            p.setData(ModAttachments.ROA, tutor);
            p.setData(ModAttachments.ROA_STUDY, pending);
            int count = p.getInventory().countItem(ModContent.AQUA_HEARTIA.get());
            h.assertTrue(!VoyageEstate.canCollect(p) && !VoyageEstate.collect(p)
                    && RoaStudy.read(p).equals(pending) && RoaStory.read(p).equals(tutor)
                    && p.getInventory().countItem(ModContent.AQUA_HEARTIA.get()) == count,
                    "A genuine personal milestone alone cannot redeem in another world");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "voyageEstate")
    public static void onlyTheFourEstateIdentitiesMatch(GameTestHelper h) {
        var world = h.getLevel();
        for (boolean first : new boolean[]{true, false}) {
            var actor = (first ? ModContent.ROA_ERIS : ModContent.ROA_GHISLAINE).get().create(world);
            var elder = (first ? ModContent.PHILIP_BOREAS : ModContent.SAUROS_BOREAS).get().create(world);
            h.assertTrue(!VoyageEstate.resident(world, actor) && !VoyageEstate.resident(world, elder),
                    "The same models with unrelated identities are not estate residents");
            actor.setUUID(RoaEstate.id(world, !first));
            elder.setUUID(BoreasHost.id(world, !first));
            h.assertTrue(!VoyageEstate.resident(world, actor) && !VoyageEstate.resident(world, elder),
                    "Wrong prototype for a known ID");
            actor.setUUID(RoaEstate.id(world, first));
            elder.setUUID(BoreasHost.id(world, first));
            if (first) actor.grow();
            h.assertTrue(VoyageEstate.resident(world, actor) && VoyageEstate.resident(world, elder),
                    "The original role and ID survive a costume change");
            actor.escort(UUID.randomUUID());
            h.assertTrue(!VoyageEstate.resident(world, actor), "A journey-scoped role is never a classroom resident");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "voyageEstate")
    public static void publicFareSurvivesOnlyForRealVisitors(GameTestHelper h) {
        var escort = new Ride(UUID.randomUUID(), Line.ESCORT);
        var back = new Ride(UUID.randomUUID(), Line.TO_BUENA);
        var out = new Ride(UUID.randomUUID(), Line.TO_ROA);
        var newPlayer = RoaProgress.EMPTY.depart();
        h.assertTrue(RoaTravel.boarding(newPlayer, escort, true) == newPlayer
                && RoaTravel.boarding(newPlayer, back, true) == newPlayer, "No invitation or invented visit");
        var first = RoaProgress.EMPTY.visit().board(out).interrupt(out.id()).depart().board(escort);
        for (var story : new RoaProgress[]{first, first.readLetter(escort.id()).keepLetter()}) {
            h.assertTrue(RoaTravel.boarding(story, back, true) == story, "Never replace an active ride");
            var old = story.interrupt(escort.id());
            h.assertTrue(RoaTravel.boarding(old, back, false) == old && RoaTravel.boarding(old, escort, true) == old,
                    "Legacy escort rule and open-world retirement");
            var paid = RoaTravel.boarding(old, back, true);
            var saved = RoaProgress.CODEC.encodeStart(NbtOps.INSTANCE, paid).getOrThrow();
            var restored = RoaProgress.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
            h.assertTrue(restored.prepaid(Line.TO_BUENA) && restored.prepaid(Line.TO_ROA)
                    && restored.matches(back.id(), Line.TO_BUENA), "Retain both fare receipts across reload");
            var done = restored.arrive(back.id());
            h.assertTrue(done.stage() == old.stage() && done.letter() == old.letter() && done.courses() == old.courses()
                    && done.paidRoutes() == old.paidRoutes() && RoaTravel.publicFare(done, true),
                    "Public arrival only consumes its own fare, never promotes a story");
        }
        var ordinary = RoaProgress.EMPTY.visit();
        h.assertValueEqual(RoaTravel.boarding(ordinary, out, true), ordinary.board(out), "Ordinary public travel");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "voyageEstate")
    public static void restoredCoachChecksOwnerTripAndSafeExit(GameTestHelper h) {
        var world = h.getLevel();
        var start = h.absolutePos(new BlockPos(8, 2, 8));
        var env = RoaRoutesGameTests.sample(start.subtract(new BlockPos(-24, 75, 92)));
        var bench = Vec3.atBottomCenterOf(start.north(5));
        try (var p = new MountedTestPlayer(world, bench); var other = new MountedTestPlayer(world, bench.add(2, 0, 0))) {
            p.setData(ModAttachments.ROA, RoaProgress.EMPTY.depart());
            RoaTravel.boardEscort(p, env);
            h.assertTrue(p.getVehicle() instanceof RoaCoachEntity, "The legacy escort still boards");
            var coach = (RoaCoachEntity) p.getVehicle();
            try {
                var old = RoaStory.read(p);
                var ticket = old.ride().orElseThrow();
                var guide = coach.getPassengers().stream().filter(RoaActor.class::isInstance).findFirst().orElseThrow();
                VoyageEstate.opened(world);
                other.setData(ModAttachments.ROA, old);
                h.assertTrue(p.getVehicle() == coach && RoaStory.read(p).equals(old)
                        && !RoaTravel.release(other, coach, ticket)
                        && !RoaTravel.release(p, coach, new Ride(ticket.id(), Line.TO_BUENA))
                        && !RoaTravel.release(p, coach, new Ride(UUID.randomUUID(), Line.ESCORT)),
                        "Non-open callback, different owner, fare or journey cannot evict this passenger");
                h.assertTrue(RoaTravel.release(p, coach, ticket) && !p.isPassenger() && coach.isRemoved()
                        && guide.isRemoved() && !world.containsAnyLiquid(p.getBoundingBox()) && world.noCollision(p),
                        "Release at a dry standing position and retire only the matched guide");
                h.assertTrue(!RoaTravel.release(p, coach, ticket) && RoaStory.read(p).equals(old),
                        "The exit itself is one-shot and cannot invent an arrival");
            } finally {
                for (var entity : coach.getPassengers()) if (entity instanceof RoaActor actor) actor.discard();
                if (!coach.isRemoved()) coach.discard();
            }
        }
        h.succeed();
    }
}
