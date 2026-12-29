package dev.joblessreincarnation.worldgen.demon.village;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The actual first FEATURES request must construct the village, including when it is at the faraway fire. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IslandSurfaceVillageGameTests {
    private static final UUID WORLD = UUID.fromString("21400000-0000-4000-8000-000000000115");

    @GameTest(template = "empty")
    public static void seed115CampFirstBuildsTheVillageWithOrWithoutStructures(GameTestHelper h) throws IOException {
        exercise(h, 115L);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void theKnownGoodCampKeepsItsOriginalMeetingAndReceipts(GameTestHelper h) throws IOException {
        exercise(h, 945601272413284209L);
        h.succeed();
    }

    private static ProtoChunk decorate(GameTestHelper h, IslandSurface surface, BlockPos position) {
        var level = h.getLevel();
        var chunk = new ProtoChunk(new ChunkPos(position), UpgradeData.EMPTY, level,
                level.registryAccess().registryOrThrow(Registries.BIOME), null);
        var generation = surface.fill(chunk);
        h.assertTrue(generation != null && generation.join() == chunk, "Real island NOISE at " + position);
        chunk.setPersistedStatus(ChunkStatus.CARVERS);
        h.assertTrue(surface.decorate(level, chunk), "Real island FEATURES at " + position);
        chunk.setPersistedStatus(ChunkStatus.FEATURES);
        return chunk;
    }

    private static void exercise(GameTestHelper h, long seed) throws IOException {
        var resources = h.getLevel().getServer().getResourceManager();
        MigurdVillage.prepare(resources);
        var atlas = new DemonAtlas(seed);
        var terrain = new IslandTerrain(atlas, atlas.main());
        var start = atlas.marks().getFirst();
        var end = atlas.marks().get(1);
        var fire = new BlockPos(start.x(), terrain.sample(start.x(), start.z()).ground() + 1, start.z() - 3);
        var square = new BlockPos(end.x(), terrain.sample(end.x(), end.z()).ground() + 1, end.z());
        h.assertValueEqual(square, seed == 115L ? new BlockPos(-3442, 97, 7803) : new BlockPos(7988, 97, -3047),
                "The same atlas must keep its village");
        for (boolean structures : List.of(true, false)) {
            var surface = new IslandSurface(atlas, structures, WORLD);
            // No footprint query or independent village construction before this first decoration.
            var camp = decorate(h, surface, fire);
            h.assertTrue(camp.getBlockState(fire).is(DemonBlocks.get("camp_stone_hearth"))
                    && camp.hasData(ModAttachments.ISLAND_FEATURES), "Original fire and stamped camp");
            var stamp = camp.getData(ModAttachments.ISLAND_FEATURES);
            h.assertTrue(stamp.hasUUID("world") && WORLD.equals(stamp.getUUID("world"))
                    && stamp.getLong("chunk") == camp.getPos().toLong() && stamp.getLong("camp") == fire.asLong(),
                    "No silent skip of the camp receipt");
            var cached = surface.caches(fire);
            h.assertTrue(cached != null && !surface.footprints(start.x(), start.z()).isEmpty(), "Camp survey");
            var centre = decorate(h, surface, square);
            h.assertTrue(centre.getBlockState(square.below()).isCollisionShapeFullBlock(centre, square.below())
                    && centre.getBlockState(square).isAir() && centre.getBlockState(square.above()).isAir()
                    && centre.getBlockState(square.above(2)).isAir(), "A clear meeting floor");
            h.assertTrue(surface.caches(square) == cached && surface.caches(fire) == cached,
                    "The same island must retain its features across requests");

            // An exception swallowed by simply disabling the village must not pass this regression.
            VillageKit kit;
            try (var reader = resources.openAsReader(ResourceLocation.fromNamespaceAndPath(
                    JoblessReincarnation.MOD_ID, "demon/village/kit.json"))) {
                kit = VillageKit.read(reader);
            }
            var built = new MigurdPlan(atlas, terrain, kit).plan();
            h.assertTrue(new HashSet<>(built.doors()).size() == 12, "Twelve distinct approaches");
            var roof = built.edits().stream().filter(edit -> edit.code() == 'H').findFirst().orElseThrow().pos();
            var tile = new BlockPos(roof.x(), roof.y(), roof.z());
            var house = decorate(h, surface, tile);
            h.assertTrue(house.getBlockState(tile).is(DemonBlocks.get("giant_shell_ridge")), "A real roof was written");
            h.assertTrue(surface.caches(tile) == cached, "No second feature set for the roof");
        }
    }
}
