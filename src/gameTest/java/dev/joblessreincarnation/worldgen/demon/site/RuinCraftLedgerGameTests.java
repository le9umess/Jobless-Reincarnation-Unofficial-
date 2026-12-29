package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Half;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscoveryData.Change;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Pure SavedData checks. No open voyage, generated chunk, chest, attachment or player save. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RuinCraftLedgerGameTests {
    private static final UUID WORLD = UUID.fromString("66a05610-12e7-4ccf-89c5-52980ee0ec80");
    private static final UUID READER = UUID.fromString("69abe310-baf7-4068-a8db-e8bef7d5e1f6");
    private static final UUID GUEST = new UUID(READER.getMostSignificantBits(), READER.getLeastSignificantBits() + 1);
    private static final UUID ELSEWHERE = new UUID(WORLD.getMostSignificantBits() + 1, WORLD.getLeastSignificantBits());
    private static final BlockPos FIRST = new BlockPos(-7912, 91, 845);
    private static final Site MAIN = new Site(1, true, 0, 0, "ruins", FIRST);
    private static final Site WILD = new Site(1, false, -2, 3, "ruins", new BlockPos(-24605, 87, 37621));

    private static CompoundTag legacy(CompoundTag entries) {
        var tag = new CompoundTag();
        tag.putInt("format", 1);
        tag.put("visits", entries);
        return tag;
    }

    private static boolean pattern(IslandDiscoveryData data, Site site) {
        return data.knowsIslandPattern(WORLD, READER, site.layoutVersion(), site.main(),
                site.islandColumn(), site.islandRow());
    }

    private static void crafts(GameTestHelper h, IslandDiscoveryData data, boolean expected) {
        for (String id : List.of("fossil_chisel", "trail_boots")) {
            h.assertTrue(data.knowsRuinCraft(WORLD, READER, id) == expected, "Both designs follow the same proof: " + id);
            h.assertTrue(!data.knowsRuinCraft(WORLD, GUEST, id) && !data.knowsRuinCraft(ELSEWHERE, READER, id),
                    "All 128 bits of both UUIDs matter");
        }
        for (String other : List.of("", "island_relief", "spiral_wall_panel", "wolf_fang_dagger", "tortoise_maul",
                "tortoise_shield", "tortoise_cuirass", "coyote_seal_chest", "other:trail_boots", "TRAIL_BOOTS"))
            h.assertTrue(!data.knowsRuinCraft(WORLD, READER, other), "No permission by default: " + other);
    }

    @GameTest(template = "empty")
    public static void devTwoVisitsAloneRestoreCraftsWithoutRevisitingThePanels(GameTestHelper h) {
        var registries = h.getLevel().registryAccess();
        var entries = new CompoundTag();
        // Write the historical wire format directly. Do not use observe() to manufacture migration success.
        String suffix = "/1/main/0/0/ruins/" + FIRST.asLong();
        entries.putByte(WORLD + "/" + READER + suffix, (byte) 3);
        entries.putByte(WORLD + "/" + GUEST + suffix, (byte) 1);
        entries.putByte(ELSEWHERE + "/" + READER + suffix, (byte) 2);
        var tag = legacy(entries);
        tag.putString("extension", "preserve me");
        var source = tag.copy();
        var data = IslandDiscoveryData.load(tag, registries);
        entries.remove(WORLD + "/" + READER + suffix);
        crafts(h, data, true);
        h.assertTrue(pattern(data, MAIN) && !pattern(data, WILD)
                && !data.knowsIslandPattern(WORLD, GUEST, 1, true, 0, 0)
                && !data.knowsIslandPattern(ELSEWHERE, READER, 1, true, 0, 0)
                && !data.knowsIslandPattern(WORLD, READER, 2, true, 0, 0), "Only the source island is remembered");
        h.assertTrue(data.completed(WORLD, READER, MAIN)
                && data.observe(WORLD, READER, MAIN, Half.SECOND) == Change.ALREADY_SEEN
                && !data.isDirty(), "Indexing and repeat inspection write no new entitlement");
        var saved = data.save(new CompoundTag(), registries);
        h.assertValueEqual(saved, source, "Unchanged dev2 payload including unknown fields");
        saved.getCompound("visits").remove(WORLD + "/" + GUEST + suffix);
        h.assertTrue(data.observe(WORLD, GUEST, MAIN, Half.SECOND) == Change.COMPLETE,
                "Another player's half survives and cannot be changed through a returned tag");
        h.assertTrue(data.knowsRuinCraft(WORLD, GUEST, "trail_boots") && data.isDirty(), "New completion is immediate");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void aFirstTimeLegacyReaderCanFinishTheTextButCannotUnlockOrCombine(GameTestHelper h) {
        var data = new IslandDiscoveryData();
        var kind = SurveyEvidence.Origin.LEGACY;
        h.assertValueEqual(data.examine(WORLD, READER, MAIN, Half.FIRST, kind), Change.HALF, "Read one old panel");
        data = IslandDiscoveryData.load(data.save(new CompoundTag(), h.getLevel().registryAccess()), h.getLevel().registryAccess());
        h.assertValueEqual(data.examine(WORLD, READER, MAIN, Half.SECOND, kind), Change.COMPLETE, "Read remaining text");
        h.assertFalse(data.completed(WORLD, READER, MAIN) || pattern(data, MAIN), "No transferable legacy completion");
        crafts(h, data, false);
        h.assertValueEqual(data.examine(WORLD, READER, MAIN, Half.FIRST, kind), Change.ALREADY_SEEN, "No repeated hint");
        h.assertValueEqual(data.examine(WORLD, READER, MAIN, Half.SECOND, SurveyEvidence.Origin.CURRENT), Change.HALF,
                "Text on its own cannot grant either half");
        crafts(h, data, false);
        h.assertValueEqual(data.examine(WORLD, READER, MAIN, Half.FIRST, SurveyEvidence.Origin.MIXED),
                Change.ALREADY_SEEN, "Mixed observations do not advance personal knowledge");
        crafts(h, data, false);
        h.assertValueEqual(data.examine(WORLD, READER, MAIN, Half.FIRST, SurveyEvidence.Origin.CURRENT),
                Change.COMPLETE, "Two current halves, same owner");
        crafts(h, data, true);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void oldHalfIsResumableAtItsOwnRuinButAnotherReaderCannotUseIt(GameTestHelper h) {
        var data = new IslandDiscoveryData();
        data.observe(WORLD, READER, MAIN, Half.SECOND);
        var saved = data.save(new CompoundTag(), h.getLevel().registryAccess());
        data = IslandDiscoveryData.load(saved, h.getLevel().registryAccess());
        h.assertValueEqual(data.examine(WORLD, GUEST, MAIN, Half.FIRST, SurveyEvidence.Origin.LEGACY),
                Change.HALF, "Independent old visit");
        h.assertValueEqual(data.examine(WORLD, READER, MAIN, Half.FIRST, SurveyEvidence.Origin.UNKNOWN),
                Change.UNAVAILABLE, "Unverified visit denied");
        crafts(h, data, false);
        h.assertValueEqual(data.examine(WORLD, READER, MAIN, Half.FIRST, SurveyEvidence.Origin.LEGACY),
                Change.COMPLETE, "Prior holder only");
        crafts(h, data, true);
        h.assertTrue(pattern(data, MAIN) && !pattern(data, WILD), "Original island only");
        h.assertValueEqual(data.examine(WORLD, GUEST, MAIN, Half.SECOND, SurveyEvidence.Origin.LEGACY),
                Change.COMPLETE, "Second reader receives text only");
        crafts(h, data, true);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void oppositeHalvesAtDifferentOriginsDoNotCombine(GameTestHelper h) {
        var provider = h.getLevel().registryAccess();
        var data = new IslandDiscoveryData();
        var neighbour = new Site(1, true, 0, 0, "ruins", FIRST.east());
        h.assertTrue(data.observe(WORLD, READER, MAIN, Half.SECOND) == Change.HALF
                && data.observe(WORLD, READER, neighbour, Half.FIRST) == Change.HALF
                && data.observe(WORLD, READER, WILD, Half.FIRST) == Change.HALF, "Each distinct point starts partial");
        crafts(h, data, false);
        data = IslandDiscoveryData.load(data.save(new CompoundTag(), provider), provider);
        crafts(h, data, false);
        h.assertTrue(!pattern(data, MAIN) && !pattern(data, WILD), "No cross-origin pattern");
        h.assertTrue(data.observe(WORLD, READER, WILD, Half.SECOND) == Change.COMPLETE, "Wild island can teach first");
        crafts(h, data, true);
        h.assertTrue(pattern(data, WILD) && !pattern(data, MAIN)
                && !data.knowsIslandPattern(WORLD, READER, 1, false, 3, -2)
                && !data.knowsIslandPattern(WORLD, READER, 1, true, -2, 3), "Signed column, row and island type remain distinct");
        h.assertTrue(data.observe(WORLD, READER, MAIN, Half.FIRST) == Change.COMPLETE, "Old half is still useful");
        data = IslandDiscoveryData.load(data.save(new CompoundTag(), provider), provider);
        h.assertTrue(pattern(data, WILD) && pattern(data, MAIN) && !data.completed(WORLD, READER, neighbour),
                "Multiple patterns survive, exact completion remains site-specific");
        crafts(h, data, true);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void unknownOrNonCanonicalDiscoveryRecordsCannotGrantCrafts(GameTestHelper h) {
        var provider = h.getLevel().registryAccess();
        var entries = new CompoundTag();
        String prefix = WORLD + "/" + READER + "/";
        String good = "1/main/0/0/ruins/" + FIRST.asLong();
        for (String bad : List.of("2/main/0/0/ruins/1", "1/wild/0/0/ruins/1", "1/main/4/0/ruins/1",
                "1/unknown/0/1/ruins/1", "1/main/0/0/ruins/not_a_long", "1/main/0/0/bones/1",
                "1/main/0/0/ruins/01", "1/main/0/0/ruins/1/other", "01/main/0/0/ruins/1"))
            entries.putByte(prefix + bad, (byte) 3);
        entries.putByte(WORLD + "/1-1-1-1-1/" + good, (byte) 3);
        entries.putByte(prefix + "1/main/0/0/ruins/42", (byte) 7);
        entries.putInt(prefix + good, 3);
        var original = legacy(entries);
        original.putString("future", "opaque");
        var data = IslandDiscoveryData.load(original, provider);
        crafts(h, data, false);
        h.assertTrue(!data.knowsRuinCraft(WORLD, UUID.fromString("00000001-0001-0001-0001-000000000001"), "trail_boots")
                && !pattern(data, MAIN) && !data.knowsIslandPattern(WORLD, READER, 2, true, 0, 0),
                "Neither shortened UUIDs nor future versions are understood");
        h.assertTrue(data.observe(WORLD, READER, MAIN, Half.FIRST) == Change.UNAVAILABLE, "Do not repair invalid masks silently");
        data.observe(WORLD, READER, WILD, Half.SECOND);
        data.observe(WORLD, READER, WILD, Half.FIRST);
        crafts(h, data, true);
        var saved = data.save(new CompoundTag(), provider);
        saved.getCompound("visits").remove(prefix + "1/wild/-2/3/ruins/" + WILD.origin().asLong());
        h.assertValueEqual(saved, original, "Unknown visits and root fields survive a separate valid update");

        var future = original.copy();
        future.putInt("format", 2);
        future.getCompound("visits").putByte(prefix + good, (byte) 3);
        data = IslandDiscoveryData.load(future, provider);
        crafts(h, data, false);
        h.assertTrue(data.observe(WORLD, READER, MAIN, Half.FIRST) == Change.UNAVAILABLE
                && data.save(new CompoundTag(), provider).equals(future), "Unsupported versions remain read-only");
        h.assertTrue(DemonAtlas.VERSION == 1, "Review dev2 key migration before changing atlas versions");
        h.succeed();
    }

    private RuinCraftLedgerGameTests() {}
}
