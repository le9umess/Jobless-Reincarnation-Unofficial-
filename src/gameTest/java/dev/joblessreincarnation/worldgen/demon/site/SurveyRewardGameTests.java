package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.keepsake.CoastMark;
import dev.joblessreincarnation.worldgen.demon.keepsake.Keepsakes;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.site.SurveyRewards.Delivery;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SurveyRewardGameTests {
    private static final String BATCH = "islandSurveyRewards";
    private static DemonAtlas.Island other(DemonAtlas atlas) {
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
            var island = atlas.wild(x, z);
            if (island.isPresent()) return island.get();
        }
        throw new AssertionError("No test island");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void complete(IslandDiscoveryData data, UUID world, UUID reader, DemonAtlas.Island island) {
        var core = List.of(site(island, "bones", -10), site(island, "wreck", 0), site(island, "mine", 10));
        for (var p : core) require(data.visit(world, reader, p, SurveyEvidence.Origin.CURRENT)
                == IslandDiscoveryData.Change.COMPLETE, "Personal observation");
        require(data.recordSurvey(world, reader, island, core), "Record the new island");
    }

    private static Site site(DemonAtlas.Island island, String kind, int dx) {
        return new Site(DemonAtlas.VERSION, island.story(), island.col(), island.row(), kind,
                new BlockPos(island.x() + dx, 80, island.z()));
    }

    private static void reload(ServerPlayer actor, CompoundTag snapshot) {
        actor.removeData(ModAttachments.SURVEY_CLAIMS);
        actor.getInventory().clearContent();
        actor.load(snapshot.copy());
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void surveyFreshRewardsUsePrivateChatAndHearthClaimUsesOverlay(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var atlas = new DemonAtlas(level.getSeed());
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(h.absolutePos(new BlockPos(2, 2, 2)).getBottomCenter());
            var guest = party.add(h.absolutePos(new BlockPos(5, 2, 2)).getBottomCenter());
            try (var ownerNotices = new Notices(player); var guestNotices = new Notices(guest)) {
                DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, atlas, true, () -> {
                    var world = DemonWorlds.identity(level).orElseThrow();
                    var data = new IslandDiscoveryData();
                    fresh(player, world, data, atlas.main());
                    ownerNotices.expect("chat:first_completed");
                    fresh(player, world, data, other(atlas));
                    ownerNotices.expect("chat:completed");
                    guestNotices.expect();

                    var bag = guest.getInventory();
                    for (int i = 0; i < bag.items.size(); i++) bag.setItem(i, new ItemStack(Items.STONE, 64));
                    fresh(guest, world, data, atlas.main());
                    guestNotices.expect("overlay:pending_short", "chat:pending");
                    require(SurveyRewards.atHearth(guest, world, data), "Full inventory still has a pending gift");
                    guestNotices.expect("overlay:pending_short");
                    bag.clearContent();
                    require(SurveyRewards.atHearth(guest, world, data) && bag.countItem(Keepsakes.lamp().asItem()) == 1,
                            "The guest's first bonus was successfully claimed");
                    guestNotices.expect("overlay:claimed");
                    require(!SurveyRewards.atHearth(guest, world, data), "No second claim");
                    guestNotices.expect();
                    ownerNotices.expect();
                });
            }
        }
        h.succeed();
    }

    // The flat GameTest generator cannot enter afterSurvey. Use a recorded island and the actual
    // issuer, including its inventory, bonus and receipt checks, without exposing a production hook.
    private static void fresh(ServerPlayer player, UUID world, IslandDiscoveryData data, DemonAtlas.Island island) {
        complete(data, world, player.getUUID(), island);
        var award = data.rewards().forIsland(world, player.getUUID(), island);
        require(award != null && SurveyClaims.read(player).status(award) == SurveyClaims.Status.OPEN, "Fresh award");
        try {
            var issue = SurveyRewards.class.getDeclaredMethod("issue", ServerPlayer.class, UUID.class,
                    IslandDiscoveryData.class, IslandSurveyBook.Award.class, boolean.class);
            issue.setAccessible(true);
            issue.invoke(null, player, world, data, award, true);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot issue survey reward", failure);
        }
    }

    private static final class Notices implements AutoCloseable {
        private static final String PREFIX = "message.jobless_reincarnation.island_discovery.";
        private final List<String> received = new ArrayList<>();
        private final ServerPlayer player;
        private final ServerGamePacketListenerImpl previous;
        private final EmbeddedChannel channel;

        Notices(ServerPlayer player) {
            this.player = player;
            previous = player.connection;
            var link = new Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(link);
            try {
                NetworkRegistry.configureMockConnection(link);
                player.connection = new ServerGamePacketListenerImpl(player.serverLevel().getServer(), link, player,
                        CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
                    @Override public void send(Packet<?> packet) { capture(packet); }
                    @Override public void send(Packet<?> packet, PacketSendListener listener) { capture(packet); }
                };
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        private void capture(Packet<?> packet) {
            if (packet instanceof ClientboundSystemChatPacket chat
                    && chat.content().getContents() instanceof TranslatableContents text
                    && text.getKey().startsWith(PREFIX))
                received.add((chat.overlay() ? "overlay:" : "chat:") + text.getKey().substring(PREFIX.length()));
        }

        void expect(String... expected) {
            require(received.equals(List.of(expected)), "Expected " + List.of(expected) + ", received " + received);
            received.clear();
        }

        @Override public void close() {
            player.connection = previous;
            channel.finishAndReleaseAll();
        }
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void surveyHeldGiftIsAtomicAndOnlyTheFirstIslandAddsLampAndMeals(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var atlas = new DemonAtlas(level.getSeed());
        var first = other(atlas);
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(h.absolutePos(new BlockPos(2, 2, 2)).getBottomCenter());
            var guest = party.add(h.absolutePos(new BlockPos(5, 2, 2)).getBottomCenter());
            var id = player.getUUID();
            var inv = player.getInventory();
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, atlas, true, () -> {
                var world = DemonWorlds.identity(level).orElseThrow();
                var d = new IslandDiscoveryData();
                complete(d, world, id, first);
                complete(d, world, id, atlas.main());
                var original = d.rewards().oldest(world, id, SurveyClaims.read(player));
                require(original != null && original.first() && original.mark() == CoastMark.of(first),
                        "The first gift is independent of whether the main island was visited first");
                require(SurveyRewards.deliver(guest, world, d, original) == Delivery.UNAVAILABLE
                        && guest.getInventory().isEmpty(), "Cannot claim another reader's gift");
                complete(d, world, guest.getUUID(), first);
                require(SurveyRewards.deliver(guest, world, d, original) == Delivery.UNAVAILABLE
                        && guest.getInventory().isEmpty(), "Even another reader with the same island needs their own record");
                var worldBefore = d.save(new CompoundTag(), level.registryAccess());
                for (int i = 0; i < inv.items.size() - 2; i++) inv.setItem(i, new ItemStack(Items.STONE, 64));
                var before = inv.items.stream().map(ItemStack::copy).toList();
                require(SurveyRewards.deliver(player, world, d, original) == Delivery.FULL, "Only two free slots");
                var notified = SurveyClaims.read(player);
                require(notified.status(original) == SurveyClaims.Status.NOTIFIED, "Remember full notice");
                require(SurveyRewards.deliver(player, world, d, original) == Delivery.FULL
                        && SurveyClaims.read(player) == notified, "No new stored notice on retry");
                for (int i = 0; i < before.size(); i++)
                    require(ItemStack.matches(inv.getItem(i), before.get(i)), "Partial payout");
                var held = player.saveWithoutId(new CompoundTag());
                d = IslandDiscoveryData.load(worldBefore, level.registryAccess());
                reload(player, held);
                var waiting = d.rewards().oldest(world, id, SurveyClaims.read(player));
                require(original.equals(waiting) && SurveyClaims.read(player).status(waiting) == SurveyClaims.Status.NOTIFIED,
                        "Keep oldest pending gift and notice across reopen");
                inv.setItem(9, ItemStack.EMPTY);
                require(SurveyRewards.deliver(player, world, d, waiting) == Delivery.GIVEN, "Successful retry");
                var paid = player.saveWithoutId(new CompoundTag());
                require(SurveyRewards.deliver(player, world, d, waiting) == Delivery.UNAVAILABLE,
                        "A stale claim must be refused before checking space");
                // Simulate a crash before the player file is saved. Rewind both receipt and inventory.
                reload(player, held);
                require(inv.countItem(Keepsakes.lamp().asItem()) == 0 && d.rewards().oldest(world, id,
                        SurveyClaims.read(player)).equals(waiting), "Old bag and receipt must roll back together");
                inv.setItem(9, ItemStack.EMPTY);
                require(SurveyRewards.deliver(player, world, d, waiting) == Delivery.GIVEN, "Older snapshot is payable once");
                reload(player, paid);
                require(inv.countItem(Keepsakes.lamp().asItem()) == 1 && inv.countItem(Keepsakes.relief().asItem()) == 1
                        && inv.countItem(DemonSupplies.get("packed_rations")) == 1, "Exactly one complete gift");
                for (var stack : inv.items) if (stack.is(Keepsakes.lamp().asItem()) || stack.is(Keepsakes.relief().asItem()))
                    require(CoastMark.of(stack) == CoastMark.of(first), "First image belongs to the actual first island");
                var next = d.rewards().oldest(world, id, SurveyClaims.read(player));
                require(next != null && !next.first() && next.mark() == CoastMark.of(atlas.main()), "Pending next island");
                inv.setItem(10, ItemStack.EMPTY);
                require(SurveyRewards.deliver(player, world, d, waiting) == Delivery.UNAVAILABLE
                        && inv.getItem(10).isEmpty(), "Old claim stays invalid even with space");
                require(SurveyRewards.deliver(player, world, d, next) == Delivery.GIVEN, "Second island needs one slot");
                require(d.rewards().oldest(world, id, SurveyClaims.read(player)) == null
                        && inv.countItem(Keepsakes.lamp().asItem()) == 1 && inv.countItem(Keepsakes.relief().asItem()) == 2
                        && inv.countItem(DemonSupplies.get("packed_rations")) == 1, "Two plaques, one bonus, no debt");
                require(worldBefore.equals(d.save(new CompoundTag(), level.registryAccess())),
                        "Claims and notices never change survey facts");
                inv.clearContent();
                require(SurveyRewards.deliver(player, world, d, waiting) == Delivery.UNAVAILABLE,
                        "No replacement after discarding");
                guest.copyAttachmentsFrom(player, true);
                require(SurveyClaims.read(guest).status(waiting) == SurveyClaims.Status.PAID,
                        "A real death copy retains the receipt");
                var own = d.rewards().oldest(world, guest.getUUID(), SurveyClaims.read(guest));
                require(own != null && SurveyClaims.read(guest).firstGift(own), "A transferred host cannot inherit another reader's reward");
            });
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void surveyFirstGiftStaysPaidEvenWhenTheWorldRollsBack(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var atlas = new DemonAtlas(level.getSeed());
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(h.absolutePos(new BlockPos(3, 2, 3)).getBottomCenter());
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, atlas, true, () -> {
                var world = DemonWorlds.identity(level).orElseThrow();
                var id = player.getUUID();
                for (var island : List.of(other(atlas), atlas.main())) {
                    var reset = new IslandDiscoveryData();
                    complete(reset, world, id, island);
                    var fresh = reset.rewards().oldest(world, id, SurveyClaims.read(player));
                    require(fresh.first() && SurveyRewards.deliver(player, world, reset, fresh) == Delivery.GIVEN,
                            "Reconstructed world issued the personal relief");
                }
                require(player.getInventory().countItem(Keepsakes.relief().asItem()) == 2
                        && player.getInventory().countItem(Keepsakes.lamp().asItem()) == 1
                        && player.getInventory().countItem(DemonSupplies.get("packed_rations")) == 1, "No repeated welcome");
            });
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void surveySameCoastDoesNotGrantOrChooseAnAmbiguousRelief(GameTestHelper h) {
        var atlas = new DemonAtlas(945601272413284209L);
        var real = other(atlas);
        var copy = new DemonAtlas.Island(real.col() - 2, real.row(), real.x() - 2 * DemonAtlas.GRID, real.z(),
                real.radius(), false, real.a(), real.b(), real.c());
        var world = UUID.randomUUID();
        var owner = UUID.randomUUID();
        var data = new IslandDiscoveryData();
        complete(data, world, owner, real);
        complete(data, world, owner, copy);
        complete(data, world, owner, atlas.main());
        require(!data.select(world, owner, CoastMark.of(real)) && data.selected(world, owner) == CoastMark.of(atlas.main()),
                "A wall piece is insufficient to choose between two similar coastlines");
        data.rewards().revisit(world, owner, real);
        require(data.selected(world, owner) == CoastMark.of(real), "A physical revisit still disambiguates");
        var tag = data.save(new CompoundTag(), h.getLevel().registryAccess());
        var entry = tag.getCompound(IslandSurveyBook.ROOT).getCompound(world + "/" + owner)
                .getCompound("completed").getCompound(IslandSurveyBook.key(real));
        entry.putString("mark", "invalid appearance");
        var damaged = IslandDiscoveryData.load(tag, h.getLevel().registryAccess());
        require(damaged.selected(world, owner) == 0 && damaged.rewards().forIsland(world, owner, real) == null,
                "Wrong receipt field types fail closed");
        require(tag.equals(damaged.save(new CompoundTag(), h.getLevel().registryAccess())), "Keep malformed data intact");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void surveyUsesActualPlannedMineAndNoOptionalIslandWithStructuresOff(GameTestHelper h) {
        MigurdVillage.prepare(h.getLevel().getServer().getResourceManager());
        var atlas = new DemonAtlas(945601272413284209L);
        var world = UUID.randomUUID();
        for (boolean structures : List.of(false, true)) {
            var surface = new IslandSurface(atlas, structures, world);
            var offered = surface.surveySites(world, atlas.main());
            var trio = IslandSurveyPlan.choose(surface.structuresEnabled(), offered);
            require(trio.size() == 3 && offered.containsAll(trio), "Trial island needs three real candidates");
            if (!structures) {
                require(trio.stream().map(Site::id).toList().equals(List.of("bones","salt_fall","ruins")),
                        "Preserve the off-structures core");
                require(surface.surveySites(world, other(atlas)).isEmpty(), "No optional island survey");
            } else {
                require(offered.stream().noneMatch(s -> s.id().equals("mine")) || trio.get(2).id().equals("mine"),
                        "Use the maintenance niche rather than skipping cold underground landmarks");
            }
            require(surface.surveySites(UUID.randomUUID(), atlas.main()).isEmpty(), "Reject same-seed foreign plans");
            var unseen = new IslandDiscoveryData();
            require(!unseen.recordSurvey(world, UUID.randomUUID(), atlas.main(), trio), "Terrain plans do not award anything");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void surveyChecksOriginalHearthAndRejectsMovedOrCopiedTags(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var atlas = new DemonAtlas(level.getSeed());
        DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, atlas, true, () -> {
            var pos = new BlockPos(atlas.marks().getFirst().x(), 75, atlas.marks().getFirst().z() - 3);
            var t = new CompoundTag();
            t.putUUID("world", DemonWorlds.identity(level).orElseThrow());
            t.putInt("atlas", DemonAtlas.VERSION);
            t.putInt("col",0); t.putInt("row",0); t.putBoolean("story", true);
            t.putLong("camp",pos.asLong()); t.putLong("chunk",new ChunkPos(pos).toLong());
            require(IslandDiscovery.originalHearth(level,pos,t), "The marked first fire is valid");
            t.putLong("camp",pos.east().asLong());
            require(!IslandDiscovery.originalHearth(level,pos.east(),t), "Sanity check the original coordinates");
            t.putLong("camp",pos.asLong());t.putUUID("world", UUID.randomUUID());
            require(!IslandDiscovery.originalHearth(level,pos,t), "Another world's hearth tag is invalid");
        });
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void surveyCorruptOrderOrCoastCannotBeCashed(GameTestHelper h) {
        var atlas = new DemonAtlas(945601272413284209L);
        var island = other(atlas);
        var w = UUID.randomUUID();
        var id = UUID.randomUUID();
        var master = new IslandDiscoveryData();
        complete(master, w, id, atlas.main());
        complete(master, w, id, island);
        var regs = h.getLevel().registryAccess();
        var wild = IslandSurveyBook.key(island);
        for (int error = 0; error < 4; error++) {
            var saved = master.save(new CompoundTag(), regs);
            var book = saved.getCompound(IslandSurveyBook.ROOT).getCompound(w + "/" + id);
            var row = book.getCompound("completed").getCompound(wild);
            switch (error) {
                case 0 -> { book.putString("first", wild); row.putInt("order", 1); }
                case 1 -> row.putLong("order", 2L);
                case 2 -> row.putInt("order", 3);
                default -> row.putInt("mark", CoastMark.of(island) ^ 1);
            }
            var data = IslandDiscoveryData.load(saved, regs);
            if (error < 3) {
                require(data.rewards().oldest(w, id, SurveyClaims.EMPTY) == null && data.selected(w, id) == 0,
                        "Corrupt first-island order is never payable");
            } else {
                require(!IslandSurveyBook.matchesAtlas(atlas, data.rewards().selection(w, id))
                        && !data.rewards().select(w, id, CoastMark.of(island) ^ 1,
                            candidate -> IslandSurveyBook.matchesAtlas(atlas, candidate))
                        && data.rewards().forIsland(w, id, island) == null, "Forged mark cannot authorize a result");
            }
            require(data.save(new CompoundTag(), regs).equals(saved), "No repair by overwriting evidence");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coastMarksFollowTheRealShoreAndDoNotDependOnWorldCoordinates(GameTestHelper h) {
        var atlas = new DemonAtlas(945601272413284209L);
        var main = atlas.main();
        for (var island : List.of(main, atlas.wild(2, -2).orElseThrow())) {
            int mark = CoastMark.of(island);
            var saved = CoastMark.data(mark).copyTag();
            require(saved.size() == 1 && CoastMark.of(Keepsakes.relief(mark)) == mark
                    && CoastMark.of(Keepsakes.lamp(mark)) == mark, "Decoration carries only the versioned appearance");
            for (int x = 0; x < 24; x++) for (int z = 0; z < 24; z++) {
                double dx = x - 11.5, dz = z - 11.5;
                boolean expected = StrictMath.hypot(dx, dz) <= 11 * island.shore(StrictMath.atan2(dz, dx)) / island.radius();
                require(CoastMark.inside(mark, x, z) == expected, "Real island silhouette");
            }
            require(!CoastMark.inside(mark, 24, 12) && !CoastMark.inside(mark, 12, -1)
                    && !CoastMark.valid(0) && !CoastMark.valid(0x02000000), "Invalid palettes stay blank");
            for (int k = 0; k < 5; k++) {
                int y = 0;
                while (y < 24 && !CoastMark.inside(mark, 4 + 4*k, y)) y++;
                require(CoastMark.ridge(mark, k) == (y <= 2 ? 0 : y <= 4 ? 1 : 2), "Lamp band column " + k);
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void surveyClaimsPreserveFutureTagsAndStayBoundToWorldAndReader(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var world = UUID.randomUUID();
        var owner = UUID.randomUUID();
        var atlas = new DemonAtlas(level.getSeed());
        var ledger = new IslandDiscoveryData();
        complete(ledger, world, owner, atlas.main());
        var reward = ledger.rewards().oldest(world, owner, SurveyClaims.EMPTY);
        try (var party = new StoneTreantParty(h)) {
            var viewer = party.add(h.absolutePos(new BlockPos(2, 2, 2)).getBottomCenter());
            var future = new CompoundTag();
            future.putString(world + "/" + owner, "unrecognized data");
            var serializer = SurveyClaims.SERIALIZER;
            var blocked = serializer.read(viewer, future, level.registryAccess());
            require(blocked.status(reward) == SurveyClaims.Status.INVALID && blocked.record(reward, true) == blocked
                    && future.equals(serializer.write(blocked, level.registryAccess())), "Never overwrite an unreadable personal entry");
            var paid = SurveyClaims.EMPTY.record(reward, true);
            var second = UUID.randomUUID();
            var elsewhere = UUID.randomUUID();
            complete(ledger, world, second, atlas.main());
            complete(ledger, elsewhere, owner, atlas.main());
            require(ledger.rewards().oldest(world, owner, paid) == null
                    && paid.firstGift(ledger.rewards().oldest(world, second, paid))
                    && paid.firstGift(ledger.rewards().oldest(elsewhere, owner, paid)), "An island can be first in each personal world");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void surveyPanelIsPublicButDoesNotGrantTheRelief(GameTestHelper h) {
        var rm = h.getLevel().getRecipeManager();
        var inputs = List.of(new ItemStack(DemonSupplies.get("carved_fragment")), new ItemStack(DemonBlocks.get("ochre_rock_bricks")));
        for (var pair : List.of(inputs, inputs.reversed())) {
            var grid = CraftingInput.of(2, 1, pair);
            var output = rm.getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, grid, h.getLevel())
                    .orElseThrow().value().assemble(grid, h.getLevel().registryAccess());
            require(ItemStack.matches(new ItemStack(DemonBlocks.get("spiral_wall_panel")), output), "Public panel recipe");
        }
        var pattern = CraftingInput.of(1, 2, List.of(new ItemStack(DemonSupplies.get("afterglow_flake")),
                new ItemStack(DemonBlocks.get("spiral_wall_panel"))));
        require(rm.byKey(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "island_relief")).isPresent()
                && rm.getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, pattern, h.getLevel()).isEmpty(),
                "Cannot create relief from a raw machine grid");
        h.succeed();
    }

    private SurveyRewardGameTests() {}
}
