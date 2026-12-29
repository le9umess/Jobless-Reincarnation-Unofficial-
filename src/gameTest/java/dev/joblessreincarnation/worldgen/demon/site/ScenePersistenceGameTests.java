package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Half;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Scene;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscoveryData.Change;
import dev.joblessreincarnation.worldgen.demon.site.SurveyEvidence.Origin;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ScenePersistenceGameTests {
    private static final UUID WORLD = new UUID(411, 1), A = new UUID(411, 2), B = new UUID(411, 3);
    private static Site main(String name) { return new Site(1, true, 0, 0, name, new BlockPos(8191, 74, 32)); }

    @GameTest(template = "empty")
    public static void sitesRemainSeparateWhileThePersonalDiaryStaysBounded(GameTestHelper h) {
        var d = new IslandDiscoveryData();
        var regs = h.getLevel().registryAccess();
        var other = new Site(1, false, -1, 2, "bones", new BlockPos(-14433, 81, 24011));
        for (String name : List.of("bones", "salt_fall", "hunters", "wreck", "mine")) {
            h.assertValueEqual(d.visit(WORLD, A, main(name), Origin.CURRENT), Change.COMPLETE, "First observation");
            h.assertValueEqual(d.visit(WORLD, A, main(name), Origin.CURRENT), Change.ALREADY_SEEN, "No repeat");
        }
        h.assertValueEqual(d.visit(WORLD, A, other, Origin.CURRENT), Change.COMPLETE, "Same kind on another island");
        h.assertValueEqual(d.visit(WORLD, B, other, Origin.CURRENT), Change.COMPLETE, "Another visitor");
        h.assertTrue(d.memories(WORLD, A).size() == 5 && d.memories(WORLD, B).equals(Set.of(Scene.BONES))
                && d.memories(B, A).isEmpty() && !d.knowsRuinCraft(WORLD, A, "fossil_chisel"), "No cross-owner grants");
        var saved = d.save(new CompoundTag(), regs);
        h.assertTrue(saved.getCompound("survey_1").size() == 7 && saved.getCompound("visits").isEmpty(),
                "Each place has its own key, no craft forgery");
        d = IslandDiscoveryData.load(saved, regs);
        h.assertValueEqual(d.visit(WORLD, A, other, Origin.CURRENT), Change.ALREADY_SEEN, "Restored per-site receipt");
        h.assertFalse(d.isDirty(), "A replay is read-only");
        for (var origin : List.of(Origin.LEGACY, Origin.MIXED, Origin.UNKNOWN))
            h.assertValueEqual(d.visit(WORLD, B, main("wreck"), origin), Change.UNAVAILABLE, "No new reward");
        for (var name : List.of("den", "ruins", "unknown"))
            h.assertValueEqual(d.visit(WORLD, A, main(name), Origin.CURRENT), Change.UNAVAILABLE, "No shortcut");
        h.assertValueEqual(d.save(new CompoundTag(), regs), saved, "No dirty state or phantom memory");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void aCarriedHalfCanRestoreTheCraftWithoutAnnouncingTheSurveyTwice(GameTestHelper h) {
        var spot = main("ruins");
        var d = new IslandDiscoveryData();
        d.observe(WORLD, A, spot, Half.FIRST);
        h.assertValueEqual(d.examine(WORLD, A, spot, Half.SECOND, Origin.CURRENT), Change.HALF,
                "Only one current impression so far");
        h.assertTrue(d.completed(WORLD, A, spot) && d.knowsRuinCraft(WORLD, A, "trail_boots")
                && d.memories(WORLD, A).isEmpty(), "Original design available independently");
        h.assertValueEqual(d.examine(WORLD, A, spot, Half.FIRST, Origin.CURRENT), Change.COMPLETE, "One scene");
        h.assertValueEqual(d.examine(WORLD, A, spot, Half.FIRST, Origin.CURRENT), Change.ALREADY_SEEN, "No duplicate");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void aRuinPageAlwaysNeedsTwoNewInspectionsAtOneRealSite(GameTestHelper h) {
        var data = new IslandDiscoveryData();
        var spot = main("ruins");
        var regs = h.getLevel().registryAccess();
        data.observe(WORLD, A, spot, Half.FIRST);
        data.examine(WORLD, A, spot, Half.SECOND, Origin.LEGACY);
        data.examine(WORLD, B, spot, Half.FIRST, Origin.MIXED);
        data.examine(WORLD, B, spot, Half.SECOND, Origin.MIXED);
        h.assertTrue(data.completed(WORLD, A, spot) && !data.completed(WORLD, B, spot)
                && data.memories(WORLD, A).isEmpty() && data.memories(WORLD, B).isEmpty(), "No retroactive scene");
        for (UUID p : List.of(A, B)) {
            data.examine(WORLD, p, spot, Half.SECOND, Origin.CURRENT);
            data = IslandDiscoveryData.load(data.save(new CompoundTag(), regs), regs);
            h.assertTrue(data.memories(WORLD, p).isEmpty(), "A single new impression cannot unlock a page");
            data.examine(WORLD, p, spot, Half.FIRST, Origin.CURRENT);
            h.assertValueEqual(data.memories(WORLD, p), EnumSet.of(Scene.RUINS), "First real pair");
            h.assertValueEqual(data.examine(WORLD, p, spot, Half.FIRST, Origin.CURRENT), Change.ALREADY_SEEN, "Repeat");
        }
        var copy = data.save(new CompoundTag(), regs);
        copy.getCompound("visits").getAllKeys().removeIf(key -> key.contains(A.toString()));
        data = IslandDiscoveryData.load(copy, regs);
        h.assertTrue(data.memories(WORLD, A).isEmpty() && data.memories(WORLD, B).contains(Scene.RUINS),
                "Orphaned ruin receipt hidden; unrelated owner remains intact");
        h.succeed();
    }
}
