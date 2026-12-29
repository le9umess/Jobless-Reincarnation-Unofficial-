package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.MigurdParty.Role;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.terrain.MigurdMeeting;
import dev.joblessreincarnation.worldgen.demon.terrain.MigurdMeeting.Plan;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdDoorGameTests {
    private static final String NOTICE = "message.jobless_reincarnation.migurd.npc_unstuck_tp";

    private MigurdDoorGameTests() {}

    private static Method method(Class<?> owner, String name, Class<?>... signature) throws ReflectiveOperationException {
        var value = owner.getDeclaredMethod(name,signature);
        value.setAccessible(true);
        return value;
    }

    @GameTest(template = "empty", batch = "migurdDoor")
    public static void generatedHearthUsesTheSouthEntranceButTheSquareHasNoDoor(GameTestHelper h)
            throws ReflectiveOperationException {
        var level = h.getLevel();
        MigurdVillage.prepare(level.getServer().getResourceManager());
        var surface = new IslandSurface(new DemonAtlas(945601272413284209L),false,new UUID(104,726));
        var plan = (Plan) method(MigurdMeeting.class,"survey",IslandSurface.class).invoke(null,surface);
        var village = (MigurdVillage) method(IslandSurface.class,"preparedVillage").invoke(surface);
        h.assertTrue(village != null && !village.doors().isEmpty()
                && plan.door().equals(village.doors().getFirst()), "Real first-house approach");
        var door = plan.door();
        var inside = door.north();
        var fire = plan.hearth().north(2);
        h.assertTrue(fire.equals(village.houseFire()) && fire.equals(door.east(4).north(12)),
                "Reviewed mirrored house and real hearth");

        // The template and terrain go into detached columns only. No live expedition or chunk tickets.
        var rooms = new HashMap<ChunkPos,ProtoChunk>();
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        Function<BlockPos,BlockState> read = at -> rooms.computeIfAbsent(new ChunkPos(at), key -> {
            var chunk = new ProtoChunk(key,UpgradeData.EMPTY,level,biomes,null);
            var terrain = surface.fill(chunk);
            h.assertTrue(terrain != null && terrain.join() == chunk, "Missing room terrain");
            chunk.setPersistedStatus(ChunkStatus.CARVERS);
            village.place(level,chunk);
            return chunk;
        }).getBlockState(at);
        var inspect = method(MigurdMeeting.class,"inspect",Plan.class,Function.class);
        h.assertTrue(read.apply(fire).is(DemonBlocks.get("camp_stone_hearth"))
                && read.apply(inside).isAir() && read.apply(inside.above()).isAir()
                && plan.equals(inspect.invoke(null,plan,read)), "Intact surveyed doorway and indoor plan");
        var eris = plan.hearth().east(2);
        // The observed east-wall dead end was already north of the door. Z alone is not an inside test.
        var blindCorner = door.east(8).north(7);
        h.assertTrue(MigurdParty.approachingHouse(plan,blindCorner,eris),
                "Eris outside the east wall must still approach the doorway");
        for (var seat : List.of(plan.hearth(),plan.hearth().west(2).north(),eris)) {
            h.assertTrue(MigurdParty.approachingHouse(plan,door.south(3),seat),
                    "Outside approach needs the same entrance for each hearth seat");
            h.assertFalse(MigurdParty.approachingHouse(plan,inside,seat), "Never send an entrant back outside");
        }
        h.assertFalse(MigurdParty.approachingHouse(plan,eris,plan.gate()), "Departure is not a house approach");
        Function<BlockPos,BlockState> blocked = pos -> pos.equals(inside)
                ? Blocks.STONE.defaultBlockState() : read.apply(pos);
        var square = (Plan) inspect.invoke(null,plan,blocked);
        h.assertTrue(square.hearth().equals(plan.meeting()) && square.door().equals(plan.meeting())
                && square.gate().equals(plan.gate()), "A blocked doorway must use the real square fallback");
        h.assertFalse(MigurdParty.approachingHouse(square,square.meeting().south(3),square.hearth().east(2)),
                "Square seats cannot detour through a fictitious doorway");
        h.succeed();
    }

    private static Path path(BlockPos goal, boolean reached, BlockPos... steps) {
        var nodes = new java.util.ArrayList<Node>();
        for (var p : steps) {
            var node = new Node(p.getX(),p.getY(),p.getZ());
            node.type = PathType.WALKABLE;
            nodes.add(node);
        }
        return new Path(nodes,goal,reached);
    }

    private static boolean usable(Method method, MigurdParty party, Mob mob, BlockPos goal, Path path) {
        try {
            return (boolean) method.invoke(party,mob,goal,path);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Cannot exercise the production node filter",e);
        }
    }

    @GameTest(template = "empty", batch = "migurdDoor")
    public static void aProgressingPartialPathIsForLongTripsOnly(GameTestHelper h) throws Exception {
        var filter = method(MigurdParty.class,"usable",Mob.class,BlockPos.class,Path.class);
        var level = h.getLevel();
        var start = h.absolutePos(new BlockPos(4,4,7));
        var door = start.north();
        var inside = door.north();
        var plan = new Plan(start,start.east(25),door,door.east(4).north(10));
        withFloor(h, () -> {
            try (var party = new MigurdParty(level,plan)) {
                h.assertTrue(party.show(Role.ERIS,start,Component.literal("Door path")), "Publish traveller");
                var eris = party.actor(Role.ERIS);
                h.assertTrue(eris instanceof RoaActor girl && girl.olderEris() && girl.campTraveller()
                        && start.equals(eris.blockPosition()), "Actual traveller on the expected cell");
                for (var wall : List.of(door.west(),door.east())) {
                    for (int dy=0;dy<3;dy++) level.setBlock(wall.above(dy),Blocks.STONE.defaultBlockState(),2);
                }
                h.assertTrue(usable(filter,party,eris,inside,path(inside,true,start,door,inside)),
                        "Actual traveller can take a complete path through the one-wide entrance");
                level.setBlock(door.above(),Blocks.STONE.defaultBlockState(),2);
                h.assertFalse(usable(filter,party,eris,inside,path(inside,true,start,door,inside)),
                        "An intervening head obstruction invalidates the same entrance");
                var a = start.east();
                var b = start.east(2);
                var c = start.east(3);
                h.assertTrue(usable(filter,party,eris,c,path(c,true,start,a,b,c)),
                        "Complete short approach on loaded foot cells");
                for (int distance : new int[]{4,23,24,25}) {
                    var goal = start.east(distance);
                    boolean accepted = usable(filter,party,eris,goal,path(goal,false,start,a,b,c));
                    h.assertTrue(accepted == (distance > 24), "Same safe prefix, goal distance " + distance);
                }
                var far = start.east(25);
                h.assertFalse(usable(filter,party,eris,far,path(far,false,start,start.west())),
                        "A long route cannot make negative progress");
                h.assertFalse(usable(filter,party,eris,far,path(far,false,start)),
                        "A zero-length prefix is not progress");
                level.setBlock(b.above(),Blocks.STONE.defaultBlockState(),2);
                h.assertFalse(usable(filter,party,eris,far,path(far,false,start,a,b,c)),
                        "An obstruction still invalidates the long prefix");
                h.assertFalse(usable(filter,party,eris,c,path(c,true,start,a,b,c)),
                        "Even an advertised complete path must clear the lintel");
            }
        });
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdDoor")
    public static void passiveRecoveryIsQuietNearbyAndVisibleToTheDistantVisitor(GameTestHelper h)
            throws Exception {
        var level = h.getLevel();
        var goal = h.absolutePos(new BlockPos(2,4,7));
        var start = goal.east(6);
        // Same stuck actor-to-goal distance on both runs. Only the viewer's distance changes.
        withFloor(h, () -> {
            try (var viewer = new Visitor(level,goal.east())) {
                for (int distance : new int[]{1,11}) {
                    var p = viewer.player;
                    p.stand(goal.east(distance).getBottomCenter(),0);
                    var before = p.position();
                    long notices = p.notices(NOTICE);
                    try (var party = new MigurdParty(level,new Plan(goal,start,goal,goal))) {
                        h.assertTrue(party.show(Role.ERIS,start,Component.literal("Door recovery")),
                                "Publish the same traveller role");
                        var mob = party.actor(Role.ERIS);
                        var audience = List.of(p);
                        long now = level.getGameTime();
                        h.assertTrue(party.move(Role.ERIS,goal) && party.tickAt(audience,now)
                                && !party.settled(Role.ERIS) && mob.blockPosition().equals(start),
                                "Stalled at the start, not a successful walk");
                        // No world ticks, AI motion or direct actor placement between requests.
                        h.assertTrue(party.tickAt(audience,now+201) && party.settled(Role.ERIS,goal)
                                && mob.position().equals(goal.getBottomCenter()) && p.position().equals(before),
                                "Fallback actually happened at a valid cell without moving the viewer");
                        h.assertTrue(p.notices(NOTICE)-notices == (distance > 10 ? 1 : 0),
                                "Coordinate notice follows viewer-to-destination distance " + distance);
                        h.assertTrue(party.tickAt(audience,now+202) && party.settled(Role.ERIS,goal)
                                && p.notices(NOTICE)-notices == (distance > 10 ? 1 : 0), "No repeated notice");
                    }
                }
            }
        });
        h.succeed();
    }

    /** Synchronous GameTest fixture. Keep all live edits and movement checks inside the same callback. */
    private static void withFloor(GameTestHelper h, Runnable test) throws ReflectiveOperationException {
        var level = h.getLevel();
        var origin = h.absolutePos(new BlockPos(7,4,7));
        var saved = new LinkedHashMap<BlockPos,BlockState>();
        try {
            for (var pos : BlockPos.betweenClosed(origin.offset(-6,-1,-2),origin.offset(6,3,1))) {
                var old = level.getBlockState(pos);
                h.assertFalse(old.hasBlockEntity(), "Refuse to replace a block entity");
                saved.put(pos.immutable(),old);
                level.setBlock(pos,(pos.getY()<origin.getY() ? Blocks.STONE : Blocks.AIR).defaultBlockState(),2);
            }
            DemonMusicAdmission.check(level,DemonWorlds.Phase.OPEN,new DemonAtlas(level.getSeed()),true,test);
        } finally {
            saved.forEach((pos,state) -> level.setBlock(pos,state,2));
        }
    }

    /** CampLessonProbe records system packets. Publish just this identity for MigurdParty.present. */
    private static final class Visitor implements AutoCloseable {
        final CampLessonProbe player;
        final List<ServerPlayer> online;
        final Map<UUID,ServerPlayer> ids;
        final Map<?,?> stats, advancements;

        @SuppressWarnings("unchecked")
        Visitor(ServerLevel level, BlockPos at) {
            var list = level.getServer().getPlayerList();
            online = (List<ServerPlayer>) field(list,"players");
            ids = (Map<UUID,ServerPlayer>) field(list,"playersByUUID");
            stats = (Map<?,?>) field(list,"stats");
            advancements = (Map<?,?>) field(list,"advancements");
            player = new CampLessonProbe(level,at.getBottomCenter());
            try {
                if (ids.putIfAbsent(player.getUUID(),player) != null) throw new AssertionError("Visitor ID collision");
                online.add(player);
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        private static Object field(PlayerList list, String name) {
            try {
                var field = PlayerList.class.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(list);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("Missing isolated player list field " + name,e);
            }
        }

        @Override public void close() {
            try { player.close(); }
            finally {
                online.removeIf(p -> p == player);
                ids.remove(player.getUUID(),player);
                stats.remove(player.getUUID());
                advancements.remove(player.getUUID());
            }
        }
    }
}
