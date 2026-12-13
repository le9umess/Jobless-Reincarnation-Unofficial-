package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.MountedTestPlayer;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RoaProgress.Line;
import dev.joblessreincarnation.roa.RoaProgress.Ride;
import dev.joblessreincarnation.roa.RoaProgress.Stage;
import dev.joblessreincarnation.roa.coach.RoaCoachEntity;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The test world has no Roa. Supply its translated saved landmarks at the same seam as the director. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaRecoveryGameTests {
    private static RoaProgress reload(RoaProgress state) {
        var tag = RoaProgress.CODEC.encodeStart(NbtOps.INSTANCE, state).getOrThrow();
        return RoaProgress.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
    }

    private static void clearCoach(MountedTestPlayer player) {
        if (player.getVehicle() instanceof RoaCoachEntity coach) {
            for (var rider : coach.getPassengers()) if (rider instanceof RoaActor actor) actor.discard();
            coach.discard();
        }
    }

    @GameTest(template = "empty", batch = "roaRecovery")
    public static void onlyAnInterruptedReaderInsideRoaCanTakeTheCityLeg(GameTestHelper h) {
        var legacy = new CompoundTag();
        legacy.putString("stage", "LETTER_READ");
        legacy.putString("interrupted", "ESCORT");
        var beforeGate = RoaProgress.CODEC.parse(NbtOps.INSTANCE, legacy).getOrThrow();
        h.assertTrue(beforeGate.needsEscortRetry() && !beforeGate.canResumeAtRoa(), "Reading alone is insufficient");
        legacy.putBoolean("visited", true);
        var reader = RoaProgress.CODEC.parse(NbtOps.INSTANCE, legacy).getOrThrow();
        var pending = reload(reader.retryEscort());
        var trip = new Ride(UUID.randomUUID(), Line.ESCORT);
        var live = reload(pending.board(trip));
        h.assertTrue(reader.canResumeAtRoa() && !reader.canTravel() && !reader.letter()
                && !reader.awaitingEscort() && reader.admit() == reader, "Old interrupted receipt, no physical book required");
        h.assertTrue(pending.awaitingEscort() && !pending.canResumeAtRoa() && pending.stage() == Stage.LETTER_READ
                && !live.canResumeAtRoa() && live.interruptBoarding() == live, "Paul reopens the full escort; no second car");
        h.assertValueEqual(reload(pending.interruptBoarding()), reader, "Blocked second departure retains the reading");
        var unread = reload(RoaProgress.EMPTY.visit().depart().interruptBoarding());
        h.assertTrue(unread.needsEscortRetry() && !unread.canResumeAtRoa(), "An earlier walk cannot replace reading");
        var paid = new Ride(UUID.randomUUID(), Line.TO_BUENA);
        var publicTrip = reload(RoaProgress.EMPTY.visit().board(paid).interrupt(paid.id()));
        h.assertTrue(publicTrip.canTravel() && !publicTrip.needsEscortRetry() && !publicTrip.canResumeAtRoa()
                && publicTrip.interruptBoarding() == publicTrip && publicTrip.prepaid(Line.TO_BUENA), "Separate public fare");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaRecovery")
    public static void occupiedVillageStopRequiresConsentEvenAfterClearingAndReload(GameTestHelper h) {
        var level = h.getLevel();
        var start = h.absolutePos(new BlockPos(8, 2, 8));
        var env = RoaRoutesGameTests.sample(start.subtract(new BlockPos(-24, 75, 92)));
        h.assertValueEqual(RoaRoutes.villageSign(env).south(4), start, "Village stop on the empty template");
        var bench = Vec3.atBottomCenterOf(start.north(5));
        RoaProgress saved;
        try (var first = new MountedTestPlayer(level, bench); var other = new MountedTestPlayer(level, bench.add(2, 0, 0))) {
            try {
                first.setData(ModAttachments.ROA, RoaProgress.EMPTY.depart());
                other.setData(ModAttachments.ROA, RoaProgress.EMPTY.depart());
                RoaTravel.boardEscort(first, env);
                h.assertTrue(first.getVehicle() instanceof RoaCoachEntity, "First player occupies the real departure");
                // Each call is one boarding poll. The director normally spaces these ten ticks apart.
                for (int i = 0; i < 29; ++i) RoaTravel.boardEscort(other, env);
                h.assertTrue(RoaStory.read(other).awaitingEscort() && !other.isPassenger(), "29 failed attempts still retry");
                RoaTravel.boardEscort(other, env);
                saved = reload(RoaStory.read(other));
                h.assertTrue(saved.needsEscortRetry() && !saved.awaitingEscort() && !saved.canResumeAtRoa()
                        && first.isPassenger() && !other.isPassenger(), "30th failure persists only for the waiting owner");
            } finally {
                clearCoach(first);
                clearCoach(other);
            }
        }
        // A fresh player instance has no Timing and the first coach is gone.
        try (var restored = new MountedTestPlayer(level, bench)) {
            try {
                restored.setData(ModAttachments.ROA, saved);
                RoaTravel.boardEscort(restored, env);
                h.assertTrue(!restored.isPassenger() && RoaStory.read(restored).equals(saved), "Reload does not confer consent");
                restored.setData(ModAttachments.ROA, saved.retryEscort());
                RoaTravel.boardEscort(restored, env);
                h.assertTrue(restored.getVehicle() instanceof RoaCoachEntity coach && coach.canSkip()
                        && RoaStory.read(restored).matches(coach.tripId(), Line.ESCORT), "Paul's confirmation reopens the original route");
            } finally {
                clearCoach(restored);
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaRecovery")
    public static void outOfBorderStopDefersImmediatelyWithoutASeat(GameTestHelper h) {
        // Shift the fixture beyond the cap without editing the shared world border or loading that chunk.
        var env = RoaRoutesGameTests.sample(new BlockPos(0, 0, 30_000_000));
        h.assertTrue(!h.getLevel().getWorldBorder().isWithinBounds(RoaRoutes.villageSign(env).south(4)), "Outside the border");
        try (var player = new MountedTestPlayer(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(4, 2, 4))))) {
            player.setData(ModAttachments.ROA, RoaProgress.EMPTY.depart());
            RoaTravel.boardEscort(player, env);
            var paused = reload(RoaStory.read(player));
            h.assertTrue(paused.needsEscortRetry() && !paused.awaitingEscort() && !player.isPassenger()
                    && !paused.visited() && paused.paidRoutes() == 0, "The first border rejection ends automatic boarding");
        }
        h.succeed();
    }

    @GameTest(template = "graduation_road", rotationSteps = 1, skyAccess = true, batch = "roaRecoveryDrive", timeoutTicks = 560)
    public static void interruptedCityCoachReboardsThenDrivesEveryRemainingLeg(GameTestHelper h) {
        var level = h.getLevel();
        // Rotate the long, empty template so the original eastbound route fits its 161 x 42 interior.
        var start = h.absolutePos(new BlockPos(22, 5, 135));
        h.assertValueEqual(h.absolutePos(new BlockPos(22, 5, 134)), start.east(), "Fixture east axis");
        var env = RoaRoutesGameTests.sample(start.subtract(new BlockPos(201, 76, -564)));
        var full = RoaRoutes.build(env, false, true);
        var tail = RoaRoutes.resumeEscort(env);
        h.assertTrue(tail.skipIndex() == -1 && tail.points().equals(full.points().subList(6, 16))
                && tail.points().getFirst().equals(Vec3.atBottomCenterOf(start)), "The exact ten city points; no second nap");
        for (var floor : BlockPos.betweenClosed(start.offset(-7, -1, -18), start.offset(91, -1, 14)))
            level.setBlock(floor, Blocks.STONE.defaultBlockState(), 2);

        var oldTicket = new Ride(UUID.randomUUID(), Line.TO_BUENA);
        var first = new Ride(UUID.randomUUID(), Line.ESCORT);
        var receipt = reload(RoaProgress.EMPTY.visit().board(oldTicket).interrupt(oldTicket.id()).depart()
                .board(first).readLetter(first.id()).keepLetter().interrupt(first.id()));
        var coin = ModContent.ASURA_COPPER_COIN.get();
        var rider = new MountedTestPlayer(level, Vec3.atBottomCenterOf(start.west(5)));
        class Trip implements Runnable {
            RoaCoachEntity coach;
            RoaActor guide;
            int missing, reached = 1;
            boolean closed;

            void close() {
                if (closed) return;
                closed = true;
                clearCoach(rider);
                if (guide != null) guide.discard();
                if (coach != null) coach.discard();
                rider.close();
            }

            void board() {
                h.assertTrue(RoaTravel.resumeEscort(rider, env), "Accepted city confirmation boards at the station");
                coach = (RoaCoachEntity)rider.getVehicle();
                guide = (RoaActor)level.getEntity(coach.companionId());
                h.assertTrue(guide != null && guide.accompanying(coach.tripId()) && guide.getVehicle() == coach
                        && coach.position().equals(tail.points().getFirst()) && !coach.canSkip()
                        && !RoaTravel.resumeEscort(rider, env) && RoaStory.read(rider).matches(coach.tripId(), Line.ESCORT),
                        "Owner and guide board once; stale confirmation cannot open another ride");
                var root = rider.saveWithoutId(new CompoundTag()).getCompound("RootVehicle");
                var copy = EntityType.loadEntityRecursive(root.getCompound("Entity"), level, e -> e);
                h.assertTrue(copy instanceof RoaCoachEntity restored && restored.matches(rider, coach.tripId())
                        && !restored.canSkip() && restored.nextIndex() == 1 && restored.getPassengers().size() == 1
                        && restored.getFirstPassenger() instanceof RoaActor actor && actor.accompanying(coach.tripId()),
                        "Native RootVehicle restores the shortened route and escort identity");
            }

            @Override public void run() {
                if (closed) return;
                try {
                    h.assertTrue(h.getTick() < 540, "Incomplete recovery: missing=" + missing + " next=" + coach.nextIndex()
                            + " at=" + coach.position() + " state=" + RoaStory.read(rider));
                    if (missing < 120) {
                        RoaTravel.tick(rider, RoaStory.read(rider), env);
                        h.assertTrue(!rider.isPassenger(), "No involuntary remount after getting off");
                        if (++missing < 120) {
                            h.assertTrue(RoaStory.read(rider).matches(coach.tripId(), Line.ESCORT), "Preserve restore grace");
                            return;
                        }
                        h.assertValueEqual(reload(RoaStory.read(rider)), receipt, "Second interruption grants no arrival");
                        h.assertTrue(coach.isRemoved() && guide.isRemoved(), "The old pair retired");
                        var oldId = coach.tripId();
                        board();
                        h.assertTrue(!coach.tripId().equals(oldId), "A fresh trip owns the remaining route");
                        return;
                    }
                    var before = coach.position();
                    RoaTravel.tick(rider, RoaStory.read(rider), env);
                    var now = RoaStory.read(rider);
                    h.assertTrue(now.letter() && now.paidRoutes() == receipt.paidRoutes() && rider.getInventory().countItem(coin) == 7,
                            "A city escort consumes neither fare credit nor coins and preserves the letter receipt");
                    if (coach.isRemoved()) {
                        h.assertTrue(reached == tail.points().size() && guide.isRemoved() && !rider.isPassenger()
                                && now.stage() == Stage.AT_ESTATE && now.ride().isEmpty() && now.interrupted().isEmpty(),
                                "Only a safe dismount after the final leg enables the guard");
                        close();
                        h.succeed();
                        return;
                    }
                    h.assertTrue(now.stage() == Stage.LETTER_READ && rider.getVehicle() == coach && guide.getVehicle() == coach
                            && before.distanceToSqr(coach.position()) <= .37 * .37, "No early clearance or jump");
                    if (coach.nextIndex() != reached) {
                        h.assertTrue(coach.nextIndex() == reached + 1 && coach.position().distanceToSqr(tail.points().get(reached)) < 1.0e-6,
                                "Drive through city waypoint " + reached);
                        reached++;
                    }
                } catch (RuntimeException | Error failure) {
                    close();
                    throw failure;
                }
            }
        }
        var check = new Trip();
        try {
            rider.setData(ModAttachments.ROA, receipt);
            rider.getInventory().setItem(0, new ItemStack(coin, 7));
            try (var other = new MountedTestPlayer(level, Vec3.atBottomCenterOf(start))) {
                h.assertTrue(!RoaTravel.resumeEscort(rider, env) && !rider.isPassenger() && RoaStory.read(rider).equals(receipt)
                        && !RoaTravel.resumeEscort(other, env), "A blocked station preserves the receipt; another player cannot claim it");
            }
            check.board();
            rider.stopRiding();
            h.onEachTick(check);
        } catch (RuntimeException | Error failure) {
            check.close();
            throw failure;
        }
    }

    private RoaRecoveryGameTests() {}
}
