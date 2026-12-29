package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.caves.IslandCaves;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Detached generator fixtures. No actual level chunk is requested by these tests. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CoyoteIslandGameTests {
    private static final long SEED = 945601272413284209L;
    private static final String BATCH = "coyoteIsland07";

    private static void warm(GameTestHelper h, IslandSurface surface, DemonAtlas.Island island) {
        // Test setup only. Generate the immutable plan off the owning server thread.
        var prepared = CompletableFuture.supplyAsync(() -> surface.prepareHabitat(island), Util.backgroundExecutor());
        h.assertTrue(prepared.join(), "No published habitat at " + island);
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coyoteStoryMovementKeepsOriginalBand(GameTestHelper h) {
        MigurdVillage.prepare(h.getLevel().getServer().getResourceManager());
        var atlas = new DemonAtlas(SEED);
        var surface = new IslandSurface(atlas, true, UUID.randomUUID());
        h.assertTrue(CompletableFuture.supplyAsync(surface::prepareSettlement, Util.backgroundExecutor()).join(),
                "Unpublished story layout");
        var terrain = surface.treantTerrain();
        var den = surface.coyoteDen();
        h.assertTrue(terrain != null && den != null, "Missing original story fixtures");
        var camp = atlas.marks().getFirst();
        for (int offset : new int[] {519, 520, 521, 760, 1100, 1359, 1360, 1361}) {
            for (int sign : new int[] {-1, 1}) {
                int x = camp.x() + offset * sign, z = camp.z() - 3;
                // Independent of the new island lookup, retain the old predicates even on an ocean sample.
                var c = terrain.sample(x, z);
                boolean common = StoneTreantHabitat.inBand(atlas, x, z) && CoyoteHabitat.outsideDen(den, x, z)
                        && c.blend() == 1 && !c.sea();
                boolean safe = common && !c.salt() && !c.trail() && surface.treantMarginsClear(x, z);
                boolean chase = common && StoneTreantHabitat.Margins.outsideSites(surface, x, z);
                h.assertTrue(CoyoteHabitat.safeColumn(surface, x, z) == safe
                        && CoyoteHabitat.chaseColumn(surface, x, z, false) == (chase && !c.salt())
                        && CoyoteHabitat.chaseColumn(surface, x, z, true) == chase, "Story rule drift at " + x + "," + z);
            }
        }
        var first = new BlockPos(7974, 100, -2026);
        h.assertTrue(CoyoteHabitat.safePackOn(surface, List.of(first, first.east(3), first.south(3),
                first.east(3).south(3))), "Known story pack lost at commit");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coyoteIslandColdThenDenless(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var island = atlas.wild(2, 0).orElseThrow();
        var surface = new IslandSurface(atlas, true, UUID.randomUUID());
        var probe = new BlockPos(24742, 101, 2150);
        var cp = new ChunkPos(probe);
        var level = h.getLevel();
        var registry = level.registryAccess().registryOrThrow(Registries.BIOME);
        var empty = new ProtoChunk(cp, UpgradeData.EMPTY, level, registry, null);
        var source = level.getChunkSource();
        h.assertTrue(source.getChunkNow(cp.x, cp.z) == null, "Fixture must start unloaded");
        h.assertFalse(CoyoteHabitat.safeColumn(surface, probe.getX(), probe.getZ()), "Cold movement");
        h.assertFalse(CoyoteHabitat.chaseColumn(surface, probe.getX(), probe.getZ(), true), "Cold pursuit");
        h.assertTrue(CoyoteHabitat.formationOn(surface, empty, probe, pos -> {
            throw new AssertionError("Cold layout reached the live probe");
        }).isEmpty(), "Admitted cold formation");
        h.assertTrue(surface.habitat(probe.getX(), probe.getZ()) == null, "Read warmed a cold layout");
        h.assertTrue(CoyoteHabitat.formation(level, probe, null).isEmpty(), "Unbound level borrowed a remote island");

        warm(h, surface, island);
        var place = surface.habitat(probe.getX(), probe.getZ());
        h.assertTrue(place != null && !place.story() && place.island().equals(island), "Wrong island");
        var plan = new IslandSites(atlas, place.terrain(), true);
        h.assertTrue(plan.all().stream().noneMatch(site -> site.kind() == IslandSites.Kind.DEN)
                && place.awayFromDen(probe.getX(), probe.getZ()), "Published no-den plan must allow a den check");
        h.assertFalse(CoyoteHabitat.outsideDen(null, probe.getX(), probe.getZ()), "Do not weaken the legacy null gate");
        h.assertTrue(surface.treantTerrain() == null, "Remote publication changed the main island");

        var patch = naturalSquare(h, surface, place);
        var four = patch.pads();
        var first = four.getFirst();
        h.assertTrue(CoyoteHabitat.safePackOn(surface, four), "Natural quartet did not survive admission check");
        for (var p : four) {
            h.assertTrue(CoyoteHabitat.inside(patch.chunk().getPos(), p), "Cross-chunk pad " + p);
            h.assertTrue(CoyoteHabitat.chaseColumn(surface, p.getX(), p.getZ(), false), "Dry pursuit " + p);
            for (int x = p.getX()-1; x <= p.getX()+1; x++) for (int z = p.getZ()-1; z <= p.getZ()+1; z++) {
                var column = place.terrain().sample(x, z);
                h.assertTrue(place.contains(x, z) && column.region() == IslandTerrain.Region.MESA
                        && StoneTreantHabitat.dry(column, p.getY()) && place.marginsClear(x, z),
                        "Member footprint touches foreign or unsafe column " + x + "," + z);
            }
        }
        Predicate<BlockPos> onlyFour = four::contains;
        var last = four.getLast();
        h.assertTrue(CoyoteHabitat.formationOn(surface, patch.chunk(), first,
                p -> onlyFour.test(p) && !p.equals(last)).isEmpty(), "Rejected fourth was silently replaced");
        var edge = last.east().below();
        patch.chunk().setBlockState(edge, Blocks.WATER.defaultBlockState(), false);
        h.assertTrue(CoyoteHabitat.formationOn(surface, patch.chunk(), first, onlyFour).isEmpty(),
                "Accepted water under fourth pad's outer column");
        h.assertTrue(source.getChunkNow(cp.x, cp.z) == null
                && source.getChunkNow(patch.chunk().getPos().x, patch.chunk().getPos().z) == null,
                "Detached test loaded a live chunk");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coyoteIslandDenModesAndForeignMember(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var island = atlas.wild(-2, -2).orElseThrow();
        var other = atlas.wild(2, 0).orElseThrow();
        var sites = new IslandSites(atlas, new IslandTerrain(atlas, island), true);
        var den = sites.all().stream().filter(s -> s.kind() == IslandSites.Kind.DEN).findFirst().orElseThrow();
        var on = new IslandSurface(atlas, true, UUID.randomUUID());
        var off = new IslandSurface(atlas, false, UUID.randomUUID());
        warm(h, on, island);
        warm(h, off, island);
        var place = on.habitat(den.x(), den.z());
        var disabled = off.habitat(den.x(), den.z());
        h.assertTrue(place != null && disabled != null, "Unpublished negative-coordinate habitat");
        h.assertFalse(place.awayFromDen(den.x() + 64, den.z()), "Den boundary must be inclusive");
        h.assertTrue(place.awayFromDen(den.x() + 64, den.z() + 1), "Squared distance 4097 must clear the den");
        h.assertTrue(disabled.awayFromDen(den.x(), den.z()), "Disabled construction has no active remote den");
        h.assertFalse(CoyoteHabitat.chaseColumn(on, den.x(), den.z(), true), "Shared pursuit bypassed den");
        for (var landmark : sites.all()) {
            h.assertFalse(place.outsideSites(landmark.x(), landmark.z()), "Missed " + landmark.kind());
            h.assertFalse(CoyoteHabitat.safeColumn(on, landmark.x(), landmark.z()), "Entered a protected plot");
        }
        int sea = island.x() + island.radius() + 300;
        h.assertTrue(place.terrain().sample(sea, island.z()).sea(), "Expected submerged shelf");
        h.assertFalse(CoyoteHabitat.chaseColumn(on, sea, island.z(), true), "Salt exception admitted seawater");
        h.assertFalse(CoyoteHabitat.safeColumn(on, island.x() + island.reach() - 1, island.z()), "Blend fringe");
        h.assertFalse(place.contains(other.x(), other.z()), "Wrong owner");
        warm(h, on, other);
        var local = clearSquare(on, island);
        var remote = clearSquare(on, other);
        h.assertTrue(CoyoteHabitat.safePackOn(on, local) && CoyoteHabitat.safePackOn(on, remote),
                "Both movement controls must independently be safe");
        h.assertFalse(CoyoteHabitat.safePackOn(on, List.of(local.get(0), local.get(1), local.get(2), remote.get(3))),
                "Last member borrowed a second island");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coyoteIslandBothCaveLips(GameTestHelper h) {
        // Same deterministic two-entrance fixture as IslandCavesGameTests.
        var atlas = new DemonAtlas(171L);
        var island = atlas.wild(1, -1).orElseThrow();
        var terrain = new IslandTerrain(atlas, island);
        var lips = new IslandCaves(atlas, terrain, new IslandSites(atlas, terrain, true)).entrances();
        h.assertTrue(lips.size() == 2, "Expected two natural cave lips");
        for (boolean structures : new boolean[] {false, true}) {
            var surface = new IslandSurface(atlas, structures, UUID.randomUUID());
            warm(h, surface, island);
            for (var lip : lips) {
                int x = lip.getX(), z = lip.getZ();
                var place = surface.habitat(x, z);
                h.assertTrue(place != null && !place.outsideSites(x, z) && !place.marginsClear(x, z),
                        "Missed cave lip " + lip + " structures=" + structures);
                h.assertFalse(CoyoteHabitat.chaseColumn(surface, x, z, true), "Pursuit entered cave mouth");
            }
        }
        h.succeed();
    }

    private static List<BlockPos> clearSquare(IslandSurface surface, DemonAtlas.Island island) {
        for (int x = island.x()-96; x <= island.x()+96; x+=16) {
            for (int z = island.z()-96; z <= island.z()+96; z+=16) {
                var start = new BlockPos(x, 100, z);
                var pads = CoyoteHabitat.square(start, p -> CoyoteHabitat.safeColumn(surface, p.getX(), p.getZ()));
                if (pads.size() == 4) return pads;
            }
        }
        throw new AssertionError("No dry movement control square on " + island);
    }

    private record Patch(ProtoChunk chunk, List<BlockPos> pads) {}

    private static Patch naturalSquare(GameTestHelper h, IslandSurface surface, IslandSurface.Habitat place) {
        var level = h.getLevel();
        var registry = level.registryAccess().registryOrThrow(Registries.BIOME);
        var mesa = registry.getHolderOrThrow(CoyoteHabitat.MESA);
        var other = registry.getHolderOrThrow(Biomes.PLAINS);
        var selector = new BiomeManager((x, y, z) -> surface.region(x << 2, z << 2) == IslandTerrain.Region.MESA
                ? mesa : other, BiomeManager.obfuscateSeed(SEED));
        var world = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[] {WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "registryAccess" -> level.registryAccess();
                    case "getSeed" -> SEED;
                    default -> throw new AssertionError("Unexpected world access " + method.getName());
                });
        // A bounded set of candidate chunks on the remote mesa. Read real top blocks
        // after the detached FEATURES pass; no fake platform or forced floor.
        for (var sample : List.of(new BlockPos(24742,101,2150), new BlockPos(24822,110,2486),
                new BlockPos(24806,105,2566), new BlockPos(24758,106,2534),
                new BlockPos(24758,113,2598), new BlockPos(24678,109,2598))) {
            var cp = new ChunkPos(sample);
            var chunk = new ProtoChunk(cp, UpgradeData.EMPTY, level, registry, null);
            var fill = surface.fill(chunk);
            h.assertTrue(fill != null && fill.join() == chunk, "Detached island fill");
            chunk.setPersistedStatus(ChunkStatus.CARVERS);
            h.assertTrue(surface.decorate(world, chunk), "Detached island decoration");
            chunk.setPersistedStatus(ChunkStatus.FEATURES);
            for (int x = cp.getMinBlockX()+1; x < cp.getMaxBlockX(); x++) {
                for (int z = cp.getMinBlockZ()+1; z < cp.getMaxBlockZ(); z++) {
                    var pos = new BlockPos(x, place.terrain().sample(x, z).ground()+1, z);
                    var pads = CoyoteHabitat.formationOn(surface, chunk, pos, p -> selector.getBiome(p).is(CoyoteHabitat.MESA));
                    if (pads.size() == 4) return new Patch(chunk, pads);
                }
            }
        }
        throw new AssertionError("No natural quartet on the remote mesa");
    }
}
