package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdMeetingGameTests {
    private MigurdMeetingGameTests() {}
    private static final long STORY = 945601272413284209L;
    private static final UUID WORLD = new UUID(103,704);


    @GameTest(template="empty",batch="migurdGirlRoom")
    public static void theGirlCanFaceTheEntranceWithoutBlockingTheHearthRoute(GameTestHelper h) {
        var level = h.getLevel();
        MigurdVillage.prepare(level.getServer().getResourceManager());
        int rooms = 0;
        for (long seed : new long[]{STORY, 115L, 5309377209961331990L}) {
            var surface = new IslandSurface(new DemonAtlas(seed), false, WORLD);
            var plan = MigurdMeeting.survey(surface);
            var village = surface.preparedVillage();
            h.assertTrue(village != null, "Missing generated settlement on " + seed);
            if (plan.hearth().equals(plan.meeting())) continue;
            rooms++;
            var read = hearthRoom(h, surface, village, plan);
            var seat = girlSeat(plan, read);
            h.assertTrue(seat != null && !seat.equals(plan.door()) && !seat.equals(plan.hearth())
                            && seat.distSqr(plan.hearth().east(2)) >= 4 && seat.distSqr(plan.hearth()) >= 4,
                    "Clear room-side seat separated from Rokus and Eris on " + seed);
            h.assertTrue(MigurdMeeting.sight(plan.door().above(), seat.above(), read),
                    "The girl's face must be visible from the entrance on " + seed);
            h.assertTrue(walkToHearth(plan, seat, read),
                    "A visitor can reach the hearth without crossing the girl's seat on " + seed);
            if (seed == STORY) {
                h.assertValueEqual(seat, new BlockPos(7985,98,-3070), "The original filmed room's replacement seat");
            }
        }
        h.assertTrue(rooms >= 2, "Verify at least two actual house interiors rather than square fallbacks");
        h.succeed();
    }

    private static Function<BlockPos,BlockState> hearthRoom(GameTestHelper h, IslandSurface surface,
                                                           MigurdVillage village, MigurdMeeting.Plan plan) {
        var level = h.getLevel();
        var door = plan.door();
        var hearth = plan.hearth();
        var min = new ChunkPos(new BlockPos(Math.min(door.getX(), hearth.getX()) - 7, 0,
                Math.min(door.getZ(), hearth.getZ()) - 7));
        var max = new ChunkPos(new BlockPos(Math.max(door.getX(), hearth.getX()) + 7, 0,
                Math.max(door.getZ(), hearth.getZ()) + 7));
        var chunks = new HashMap<ChunkPos,ProtoChunk>();
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        for (int x = min.x; x <= max.x; x++) for (int z = min.z; z <= max.z; z++) {
            var pos = new ChunkPos(x, z);
            var scratch = new ProtoChunk(pos, UpgradeData.EMPTY, level, biomes, null);
            var filling = surface.fill(scratch);
            h.assertTrue(filling != null && filling.join() == scratch, "Actual terrain under the authored room");
            scratch.setPersistedStatus(ChunkStatus.CARVERS);
            village.place(level, scratch);
            chunks.put(pos, scratch);
        }
        return pos -> {
            var scratch = chunks.get(new ChunkPos(pos));
            return scratch == null ? null : scratch.getBlockState(pos);
        };
    }

    /** The runtime's same candidate order and room filter, on detached blocks without live occupancy. */
    private static BlockPos girlSeat(MigurdMeeting.Plan plan, Function<BlockPos,BlockState> read) {
        java.util.function.Predicate<BlockPos> allowed =
                p -> MigurdMeeting.clear(p, read) && MigurdMeeting.girlRoom(plan, p, read);
        var first = MigurdMeeting.choose(plan.girl(), 0, allowed);
        return first != null ? first : MigurdMeeting.choose(plan.hearth().north(2).east(2), 0, allowed);
    }

    private static boolean walkToHearth(MigurdMeeting.Plan plan, BlockPos reserved,
                                        Function<BlockPos,BlockState> read) {
        var queue = new ArrayDeque<BlockPos>();
        var seen = new HashSet<BlockPos>();
        queue.add(plan.door());
        seen.add(plan.door());
        while (!queue.isEmpty()) {
            var from = queue.removeFirst();
            if (from.distSqr(plan.hearth()) <= 1) return true;
            for (var dir : Direction.Plane.HORIZONTAL) for (int rise = -1; rise <= 1; rise++) {
                var at = from.relative(dir).offset(0,rise,0);
                if (at.distSqr(plan.door()) > 24 * 24 || at.equals(reserved)
                        || !MigurdMeeting.clear(at,read) || !seen.add(at)) continue;
                queue.add(at);
            }
        }
        return false;
    }

    @GameTest(template="empty",batch="migurdMeeting03")
    public static void migurdUsesOriginalEntranceAndFirstFireMilestone(GameTestHelper h) {
        MigurdVillage.prepare(h.getLevel().getServer().getResourceManager());
        for (long seed : new long[]{STORY,115L}) {
            var atlas = new DemonAtlas(seed);
            var surface = new IslandSurface(atlas,false,WORLD);
            h.assertTrue(surface.preparedVillage()==null,"Cold lookup built the village");
            var plan = MigurdMeeting.survey(surface);
            var road = FirstFireRoad.plan(atlas);
            var village = surface.preparedVillage();
            h.assertTrue(village!=null && village.doors().size()==12,"Missing full settlement fixture");
            h.assertTrue(!road.path().isEmpty() && plan.gate().equals(road.path().get(road.villageIndex()))
                    && plan.farewell().equals(plan.gate()),"Missed the actual 0.7 escort stop");
            h.assertTrue(plan.meeting().equals(village.meeting()) && plan.meeting().equals(road.path().getLast())
                    && plan.door().equals(village.doors().getFirst()),"Detached meeting point or door");
            // The frozen large shell is mirrored. Compare to its authored fire, independently of the live accessor.
            h.assertTrue(plan.hearth().north(2).equals(plan.door().east(4).north(12)),
                    "Mirrored fire, floor height or approach drifted");
            h.assertTrue(plan.equals(MigurdMeeting.survey(surface)) && village==surface.preparedVillage(),
                    "Reopening rebuilt or moved a known house");
        }
        h.succeed();
    }

    @GameTest(template="empty",batch="migurdMeeting03")
    public static void migurdGateSeatsRotateWithoutUsingTheArrivalCell(GameTestHelper h) {
        var gate = new BlockPos(-28,83,31);
        for (var inward : Direction.Plane.HORIZONTAL) {
            var meeting = gate.relative(inward,36);
            var plan = new MigurdMeeting.Plan(meeting,gate,meeting,meeting);
            h.assertTrue(plan.gatekeeper().equals(gate.relative(inward,2))
                    && plan.farewell().equals(gate), "Only the guard moves inside the village: " + inward);
            h.assertTrue(List.of(gate,plan.gatekeeper(),plan.gateOffset(1,2),plan.gateOffset(1,-2),
                    plan.gateOffset(-2,1),plan.gateOffset(-2,-1)).stream().distinct().count()==6,
                    "Sentry, hosts and companions need separate seats: " + inward);
            h.assertTrue(plan.gateOffset(1,2).equals(gate.relative(inward).relative(inward.getClockWise(),2)),
                    "The chief uses the village-relative side: " + inward);
        }
        h.succeed();
    }

    @GameTest(template="empty",batch="migurdMeeting03")
    public static void migurdKeepsSmallLayoutsAndARecognizableSquare(GameTestHelper h) {
        var square = new BlockPos(109,97,-67);
        var gate = square.west(18);
        var road = new FirstFireRoad.Plan(List.of(gate.west(80),gate.west(45),gate,square),1,2);
        var door = square.north(12).east(7);
        for (int count : new int[]{12,3,1,0}) {
            var fire = count==1 ? door.west().north(7) : door.east(4).north(12);
            var plan = MigurdMeeting.layout(road,square,Collections.nCopies(count,door),count==0 ? null : fire);
            h.assertTrue(plan.gate().equals(gate) && plan.farewell().equals(gate),"Lost the old arrival on downgrade");
            h.assertTrue(plan.door().equals(count==0 ? square : door)
                    && plan.hearth().equals(count==0 ? square : fire.south(2)),"Wrong downsized settlement");
            var cold = MigurdMeeting.inspect(plan,p -> null);
            h.assertTrue(cold.equals(plan),"At the gate, an unloaded home was treated as demolished");
        }
        var none = new FirstFireRoad.Plan(List.of(),-1,-1);
        var empty = MigurdMeeting.layout(none,square,List.of(),null);
        h.assertTrue(empty.gate().equals(square) && empty.hearth().equals(square),"No trail fallback");
        var unknown = MigurdMeeting.layout(road,square,List.of(door),null);
        h.assertTrue(unknown.door().equals(square) && unknown.hearth().equals(square),"Invented hearth");
        h.succeed();
    }

    @GameTest(template="empty",batch="migurdMeeting03")
    public static void migurdLostOrBlockedHomeFallsBackWithoutRestamping(GameTestHelper h) {
        var square=new BlockPos(-51,97,-3);
        var door=square.north(12);
        var fire=door.east(4).north(12);
        var plan=new MigurdMeeting.Plan(square,square.east(18),door,fire.south(2));
        var stone=Blocks.STONE.defaultBlockState();
        var air=Blocks.AIR.defaultBlockState();
        Function<BlockPos,BlockState> house = at -> at.equals(fire)
                ? DemonBlocks.get("camp_stone_hearth").defaultBlockState()
                : at.equals(door.north(3).above(3)) || at.getY()<door.getY() ? stone : air;
        h.assertTrue(MigurdMeeting.inspect(plan,house).equals(plan),"Rejected an intact home");
        var dismantled = MigurdMeeting.inspect(plan,p -> p.equals(door.north(3).above(3)) ? air : house.apply(p));
        h.assertTrue(dismantled.door().equals(square) && dismantled.hearth().equals(square),
                "A hearth left after demolition is not a house");
        for (var missing:List.of(fire,door.below(),door.north(3).above(),plan.hearth())) {
            var fallback=MigurdMeeting.inspect(plan,p -> p.equals(missing)
                    ? (p.equals(fire) || p.getY()<door.getY() ? air : stone) : house.apply(p));
            h.assertTrue(fallback.gate().equals(plan.gate()) && fallback.door().equals(square)
                    && fallback.hearth().equals(square),"Unsafe home retained: "+missing);
        }
        h.assertTrue(MigurdMeeting.inspect(plan,house).equals(plan),"A temporary obstruction changed the saved plan");
        h.succeed();
    }

    @GameTest(template="empty",batch="migurdMeeting03")
    public static void migurdRejectedFeetDoNotConsumeAnUnloadedColumn(GameTestHelper h) {
        var pad = new BlockPos(-16,80,-1);
        var air = Blocks.AIR.defaultBlockState();
        var rock = Blocks.STONE.defaultBlockState();
        Function<BlockPos,BlockState> open = p -> p.getY()<pad.getY() ? rock : air;
        h.assertTrue(MigurdMeeting.clear(pad,open),"Dry standing column rejected");
        for (var block:List.of(Blocks.AIR,Blocks.WATER,Blocks.LAVA,Blocks.MAGMA_BLOCK,Blocks.CACTUS,
                Blocks.POWDER_SNOW,Blocks.CHEST,Blocks.OAK_FENCE,Blocks.STONE_SLAB)) {
            h.assertTrue(!MigurdMeeting.clear(pad,p -> p.equals(pad.below()) ? block.defaultBlockState() : air),
                    "Unsafe support");
        }
        for (int dy=-1;dy<=2;dy++) {
            var missing=pad.above(dy);
            h.assertTrue(!MigurdMeeting.clear(pad,p -> p.equals(missing) ? null : open.apply(p)),"Unknown cell accepted");
            if (dy>=0) for (var b:List.of(Blocks.WATER,Blocks.STONE,Blocks.FIRE,Blocks.COBWEB)) {
                h.assertTrue(!MigurdMeeting.clear(pad,p -> p.equals(missing) ? b.defaultBlockState() : open.apply(p)),
                        "No standing clearance");
            }
        }
        var level=h.getLevel();
        var far=new BlockPos(26_400_000,82,26_400_000);
        var chunks=level.getChunkSource();
        h.assertTrue(chunks.getChunkNow(far.getX()>>4,far.getZ()>>4)==null,"Expected a cold, isolated cell");
        h.assertTrue(MigurdMeeting.safe(level,far,null)==null && MigurdMeeting.side(level,far,null,-1)==null
                && chunks.getChunkNow(far.getX()>>4,far.getZ()>>4)==null,"Unsafe load or imaginary foothold");
        h.succeed();
    }

    @GameTest(template="empty",batch="migurdMeeting03")
    public static void migurdPartnersCannotOverlapOrLandThroughAWall(GameTestHelper h) {
        var start = new BlockPos.MutableBlockPos(-14,84,45);
        var west = MigurdMeeting.choose(start,-1,x -> true);
        var east = MigurdMeeting.choose(start,1,x -> true);
        var centre = MigurdMeeting.choose(start,0,x -> true);
        h.assertTrue(start.west(2).equals(west) && start.east(2).equals(east) && start.equals(centre),"Flanks");
        h.assertTrue(MigurdMeeting.choose(start,-1,p -> p.getX()>=start.getX())==null
                && MigurdMeeting.choose(start,1,p -> p.getX()<=start.getX())==null,"Crossed the other actor");
        var second = MigurdMeeting.choose(start,-1,p -> !p.equals(west));
        h.assertTrue(second!=null && !second.equals(west) && !second.equals(start)
                && second.getX()<start.getX(),"Occupied flank reused");
        var reachable = start.south().above();
        h.assertTrue(reachable.equals(MigurdMeeting.choose(start,0,reachable::equals)),"Missed adjacent grade");
        h.assertTrue(MigurdMeeting.choose(start,0,p -> false)==null,"No safe feet should defer");
        var air=Blocks.AIR.defaultBlockState();
        h.assertTrue(MigurdMeeting.sight(start,east,p -> air)
                && !MigurdMeeting.sight(start,east,p -> null)
                && !MigurdMeeting.sight(start,east,p -> p.equals(start.east()) ? Blocks.STONE.defaultBlockState() : air),
                "No line through walls or unloaded columns");
        start.set(8,67,4);
        h.assertTrue(centre.equals(new BlockPos(-14,84,45)),"Escaped mutable search cursor");
        h.succeed();
    }
}
