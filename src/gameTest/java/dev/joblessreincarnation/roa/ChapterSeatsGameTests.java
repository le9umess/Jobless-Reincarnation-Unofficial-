package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChapterSeatsGameTests {
    private static final BlockPos CITY = new BlockPos(-422, 70, 203);

    private static List<UUID> roster(int n) {
        return IntStream.range(0, n).mapToObj(i -> new UUID(1, n - i)).toList();
    }

    private static AABB body(UUID ignored, Vec3 feet) {
        return new AABB(feet.x - .3, feet.y, feet.z - .3, feet.x + .3, feet.y + 1.8, feet.z + .3);
    }

    private static void groups(GameTestHelper h, List<Vec3> seats) {
        for (int n = 4; n <= 12; n++) {
            var ids = roster(n);
            var survey = ChapterSeats.assign(ids, seats, ChapterSeatsGameTests::body);
            h.assertTrue(List.copyOf(survey.keySet()).equals(ids) && new HashSet<>(survey.values()).size() == n,
                    "Keep all seats and roster order for " + n + " participants, capacity " + seats.size());
            h.assertValueEqual(ChapterSeats.assign(ids, seats, ChapterSeatsGameTests::body), survey, "Stable order");
        }
    }

    @GameTest(template = "empty")
    public static void bothMeadowsFaceTownAndKeepTheWholeActionLaneFree(GameTestHelper h) {
        for (var field : List.of(SceneSite.NORTH, SceneSite.SOUTH)) {
            var at = field.destination(CITY).getBottomCenter();
            for (var viewer : List.of(at, at.add(1.85, 0, -.42), at.add(-1.6, 0, .75))) {
                var site = TurningPointSite.plan(CITY, viewer, field, p -> true);
                h.assertTrue(site != null, "Open meadow");
                var stage = new HashSet<BlockPos>();
                var seats = ChapterSeats.arc(site, viewer, stage);
                groups(h, seats);
                h.assertTrue(stage.containsAll(List.of(site.companion(), site.guard(), site.performer())), "All three marks");
                var middle = site.guard().getBottomCenter().lerp(site.performer().getBottomCenter(), .5);
                for (Vec3 seat : seats) {
                    h.assertTrue(!stage.contains(BlockPos.containing(seat)) && site.fits(seat, p -> true)
                            && seat.subtract(middle).dot(site.axis()) >= 1.5, "View the action from the safe side");
                }
                var last = seats.getLast().subtract(at);
                h.assertTrue(last.dot(site.axis()) > 0, "Later rows step back along the actual axis");
                var ids = roster(12);
                var afterMove = ChapterSeats.assign(ids, seats, (id, seat) -> {
                    if (stage.contains(BlockPos.containing(seat))) return null;
                    if (id.equals(ids.getFirst())) ChapterSeats.reserveView(site, seat, stage, p -> true);
                    return body(id, seat);
                });
                h.assertTrue(afterMove.size() == 12 && site.fits(afterMove.get(ids.getFirst()), p ->
                        !afterMove.containsValue(p.getBottomCenter()) || p.getBottomCenter().equals(afterMove.get(ids.getFirst()))),
                        "No other participant in the initiator's new action corridor");
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterSeatMove")
    public static void aClearSightRayCannotApproveAnObstructedSouthCorridor(GameTestHelper h) {
        // Two low stairs in the recorded mixed-save terrain sit below the eye ray.
        // Neither is on the original corridor. Both are inside the first proposed seat's sweep.
        var city = new BlockPos(177, 72, -651);
        var here = new Vec3(162, 76, -557.25);
        var stairs = java.util.Set.of(new BlockPos(164,76,-557), new BlockPos(165,76,-557));
        var contact = new TurningPointSite(SceneSite.SOUTH, city, SceneSite.SOUTH.destination(city),
                new BlockPos(162,76,-559), new BlockPos(163,76,-558), new BlockPos(165,76,-558),
                city.offset(88,4,72), new Vec3(-102,0,27).normalize());
        var reserved = new HashSet<BlockPos>();
        var before = new BlockPos(162, 76, -559);
        reserved.add(before);
        var centre = contact.centre().getBottomCenter();
        h.assertTrue(contact.fits(centre, p -> true), "A geometric proposal should exist");
        h.assertFalse(ChapterSeats.reserveView(contact, centre, reserved, p -> !stairs.contains(p)),
                "Stairs cannot be ignored just because the eye ray passes over them");
        h.assertTrue(reserved.equals(java.util.Set.of(before)), "Rejected seats must not consume later slots");
        h.assertTrue(ChapterSeats.reserveView(contact, here, reserved, p -> !stairs.contains(p)),
                "The original safe viewing position remains possible");
        h.assertFalse(reserved.contains(contact.centre()), "Second player can use the clear central seat");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void firstThreeCampLanesStayFirstAndKeepTeachingSpace(GameTestHelper h) {
        var at = new BlockPos(-33, 75, -65);
        var seats = ChapterSeats.rows(at);
        groups(h, seats);
        h.assertValueEqual(seats.subList(0, 3), List.of(at.getBottomCenter(), at.west(3).getBottomCenter(),
                at.east(3).getBottomCenter()), "Original three landing positions");
        for (var seat : seats) {
            int x = BlockPos.containing(seat).getX() - at.getX();
            int z = BlockPos.containing(seat).getZ() - at.getZ();
            h.assertTrue(x*x + z*z <= 49 && z >= 0 && !(x >= 0 && x <= 4 && z >= 1 && z <= 5)
                    && !(Math.abs(x) == 5 && z == 0), "Keep fire, flanks, storage, rack, benches and lesson area clear");
        }
        var taken = seats.getFirst();
        var ids = roster(12);
        var next = ChapterSeats.assign(ids, seats, (id, p) -> p.equals(taken) ? null : body(id, p));
        h.assertTrue(next.size() == 12 && next.get(ids.getFirst()).equals(seats.get(1)) && !next.containsValue(taken),
                "A blocked camp centre falls through to the west landing");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void shortageNeverStacksPlayersOrCreatesExtraAdmissions(GameTestHelper h) {
        var ids = roster(4);
        var seats = ChapterSeats.rows(CITY);
        h.assertTrue(ChapterSeats.assign(ids, seats, (id, p) -> null).isEmpty(), "Nothing safe");
        Map<UUID, Vec3> one = ChapterSeats.assign(ids, seats,
                (id, p) -> p.equals(seats.get(2)) ? body(id, p) : null);
        h.assertValueEqual(one, Map.of(ids.getFirst(), seats.get(2)), "One seat is still a shortage");
        var tight = List.of(Vec3.ZERO, new Vec3(1, 0, 0), new Vec3(2, 0, 0));
        var wide = ChapterSeats.assign(ids, tight, (id, p) -> body(id, p).inflate(.35, 0, .35));
        h.assertTrue(wide.size() == 2 && !wide.containsValue(tight.get(1)), "Protect the full scaled footprint");
        h.assertTrue(ChapterSeats.assign(List.of(ids.getFirst(), ids.getFirst()), seats, ChapterSeatsGameTests::body)
                .isEmpty(), "A reconnect or repeated UUID cannot receive two reservations");
        var missing = ChapterSeats.assign(ids, seats, (id, p) -> id.equals(ids.getFirst()) ? null : body(id, p));
        h.assertTrue(missing.size() == 3 && !missing.containsKey(ids.getFirst()),
                "An unsafe initiator cannot be replaced by a different player's successful probe");
        h.succeed();
    }
}
