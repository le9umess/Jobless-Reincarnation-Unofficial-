package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Half;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscoveryData.Change;
import dev.joblessreincarnation.worldgen.demon.site.SurveyEvidence.Origin;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.util.HashMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SurveyPromptGameTests {
    private static final String BATCH = "surveyPrompt04";
    private static final UUID WORLD = new UUID(70, 1), A = new UUID(70, 2), B = new UUID(70, 3);
    private static final Site RUIN = new Site(DemonAtlas.VERSION, true, 0, 0, "ruins", new BlockPos(101, 90, 200));
    private static final Site BONES = new Site(DemonAtlas.VERSION, true, 0, 0, "bones", new BlockPos(190, 80, 190));

    @GameTest(template = "empty", batch = BATCH)
    public static void cooldownIsPerOwnerAndSiteAndProtectsOriginalFeedback(GameTestHelper h) {
        var timer = new SurveyPrompt.Window();
        timer.sent(A, RUIN, 10);
        h.assertTrue(timer.ready(B, RUIN, 10) && !timer.ready(A, BONES, 69) && timer.ready(A, BONES, 70),
                "Other players are independent and the owner's overlay has sixty ticks");
        timer.sent(A, BONES, 70);
        var same = new Site(RUIN.layoutVersion(), true, 0, 0, "ruins", RUIN.origin().immutable());
        h.assertTrue(!timer.ready(A, same, 209) && timer.ready(A, same, 210) && !timer.ready(A, BONES, 210),
                "Switching targets or seals cannot shorten this site's 200 ticks");
        timer.protect(A, 210);
        h.assertTrue(!timer.ready(A, RUIN, 269) && timer.ready(A, RUIN, 270) && timer.ready(A, BONES, 270),
                "Feedback from a click arriving just as the timer expires takes priority");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void oneSurveyHalfRemainsAfterSaveRegardlessOfOldCrafts(GameTestHelper h) {
        for (Half first : Half.values()) {
            var data = new IslandDiscoveryData();
            Half other = first == Half.FIRST ? Half.SECOND : Half.FIRST;
            data.observe(WORLD, A, RUIN, first);
            data.observe(WORLD, A, RUIN, other);
            h.assertTrue(data.completed(WORLD, A, RUIN) && data.needsSurvey(WORLD, A, RUIN, first)
                    && data.needsSurvey(WORLD, A, RUIN, other), "Old craft alone cannot stand for a survey");
            h.assertTrue(data.examine(WORLD, A, RUIN, first, Origin.CURRENT) == Change.HALF, "Real first half");
            var saved = data.save(new CompoundTag(), h.getLevel().registryAccess());
            var back = IslandDiscoveryData.load(saved, h.getLevel().registryAccess());
            h.assertTrue(!back.needsSurvey(WORLD, A, RUIN, first) && back.needsSurvey(WORLD, A, RUIN, other)
                    && back.needsSurvey(WORLD, B, RUIN, first) && !back.needsSurvey(WORLD, A, RUIN, null)
                    && !back.isDirty() && back.save(new CompoundTag(), h.getLevel().registryAccess()).equals(saved),
                    "The same seal stays quiet, the other remains visible, and lookups never write");
            h.assertTrue(back.examine(WORLD, A, RUIN, other, Origin.CURRENT) == Change.COMPLETE
                    && !back.needsSurvey(WORLD, A, RUIN, first) && !back.needsSurvey(WORLD, A, RUIN, other),
                    "No more prompts after the second seal");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void surveyReadsOnlyTheExactSceneAndFailsClosedForDamagedBits(GameTestHelper h) {
        var data = new IslandDiscoveryData();
        var remote = new Site(DemonAtlas.VERSION, false, -2, 0, "bones", new BlockPos(-24458, 85, 538));
        h.assertTrue(data.needsSurvey(WORLD, A, BONES, null)
                && data.visit(WORLD, A, BONES, Origin.CURRENT) == Change.COMPLETE, "New ordinary scene");
        var tag = data.save(new CompoundTag(), h.getLevel().registryAccess());
        var loaded = IslandDiscoveryData.load(tag, h.getLevel().registryAccess());
        h.assertTrue(!loaded.needsSurvey(WORLD, A, BONES, null) && loaded.needsSurvey(WORLD, A, remote, null)
                && loaded.needsSurvey(WORLD, B, BONES, null) && loaded.needsSurvey(B, A, BONES, null),
                "The same kind on another island and another reader or world remain independent");
        var entries = tag.getCompound("survey_1");
        entries.putByte(entries.getAllKeys().iterator().next(), (byte)1);
        h.assertFalse(IslandDiscoveryData.load(tag, h.getLevel().registryAccess()).needsSurvey(WORLD, A, BONES, null),
                "An ordinary scene with only half a bitmask cannot be recorded");
        var ruins = new IslandDiscoveryData();
        ruins.examine(WORLD, A, RUIN, Half.SECOND, Origin.CURRENT);
        var damaged = ruins.save(new CompoundTag(), h.getLevel().registryAccess());
        damaged.put("visits", new CompoundTag());
        h.assertFalse(IslandDiscoveryData.load(damaged, h.getLevel().registryAccess()).needsSurvey(WORLD, A, RUIN, Half.FIRST),
                "A scene half without the underlying visit is not eligible");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void promptAndClickUseTheSamePanelAndApproach(GameTestHelper h) {
        var atlas = new DemonAtlas(945601272413284209L);
        var terrain = new IslandTerrain(atlas, atlas.main());
        var sites = new IslandSites(atlas, terrain, false);
        var ruin = sites.all().stream().filter(s -> s.kind() == IslandSites.Kind.RUINS).findFirst().orElseThrow();
        var layout = LandmarkPlot.plan(atlas, terrain, sites, ruin);
        var blocks = new Plot();
        layout.chunks().values().forEach(c -> c.edits().forEach(e -> blocks.states.put(e.pos(), e.state())));
        var fp = layout.footprint();
        for (var half : Half.values()) {
            var anchor = fp.anchors().stream().filter(a -> a.name().equals(half.anchor)).findFirst().orElseThrow();
            var feet = Vec3.atBottomCenterOf(anchor.feet());
            var target = anchor.target();
            h.assertTrue(IslandDiscovery.reachableSeal(fp, target, feet, blocks) == half
                    && IslandDiscovery.reachableSeal(fp, target, feet.add(3.01, 0, 0), blocks) == null,
                    "The original three-block approach is required");
            var copy = blocks.states.get(target);
            blocks.states.put(target.above(8), copy);
            h.assertTrue(IslandDiscovery.reachableSeal(fp, target.above(8), feet, blocks) == null, "A copied panel");
            blocks.states.put(target, Blocks.AIR.defaultBlockState());
            h.assertTrue(IslandDiscovery.reachableSeal(fp, target, feet, blocks) == null, "A missing panel");
            blocks.states.put(target, copy);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void firstOutlineAndNearerEntitiesWinAndDialogueSuppressesOnlyOwner(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h)) {
            var feet = h.absolutePos(new BlockPos(4, 2, 1));
            var owner = party.add(Vec3.atBottomCenterOf(feet));
            owner.setYHeadRot(90); // stale animation pose must not turn the server ray
            owner.setYRot(0);
            owner.setXRot(0);
            var start = BlockPos.containing(owner.getEyePosition());
            var target = start.south(4);
            var blocks = new Plot();
            blocks.states.put(target, Blocks.STONE.defaultBlockState());
            var hit = SurveyPrompt.trace(owner, blocks);
            h.assertTrue(hit != null && target.equals(hit.getBlockPos()) && !SurveyPrompt.occluded(owner, hit),
                    "A reachable unobstructed block");
            blocks.states.put(start.south(2), Blocks.GLASS.defaultBlockState());
            var nearer = SurveyPrompt.trace(owner, blocks);
            h.assertTrue(nearer != null && nearer.getBlockPos().equals(start.south(2)), "No prompt through glass");
            blocks.states.clear();
            blocks.states.put(start.south(6), Blocks.STONE.defaultBlockState());
            h.assertTrue(SurveyPrompt.trace(owner, blocks) == null, "Outside survival reach");
            var visitor = party.add(Vec3.atBottomCenterOf(feet.south(2)));
            h.assertTrue(SurveyPrompt.occluded(owner, hit), "Pickable player in front of the target");
            var turn = NpcDialogues.personal(owner, Component.literal("QA"), Component.literal("Inspect"),
                    new NpcDialogues.Option(Component.literal("Close"), () -> {}));
            try {
                h.assertTrue(turn != null && turn.open() && !SurveyPrompt.idle(owner) && SurveyPrompt.idle(visitor),
                        "One reader does not block another");
            } finally {
                if (turn != null) turn.dismiss();
            }
            h.assertTrue(SurveyPrompt.idle(owner), "Dialogue closed");
        }
        h.succeed();
    }

    private static final class Plot implements BlockGetter {
        final HashMap<BlockPos, BlockState> states = new HashMap<>();
        @Override public BlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.defaultBlockState()); }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public @Nullable BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public int getMinBuildHeight() { return -64; }
        @Override public int getHeight() { return 384; }
    }

    private SurveyPromptGameTests() {}
}
