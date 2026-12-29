package dev.joblessreincarnation.encounter.coyote;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real blocks and indexed actors, no fight, no server ticks or persistent den state. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DenReachGameTests {
    private static final String BATCH = "denReach02";

    private static final class Pad implements AutoCloseable {
        final ServerLevel w;
        final GameTestHelper h;
        final BlockPos c;
        final List<PaxCoyoteEntity> pack = new ArrayList<>();
        final Set<BlockPos> edited = new HashSet<>();

        Pad(GameTestHelper h) {
            this.h = h;
            w = h.getLevel();
            var chunk = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
            c = new BlockPos(chunk.getMinBlockX()+7, w.getMaxBuildHeight()-20, chunk.getMinBlockZ()+7);
        }

        void install() {
            h.assertTrue(NpcLoadedChunks.ready(w, AABB.ofSize(c.getCenter(), 12, 8, 12))
                    && w.isPositionEntityTicking(c), "Isolated hot column required");
            for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) put(x,-1,z,Blocks.STONE);
        }

        void put(int x, int y, int z, Block block) {
            var p = c.offset(x,y,z);
            if (!edited.contains(p)) {
                h.assertTrue(w.getBlockState(p).isAir() && w.getBlockEntity(p) == null, "Occupied test site");
                edited.add(p);
            }
            w.setBlock(p, block.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            h.assertTrue(w.getBlockState(p).is(block), "Missing test block at " + p);
        }

        void wall() {
            for (int z=-5; z<=5; z++) for (int y=0; y<2; y++) put(0,y,z,Blocks.STONE);
        }

        void open(int z) {
            put(0,0,z,Blocks.AIR);
            put(0,1,z,Blocks.AIR);
        }

        Vec3 at(int x, int y, int z) { return c.offset(x,y,z).getBottomCenter(); }

        PaxCoyoteEntity wolf(int x, int z, boolean founder) {
            var wolf = ModContent.PAX_COYOTE.get().create(w);
            pack.add(wolf);
            wolf.moveTo(at(x,0,z), 0, 0);
            EventHooks.finalizeMobSpawn(wolf, w, w.getCurrentDifficultyAt(wolf.blockPosition()), MobSpawnType.COMMAND, null);
            if (founder) {
                wolf.getAttribute(Attributes.SCALE).setBaseValue(1.10);
                wolf.refreshDimensions();
                wolf.moveTo(at(x,0,z), 0, 0);
            }
            wolf.setOnGround(true);
            h.assertTrue(w.addFreshEntity(wolf) && w.getEntity(wolf.getUUID()) == wolf, "Missing wolf");
            h.assertTrue((wolf.getBbWidth()>1) == founder, "Real founder clearance required");
            return wolf;
        }

        void expect(String label, List<ServerPlayer> fighters, PaxCoyoteEntity... wanted) {
            var expected = new HashSet<UUID>();
            for (var wolf : wanted) expected.add(wolf.getUUID());
            var positions = pack.stream().map(Entity::position).toList();
            var result = DenReach.reachable(w, c, pack, fighters);
            h.assertTrue(result.equals(expected), label + " expected " + expected + ", got " + result);
            h.assertTrue(positions.equals(pack.stream().map(Entity::position).toList()), "Reach must not move actors");
        }

        @Override public void close() {
            for (var wolf : pack) if (!wolf.isRemoved()) wolf.discard();
            for (var p : edited) w.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void doorwayAndDetourDependOnCurrentWolfWidth(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h); var pad = new Pad(h)) {
            pad.install();
            var player = party.add(pad.at(4,0,0));
            var small = pad.wolf(-4,-1,false);
            var large = pad.wolf(-4,1,true);
            pad.expect("Flat field",List.of(player),small,large);
            pad.wall();
            pad.expect("Solid wall",List.of(player));
            pad.open(3);
            pad.expect("One-wide side door",List.of(player),small);
            pad.open(2);
            pad.expect("Two-wide detour",List.of(player),small,large);
            pad.put(0,0,2,Blocks.STONE);
            pad.put(0,1,2,Blocks.STONE);
            pad.put(0,0,3,Blocks.STONE);
            pad.put(0,1,3,Blocks.STONE);
            pad.expect("No stale path after wall repaired",List.of(player));
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void roofOrPillarNeedsActualSteps(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h); var pad = new Pad(h)) {
            pad.install();
            var player = party.add(pad.at(3,2,0));
            var wolf = pad.wolf(-2,0,false);
            pad.put(3,0,0,Blocks.STONE);
            pad.put(3,1,0,Blocks.STONE);
            pad.expect("Two-block isolated pillar",List.of(player));
            for (int x=2;x<=4;x++) for (int z=-1;z<=1;z++) pad.put(x,1,z,Blocks.STONE);
            pad.expect("Roof over open space",List.of(player));
            pad.put(0,0,0,Blocks.STONE_SLAB);
            pad.put(1,0,0,Blocks.STONE);
            pad.put(2,1,0,Blocks.STONE_SLAB);
            pad.put(2,0,0,Blocks.STONE);
            pad.expect("Half-height stepped approach",List.of(player),wolf);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void emptyGroundAndDeepPitAreNotSightLines(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h); var pad = new Pad(h)) {
            pad.install();
            var player = party.add(pad.at(4,0,0));
            var wolf = pad.wolf(-4,0,false);
            for (int z=-5;z<=5;z++) pad.put(0,-1,z,Blocks.AIR);
            var founder = pad.wolf(-4,2,true);
            pad.expect("Open cliff with eye contact",List.of(player));
            pad.put(0,-1,2,Blocks.STONE);
            pad.expect("Single intact bridge",List.of(player),wolf,founder);
            founder.discard();
            pad.put(4,-1,0,Blocks.AIR);
            pad.put(4,-3,0,Blocks.STONE);
            player.moveTo(pad.at(4,-2,0));
            pad.expect("No two-block drop into a trap",List.of(player));
            pad.put(3,-1,0,Blocks.AIR);
            pad.put(3,-2,0,Blocks.STONE);
            pad.expect("Safe two-step descent",List.of(player),wolf);
            pad.put(3,-1,0,Blocks.WATER);
            pad.expect("Wet passage",List.of(player));
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void movingOverAStepRequiresHeadClearanceOnBothSides(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h); var pad = new Pad(h)) {
            pad.install();
            var player = party.add(pad.at(4,0,0));
            var wolf = pad.wolf(-4,0,false);
            pad.wall();
            pad.put(0,1,0,Blocks.AIR);
            pad.put(-1,2,0,Blocks.STONE);
            pad.expect("Head strikes lip during rise",List.of(player));
            pad.put(-1,2,0,Blocks.AIR);
            pad.expect("One-block rise",List.of(player),wolf);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void individualWolfResultsUseOnlyLiveFighters(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h); var pad = new Pad(h)) {
            pad.install();
            var a = party.add(pad.at(4,0,0));
            var b = party.add(pad.at(-4,0,2));
            var left = pad.wolf(-4,1,false);
            var right = pad.wolf(2,0,false);
            pad.wall();
            var fake = new FakePlayer(pad.w, new GameProfile(UUID.randomUUID(), "DenVisitor"));
            fake.setPos(pad.at(-3,0,1));
            pad.expect("One live fighter, one fake",List.of(a,fake),right);
            pad.expect("Two sides independently reachable",List.of(a,b),left,right);
            b.getAbilities().invulnerable = true;
            pad.expect("Ineligible visitor",List.of(a,b),right);
            b.getAbilities().invulnerable = false;
            pad.w.removePlayerImmediately(b, Entity.RemovalReason.DISCARDED);
            pad.expect("Detached participant",List.of(a,b),right);
            right.discard();
            pad.expect("Removed wolf cannot reset the timer",List.of(a,b));
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void boundaryAndColdCentreDoNotPullChunks(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h); var pad = new Pad(h)) {
            pad.install();
            var player = party.add(pad.at(1,0,0));
            var wolf = pad.wolf(0,0,false);
            var mid = pad.c.getBottomCenter();
            h.assertTrue(DenReach.inside(pad.c, mid.add(18,7,0)) && !DenReach.inside(pad.c, mid.add(18.001,0,0))
                    && !DenReach.inside(pad.c, mid.add(0,-7.001,0)), "Exact radial and vertical limits");
            pad.expect("Immediate bite",List.of(player),wolf);
            pad.put(0,-1,0,Blocks.AIR);
            pad.expect("No support at the wolf, even at contact distance",List.of(player));
            pad.put(0,-1,0,Blocks.STONE);
            player.moveTo(pad.at(1,8,0));
            pad.expect("Standing outside the vertical window",List.of(player));
            var cold = pad.c.offset(16384,0,-16384);
            var source = pad.w.getChunkSource();
            h.assertTrue(source.getChunkNow(cold.getX()>>4, cold.getZ()>>4) == null, "Expected cold control");
            h.assertTrue(DenReach.reachable(pad.w,cold,pad.pack,List.of(player)).isEmpty(), "Not this arena");
            h.assertTrue(source.getChunkNow(cold.getX()>>4, cold.getZ()>>4) == null, "No cold acquisition");
        }
        h.succeed();
    }

    private DenReachGameTests() {}
}
