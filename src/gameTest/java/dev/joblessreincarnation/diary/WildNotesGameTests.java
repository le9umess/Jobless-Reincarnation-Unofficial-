package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.DiaryFacts.Fact;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import io.netty.buffer.Unpooled;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WildNotesGameTests {
    private static final String BATCH = "wildNotes04";
    private static final String BUG = "creature_spiral_carabid";
    private static final String PACK = "creature_pax_coyote";

    private static DiaryHistory history(ServerPlayer p) {
        return p.hasData(ModAttachments.DIARY) ? p.getData(ModAttachments.DIARY) : DiaryHistory.EMPTY;
    }

    private static DiaryHistory reload(DiaryHistory data) {
        var tag = DiaryHistory.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
        return DiaryHistory.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
    }

    private static Set<Fact> facts(DiaryHistory data, UUID world, UUID player) {
        var facts = EnumSet.noneOf(Fact.class);
        WildNotes.addFacts(facts, data, world, player);
        return facts;
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void twoReadersWallOcclusionAndOriginalWorldReceipts(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var atlas = new DemonAtlas(level.getSeed());
        var mob = ModContent.SPIRAL_CARABID.get().create(level);
        var barrier = new BlockPos(4, 2, 3);
        try (var party = new StoneTreantParty(h)) {
            var left = party.add(h.absolutePos(new BlockPos(4, 2, 1)).getBottomCenter());
            var right = party.add(h.absolutePos(new BlockPos(6, 2, 5)).getBottomCenter());
            mob.moveTo(h.absolutePos(new BlockPos(4, 2, 5)).getBottomCenter());
            h.assertTrue(level.addFreshEntity(mob), "Live creature in the same loaded level");
            DemonMusicAdmission.check(level, DemonWorlds.Phase.SEALED, atlas, true, () -> {
                WildNotes.observe(mob, null);
                h.assertTrue(history(left).wildNotes().isEmpty() && history(right).wildNotes().isEmpty(), "World still sealed");
            });
            h.setBlock(barrier, Blocks.STONE);
            h.setBlock(barrier.above(), Blocks.STONE);
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, atlas, true, () -> {
                UUID world = DemonWorlds.identity(level).orElseThrow();
                mob.setInvisible(true);
                WildNotes.observe(mob, null);
                h.assertTrue(history(right).wildNotes().isEmpty(), "Invisible creature");
                mob.setInvisible(false);
                WildNotes.observe(mob, right.getUUID());
                h.assertTrue(history(left).wildNotes().isEmpty() && history(right).memoryIds().equals(List.of(BUG)),
                        "Only the clear sightline records now, even if the reader is targeted");
                var original = reload(history(right));
                h.assertTrue(facts(original, world, right.getUUID()).equals(Set.of(Fact.CREATURE_SPIRAL_CARABID))
                        && facts(original, world, left.getUUID()).isEmpty()
                        && facts(original, UUID.randomUUID(), right.getUUID()).isEmpty(), "World and owner bound");
                var next = DiaryNodes.current(level.getServer().getResourceManager()).remember(original,
                        new DiaryFacts(Set.of(Fact.BIRTH, Fact.CREATURE_SPIRAL_CARABID), Set.of()));
                h.assertTrue(next.memoryIds().equals(List.of("birth", BUG)) && next.wildNotes().equals(original.wildNotes()),
                        "Later story updates must retain the sighting and put birth first");
                right.setData(ModAttachments.DIARY, original);
                h.setBlock(barrier, Blocks.AIR);
                h.setBlock(barrier.above(), Blocks.AIR);
                WildNotes.observe(mob, null);
                h.assertTrue(history(right) == original && history(left).memoryIds().equals(List.of(BUG)),
                        "Reloaded observation is a no-op while the other player can now see");
            });
        } finally {
            if (mob != null) mob.discard();
            h.setBlock(barrier, Blocks.AIR);
            h.setBlock(barrier.above(), Blocks.AIR);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void exactThreeDimensionalRadiusAndLivePlayersOnly(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var wolf = ModContent.PAX_COYOTE.get().create(level);
        // The test structure has a barrier roof. Keep both ends of the vertical sight ray above it.
        var column = new net.minecraft.world.level.ChunkPos(h.absolutePos(new BlockPos(4,2,4)));
        var here = column.getBlockAt(7,level.getMaxBuildHeight()-35,7).getBottomCenter();
        try (var party = new StoneTreantParty(h)) {
            var reader = party.add(here);
            var spectator = party.add(here.add(1, 0, 0));
            spectator.setGameMode(GameType.SPECTATOR);
            wolf.moveTo(here.add(0, 16.01, 0));
            h.assertTrue(level.addFreshEntity(wolf) && spectator.isSpectator(), "Live test actors");
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                WildNotes.observe(wolf, null);
                h.assertTrue(history(reader).wildNotes().isEmpty(), "Outside by one hundredth vertically");
                wolf.moveTo(here.add(0, 16, 0));
                h.assertTrue(reader.distanceToSqr(wolf) == 256 && reader.hasLineOfSight(wolf),
                        "Need an unobstructed vertical ray of exactly 16 blocks");
                WildNotes.observe(wolf, reader.getUUID());
                h.assertTrue(history(reader).memoryIds().equals(List.of(PACK)), "Exactly sixteen counts");
                wolf.moveTo(here.add(0, 0, 2));
                WildNotes.observe(wolf, null);
                h.assertTrue(history(spectator).wildNotes().isEmpty(), "No observation for a spectator");
                var saved = reload(history(reader));
                reader.setData(ModAttachments.DIARY, DiaryHistory.EMPTY);
                reader.setHealth(0);
                WildNotes.observe(wolf, null);
                h.assertTrue(history(reader).wildNotes().isEmpty(), "Dead player cannot learn a new sighting");
                reader.setHealth(reader.getMaxHealth());
                wolf.discard();
                WildNotes.observe(wolf, null);
                h.assertTrue(history(reader).wildNotes().isEmpty(), "Removed creature");
                reader.setData(ModAttachments.DIARY, saved);
                WildNotes.observe(wolf, reader.getUUID());
                h.assertTrue(history(reader) == saved, "Removed creature cannot rewrite a stored note");
            });
        } finally {
            if (wolf != null) wolf.discard();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void combatSuppressesOnlyTheToastAndCoalescesRetreat(GameTestHelper h) {
        var owner = new WildNotes.Notice();
        var peer = new WildNotes.Notice();
        owner.entry(0);
        peer.entry(0);
        owner.threat(1);
        owner.entry(8);
        owner.threat(21);
        h.assertTrue(peer.take(20, false, false) && !peer.take(40, false, false)
                && !owner.take(40, false, false), "One reader is still being chased");
        owner.threat(41);
        h.assertTrue(!owner.take(80, false, false) && !owner.take(81, false, true)
                && owner.take(100, false, false) && !owner.take(120, false, false), "One reminder after combat");
        owner.entry(140);
        owner.threat(141);
        h.assertTrue(!owner.take(160, true, false) && !owner.take(240, false, false),
                "Opening the book or replacing the reader clears deferred reminders");
        owner.entry(300);
        owner.reset();
        h.assertFalse(owner.take(360, false, false), "No replay on reconnect");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void oldDiaryAndSurveyEntriesKeepTheirOrderAndWireBounds(GameTestHelper h) {
        var table = DiaryNodes.current(h.getLevel().getServer().getResourceManager());
        var legacy = new CompoundTag();
        legacy.putBoolean("issued", true);
        h.assertValueEqual(DiaryHistory.CODEC.parse(NbtOps.INSTANCE, legacy).getOrThrow(),
                new DiaryHistory(List.of(), true), "Old NBT without the optional receipt list");
        var copied = new DiaryHistory(List.of("birth", "future:untouched", BUG, PACK), true);
        h.assertTrue(table.view(copied, new DiaryFacts(Set.of(Fact.BIRTH), Set.of())).pages().size() == 1,
                "Bare copied page names are not evidence");
        var known = new DiaryFacts(EnumSet.allOf(Fact.class), Set.of(DiaryFacts.When.VOYAGE_READY));
        var old = new DiaryHistory(List.of("birth", "future:untouched", "survey_wreck", PACK, "survey_bones", BUG), true);
        var all = table.remember(old, known);
        var view = table.view(all, known);
        var pages = view.pages();
        h.assertTrue(all.issued() && all.memoryIds().contains("future:untouched") && pages.size() == 38
                && pages.subList(28, 32).stream().map(DiarySnapshotPayload.Page::id).toList()
                .equals(List.of("survey_wreck", PACK, "survey_bones", BUG)), "Personal field order after story");
        h.assertTrue(view.advice().orElseThrow().pageId().equals(pages.getLast().id()), "Original latest-page advice");
        var wire = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var sent = new DiarySnapshotPayload(42, pages, view.advice(), true, false);
            DiarySnapshotPayload.STREAM_CODEC.encode(wire, sent);
            h.assertTrue(DiarySnapshotPayload.STREAM_CODEC.decode(wire).equals(sent) && !wire.isReadable(),
                    "All 38 pages fit the unchanged diary payload");
        } finally {
            wire.release();
        }
        for (String id : List.of("pax_coyote", "spiral_carabid", "great_tortoise", "acid_wolf")) {
            var fact = WildNotes.kind(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, id));
            var row = pages.stream().filter(p -> p.id().equals("creature_" + id)).findFirst().orElseThrow();
            String key = "diary.jobless_reincarnation.creature." + id;
            h.assertTrue(fact != null && fact.getSerializedName().equals(row.id())
                    && row.titleKey().equals(key + ".title") && row.bodyKeys().equals(List.of(key + ".body")),
                    "Exact registered id and both text keys for " + id);
        }
        h.assertTrue(WildNotes.kind(ResourceLocation.parse("other:pax_coyote")) == null
                && WildNotes.kind(ResourceLocation.parse("jobless_reincarnation:stone_treant")) == null,
                "No foreign namespace or fifth creature");
        h.succeed();
    }

    private WildNotesGameTests() {}
}
