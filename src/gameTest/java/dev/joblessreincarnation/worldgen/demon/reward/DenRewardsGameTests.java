package dev.joblessreincarnation.worldgen.demon.reward;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.reward.DenRewards.Claim;
import dev.joblessreincarnation.worldgen.demon.reward.DenRewards.Grant;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DenRewardsGameTests {
    private static final String BATCH = "denPayout03";
    private static final UUID WORLD = id(100), OTHER = id(200);
    private static final UUID A = id(1), B = id(2), C = id(3), FALLEN = id(4);
    private static final String IRON = "ochre_iron_ingot", FITTING = "ochre_fitting", PELT = "coyote_pelt";

    private DenRewardsGameTests() {}

    @GameTest(template = "empty", batch = BATCH)
    public static void denCooldownAndFourDesignsComeFromOneCommittedRound(GameTestHelper h) {
        clockAndRoster(h.getLevel().registryAccess());
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denMaterialsKeepEveryRoundAtItsOriginalChest(GameTestHelper h) {
        queues(h.getLevel().registryAccess());
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denDamagedAndForeignWorldRowsCannotCreateMoreAwards(GameTestHelper h) {
        damagedWorld(h.getLevel().registryAccess());
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denInventoryReceiptsBehindOrAheadOfTheWorldCannotReplay(GameTestHelper h) {
        receipts(h.getLevel().registryAccess());
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denRealTwoOwnersHoldAndReceiveWholePersonalBundles(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h)) {
            var owner = party.add(h.absolutePos(new BlockPos(3, 2, 3)).getBottomCenter());
            var aide = party.add(h.absolutePos(new BlockPos(5, 2, 3)).getBottomCenter());
            var viewer = party.add(h.absolutePos(new BlockPos(7, 2, 3)).getBottomCenter());
            var level = h.getLevel();
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                UUID world = DemonWorlds.identity(level).orElseThrow();
                var den = at(world, 0);
                var far = at(world, 1);
                var data = new DenWins();
                long now = level.getGameTime();
                DenRewardFixture.using(owner, data, () -> {
                    require(!DenRewards.knows(owner) && !DenRewards.won(level, owner.getUUID(), den.chest()),
                            "No entry for a fresh player");
                    var people = List.of(owner.getUUID(), aide.getUUID());
                    require(Set.copyOf(people).equals(data.win(den, id(31), people, now))
                            && Set.of().equals(data.win(far, id(32), List.of(owner.getUUID()), now)),
                            "First at one address, repeat elsewhere");
                    require(DenRewards.knows(owner) && DenRewards.knows(aide) && !DenRewards.knows(viewer),
                            "Learn immediately before material delivery, spectators get nothing");
                    require(DenRewards.won(level, owner.getUUID(), far.chest())
                            && !DenRewards.won(level, aide.getUUID(), far.chest())
                            && !DenRewards.won(level, owner.getUUID(), den.chest().east()),
                            "A chart reads the owner's exact remote chest with no loaded remote chunk");
                    require(DenRewards.cooldown(level, den) == -1
                            && DenRewards.win(level, den, id(33), people) == null
                            && DenRewards.claim(owner, den) == Claim.UNAVAILABLE
                            && DenRewards.collect(owner, den).contents().isEmpty(),
                            "A ledger entry alone does not make a copied chest an authorized interaction");
                    var spectator = DenRewards.collect(viewer, den, data);
                    require(spectator.result() == Claim.EMPTY && spectator.contents().isEmpty()
                            && DenRewards.deliver(viewer, den, data) == Claim.EMPTY && viewer.getInventory().isEmpty(),
                            "Bystanders cannot take either owner's parcel");
                    var bag = owner.getInventory();
                    for (int i = 0; i < bag.items.size() - 2; i++) bag.setItem(i, new ItemStack(Items.STONE, 64));
                    var before = bag.items.stream().map(ItemStack::copy).toList();
                    var proof = owner.getPersistentData().copy();
                    for (int tries = 0; tries < 2; tries++) {
                        var full = DenRewards.collect(owner, den, data);
                        require(full.result() == Claim.FULL && full.contents().isEmpty()
                                && DenRewards.deliver(owner, den, data) == Claim.FULL
                                && proof.equals(owner.getPersistentData()), "Full does not consume a receipt");
                        for (int i = 0; i < before.size(); i++)
                            require(ItemStack.matches(bag.getItem(i), before.get(i)), "No partial stack on failure");
                    }
                    granted(DenRewards.collect(aide, den, data), true);
                    materials(aide, 3, 2, 2);
                    require(DenRewards.deliver(aide, den, data) == Claim.EMPTY
                            && DenRewards.deliver(aide, far, data) == Claim.EMPTY, "Only own wins");
                    granted(DenRewards.collect(owner, far, data), false);
                    materials(owner, 2, 0, 4);
                    require(DenRewards.deliver(owner, den, data) == Claim.FULL, "The held original still needs its fitting");
                    bag.setItem(5, ItemStack.EMPTY);
                    // The first parcel merges into existing stacks. Its notice must describe the delta, not final slot totals.
                    granted(DenRewards.collect(owner, den, data), true);
                    materials(owner, 5, 2, 6);
                    require(DenRewards.deliver(owner, den, data) == Claim.EMPTY, "Paid beats full on stale retry");
                    owner.getInventory().clearContent();
                    require(DenRewards.deliver(owner, den, data) == Claim.EMPTY && DenRewards.knows(owner),
                            "Consuming or losing the items does not reopen payment");
                });
                require(!DenRewards.knows(owner) && !DenRewards.won(level, owner.getUUID(), den.chest()),
                        "Return the isolated world cache to its exact prior state");
            });
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denReceiptSharesTheInventorySnapshotAndSurvivesDeath(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h)) {
            var owner = party.add(h.absolutePos(new BlockPos(3, 2, 3)).getBottomCenter());
            var clone = party.add(h.absolutePos(new BlockPos(6, 2, 3)).getBottomCenter());
            var level = h.getLevel();
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                var world = DemonWorlds.identity(level).orElseThrow();
                var den = at(world, 0);
                var data = new DenWins();
                require(Set.of(owner.getUUID()).equals(data.win(den, id(39), List.of(owner.getUUID()), level.getGameTime())),
                        "A personal win in the admitted world");
                DenRewardFixture.using(owner, data, () -> {
                    var root = owner.getPersistentData();
                    var keep = root.getCompound(Player.PERSISTED_NBT_TAG);
                    keep.putString("sibling", "untouched");
                    root.put(Player.PERSISTED_NBT_TAG, keep);
                    var before = owner.saveWithoutId(new CompoundTag());
                    require(DenRewards.deliver(owner, den, data) == Claim.RECEIVED, "Complete private handoff");
                    var paid = owner.saveWithoutId(new CompoundTag());
                    require(!before.equals(paid), "Native player NBT changed");
                    restore(owner, before);
                    materials(owner, 0, 0, 0);
                    require(DenRewards.deliver(owner, den, data) == Claim.RECEIVED, "Neither receipt nor items were saved yet");
                    restore(owner, paid);
                    materials(owner, 3, 2, 2);
                    require(DenRewards.deliver(owner, den, data) == Claim.EMPTY, "A newer player snapshot already holds the goods");
                    owner.getInventory().clearContent();
                    var copied = rootOf(owner);
                    require(copied.getString("sibling").equals("untouched") && copied.contains(DenReceipts.KEY, Tag.TAG_COMPOUND),
                            "The private receipt shares the PlayerPersisted death-copy root and keeps its neighbours");
                    require(DenRewards.deliver(owner, den, data) == Claim.EMPTY, "Neither retained nor dropped equipment reissues a prize");
                    clone.restoreFrom(owner, false);
                    require(rootOf(clone).equals(copied) && !DenRewards.knows(clone)
                            && DenRewards.deliver(clone, den, data) == Claim.EMPTY,
                            "Native death copy preserves the row but a different actor cannot inherit a grant");
                    // Invoke the post-snapshot subscriber without saving or writing any real profile.
                    DenRewards.saved(new PlayerEvent.SaveToFile(owner,
                            level.getServer().getWorldPath(LevelResource.ROOT).toFile(), owner.getStringUUID()));
                    var reopen = DenWins.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
                    restore(owner, before);
                    require(DenRewards.deliver(owner, den, reopen) == Claim.EMPTY,
                            "An older bag uses the saved world's confirmed cursor without reissuing the goods");
                    materials(owner, 0, 0, 0);
                });
            });
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denRecoveredPlayerCanWinAgainAndCollectOnceAfterWorldRollback(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(h.absolutePos(new BlockPos(3, 2, 3)).getBottomCenter());
            var level = h.getLevel();
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                var den = at(DemonWorlds.identity(level).orElseThrow(), 0);
                var old = new DenWins();
                var id = player.getUUID();
                long now = level.getGameTime();
                require(Set.of(id).equals(old.win(den, id(47), List.of(id), now)), "Pre-crash victory");
                granted(DenRewards.collect(player, den, old), true);
                var snapshot = player.saveWithoutId(new CompoundTag());
                restore(player, snapshot);
                materials(player, 3, 2, 2);

                var restored = new DenWins();
                var untouched = rootOf(player).copy();
                require(DenRewards.deliver(player, den, restored) == Claim.EMPTY && untouched.equals(rootOf(player)),
                        "A missing world round grants no entitlement and no silent receipt rewrite");
                require(Set.of(id).equals(restored.win(den, id(48), List.of(id), now)), "Fresh victory on the restored ledger");
                var reopened = DenWins.load(restored.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
                var bag = player.getInventory();
                for (int i = 0; i < bag.items.size(); ++i) bag.setItem(i, new ItemStack(Items.STONE, 64));
                var blocked = DenRewards.collect(player, den, reopened);
                require(blocked.result() == Claim.FULL && blocked.contents().isEmpty() && untouched.equals(rootOf(player)),
                        "Even a recovered cursor is only committed on actual handoff");
                restore(player, snapshot);
                granted(DenRewards.collect(player, den, reopened), true);
                materials(player, 6, 4, 4);
                var paid = player.saveWithoutId(new CompoundTag());
                restore(player, paid);
                var stale = DenRewards.collect(player, den, reopened);
                require(stale.result() == Claim.EMPTY && stale.contents().isEmpty(),
                        "One historical package and one new earned package; a third one is impossible");
                materials(player, 6, 4, 4);
            });
        }
        h.succeed();
    }

    private static CompoundTag rootOf(ServerPlayer player) {
        return player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
    }

    private static void restore(ServerPlayer actor, CompoundTag snapshot) {
        actor.getPersistentData().remove(Player.PERSISTED_NBT_TAG);
        actor.getInventory().clearContent();
        actor.load(snapshot.copy());
    }

    private static void granted(Grant report, boolean first) {
        var issued = report.contents();
        var expected = first
                ? List.of(new ItemStack(DemonSupplies.get(IRON), 3), new ItemStack(DemonSupplies.get(FITTING), 2),
                        new ItemStack(DemonSupplies.get(PELT), 2))
                : List.of(new ItemStack(DemonSupplies.get(IRON), 2), new ItemStack(DemonSupplies.get(PELT), 4));
        require(report.result() == Claim.RECEIVED && issued.size() == expected.size(), "Only a successful issue has contents");
        for (int i = 0; i < expected.size(); ++i) {
            require(ItemStack.matches(expected.get(i), issued.get(i)), "Exact transferred material stack " + i);
            issued.get(i).shrink(1);
            require(ItemStack.matches(expected.get(i), report.contents().get(i)), "The caller cannot mutate the report");
        }
    }

    private static void materials(ServerPlayer player, int iron, int fittings, int pelts) {
        var inventory = player.getInventory();
        require(inventory.countItem(DemonSupplies.get(IRON)) == iron
                && inventory.countItem(DemonSupplies.get(FITTING)) == fittings
                && inventory.countItem(DemonSupplies.get(PELT)) == pelts, "Exact personal and indivisible material bundle");
    }

    static void clockAndRoster(HolderLookup.Provider registries) {
        var home = at(WORLD, 0);
        var other = at(WORLD, 1);
        var data = new DenWins();
        var first = id(31);
        long time = 71;
        require(data.cooldown(home, time) == 0 && !data.isDirty(), "Opening, cancellation and failure do not start a timer");
        require(data.win(home, first, List.of(A, B, A), time) == null && !data.isDirty(),
                "A repeated member cannot be counted twice or partially committed");
        require(Set.of(A, B, FALLEN).equals(data.win(home, first, List.of(A, B, FALLEN), time)),
                "Qualified IDs remain valid regardless of whether their actor is currently spawned");
        require(data.isDirty() && data.cooldown(home, time) == 20 && data.cooldown(home, time + 1_199) == 20
                && data.cooldown(home, time + 1_200) == 19 && data.cooldown(home, time + 23_999) == 1
                && data.cooldown(home, time + 24_000) == 0 && data.cooldown(home, time - 1) == -1,
                "Use monotonic game ticks and round every remaining minute upward");
        require(data.cooldown(other, time) == 0 && data.knows(WORLD, FALLEN) && !data.knows(WORLD, C)
                && data.won(WORLD, A, home.chest()) && !data.won(WORLD, A, other.chest()),
                "Site cooldown is shared, designs and chart facts are personal");
        require(data.win(home, id(32), java.util.Arrays.asList(C, null), time + 24_000) == null
                && data.win(home, new UUID(0, 0), List.of(C), time + 24_000) == null
                && !data.knows(WORLD, C), "Bad identifiers may not leave a partial grant");
        var old = data.save(new CompoundTag(), registries);
        var reopened = DenWins.load(old, registries);
        require(reopened.win(home, id(32), List.of(C), time + 23_999) == null
                && reopened.win(other, first, List.of(C), time + 24_000) == null
                && reopened.win(home, first, List.of(C), time + 24_000) == null
                && !reopened.knows(WORLD, C) && reopened.save(new CompoundTag(), registries).equals(old)
                && !reopened.isDirty(), "Duplicate round IDs remain forbidden across sites, cooldowns and reloads");
        require(Set.of(C).equals(reopened.win(other, id(32), List.of(A, C), time + 24_000))
                && Set.of().equals(reopened.win(home, id(33), List.of(A), time + 24_000)),
                "A second island cannot teach A twice, and a blocked round cannot consume its ID");
        require(Set.of().equals(reopened.win(at(WORLD, 3), id(34), List.of(), time + 24_000))
                && reopened.cooldown(at(WORLD, 3), time + 24_000) == 20,
                "A verified environmental victory without a contributor cools the site without credit");
        require(!reopened.won(WORLD, C, home.chest()) && !reopened.won(WORLD, A, at(WORLD, 3).chest())
                && reopened.won(WORLD, C, other.chest()) && !reopened.won(OTHER, A, home.chest()),
                "Only the exact owner, address and open world qualify for the map");
    }

    static void queues(HolderLookup.Provider registries) {
        var home = at(WORLD, 0);
        var other = at(WORLD, 1);
        var book = new DenWins();
        for (int i = 0; i < 6; i++) {
            require(book.win(home, id(50 + i), List.of(A, B), 24_000L * i) != null, "Keep a day of cooldown per win");
        }
        require(Set.of(C).equals(book.win(other, id(62), List.of(A, C), 120_000L)), "Firsts cross islands only once");
        var tag = book.save(new CompoundTag(), registries);
        var data = DenWins.load(tag, registries);
        var player = new CompoundTag();
        player.putString("other_mod", "untouched");
        require(data.next(B, other, player) == DenWins.Offer.EMPTY
                && data.next(C, home, player) == DenWins.Offer.EMPTY,
                "Unrelated addresses cannot transfer dues");
        pay(data, player, A, other, false);
        require(data.next(A, other, player) == DenWins.Offer.EMPTY, "Another site cannot drain the first");
        for (int i = 0; i < 6; i++) {
            var before = player.copy();
            var pending = data.next(A, home, player);
            require(pending != null && pending.receipt() != null && pending.first() == (i == 0)
                    && player.equals(before), "Staging is read-only and preserves the first held package");
            pay(data, player, A, home, i == 0);
        }
        require(data.next(A, home, player) == DenWins.Offer.EMPTY && player.getString("other_mod").equals("untouched"),
                "A FIFO paid through six is empty");
        pay(data, player, B, home, true);
        pay(data, player, C, other, true);
        require(data.next(A, home, player) == DenWins.Offer.EMPTY && data.next(C, other, player) == DenWins.Offer.EMPTY
                && data.save(new CompoundTag(), registries).equals(tag),
                "A copied player file does not transfer credit, and staging/cursor movement never rewrites wins");
        var copy = player.getCompound(DenReceipts.KEY).getCompound(WORLD + "/" + A);
        require(copy.getCompound("sites").size() == 2
                && copy.getCompound("sites").getCompound(Long.toString(home.chest().asLong())).getInt("paid") == 6,
                "Receipts grow by distinct chests rather than number of fights");
    }

    static void damagedWorld(HolderLookup.Provider registries) {
        var good = at(WORLD, 0);
        var data = new DenWins();
        require(data.win(good, id(23), List.of(A, C), 50) != null, "Seed an authentic world ledger");
        var clean = data.save(new CompoundTag(), registries);
        var wrongWorld = at(OTHER, 0);
        require(!data.knows(OTHER, A) && !data.won(OTHER, A, good.chest()) && data.cooldown(wrongWorld, 80) < 0
                && data.win(wrongWorld, id(25), List.of(A), 26_000) == null
                && data.next(A, wrongWorld, new CompoundTag()) == null, "A different world with identical coordinates cannot borrow the ledger");
        var altered = new DenGround(WORLD, good.centre().north(), good.lookout(), good.chest(), good.pads());
        require(data.cooldown(altered, 26_000) < 0 && data.next(A, altered, new CompoundTag()) == null,
                "A chest cannot move to another centre");
        var version = clean.copy();
        version.putInt("format", 77);
        var stamp = clean.copy();
        stamp.getList("victories", Tag.TAG_COMPOUND).getCompound(0).putUUID("round", id(77));
        var roster = clean.copy();
        var players = roster.getList("victories", Tag.TAG_COMPOUND).getCompound(0).getList("players", Tag.TAG_INT_ARRAY);
        players.set(1, NbtUtils.createUUID(A));
        var erased = clean.copy();
        erased.getList("victories", Tag.TAG_COMPOUND).clear();
        var raw = clean.copy();
        raw.putString("victories", "not-a-list");
        var typed = clean.copy();
        typed.getList("victories", Tag.TAG_COMPOUND).getCompound(0).putInt("time", 50);
        var missing = clean.copy();
        missing.remove("confirmed");
        var badFloor = clean.copy();
        badFloor.putInt("receivers", 1);
        badFloor.getCompound("confirmed").putString(A.toString(), "not paid");
        for (var bad : List.of(new CompoundTag(), version, stamp, roster, erased, raw, typed, missing, badFloor)) {
            var broken = DenWins.load(bad, registries);
            require(!broken.knows(WORLD, A) && !broken.won(WORLD, A, good.chest())
                    && broken.cooldown(good, 26_000) < 0 && broken.win(good, id(123), List.of(B), 26_000) == null
                    && broken.next(A, good, new CompoundTag()) == null && !broken.isDirty()
                    && bad.equals(broken.save(new CompoundTag(), registries)),
                    "A bad load must fail closed without silently replacing the evidence");
        }
        require(data.save(new CompoundTag(), registries).equals(clean), "Every save returned a detached snapshot");
    }

    static void receipts(HolderLookup.Provider registries) {
        var den = at(WORLD, 0);
        var other = at(WORLD, 1);
        var original = new DenWins();
        require(original.win(den, id(40), List.of(A, B), 0) != null, "First win");
        var beforeSecond = original.save(new CompoundTag(), registries);
        require(original.win(den, id(41), List.of(A, B), 24_000) != null, "Repeat win");
        var beforePlayer = original.save(new CompoundTag(), registries);
        var player = new CompoundTag();
        pay(original, player, A, den, true);
        var firstPaid = player.copy();
        pay(original, player, A, den, false);
        require(DenWins.load(beforePlayer, registries).next(A, den, player) == DenWins.Offer.EMPTY,
                "A newer player file must be paid even when the world has no acknowledgement yet");
        var old = DenWins.load(beforeSecond, registries);
        var untouched = player.copy();
        old.acknowledge(WORLD, A, firstPaid);
        require(old.next(A, den, player) == DenWins.Offer.EMPTY && old.next(A, other, player) == DenWins.Offer.EMPTY,
                "A missing later UUID falls back to the world's paid prefix, without blocking another island");
        require(old.win(den, id(42), List.of(A), 24_000) != null, "The rolled-back site can be challenged again");
        var recover = DenWins.load(old.save(new CompoundTag(), registries), registries);
        require(untouched.equals(player), "Observing a divergent branch does not mutate the player's row");
        var replacement = player.copy();
        pay(recover, replacement, A, den, false);
        require(recover.next(A, den, replacement) == DenWins.Offer.EMPTY,
                "A new win replacing a vanished UUID at the same ordinal pays once after the confirmed win");

        var fresh = new DenWins();
        require(Set.of(A).equals(fresh.win(other, id(43), List.of(A), 0)), "First is derived only from this world's facts");
        var changedFirst = player.copy();
        pay(fresh, changedFirst, A, other, true);
        require(fresh.next(A, other, changedFirst) == DenWins.Offer.EMPTY,
                "A new first round on another island is collectible once even after an independent rollback");
        fresh.acknowledge(WORLD, A, changedFirst);
        require(DenWins.load(fresh.save(new CompoundTag(), registries), registries)
                .next(A, other, player) == DenWins.Offer.EMPTY, "The acknowledged replacement carries the current first UUID");

        original.acknowledge(WORLD, A, player);
        original.acknowledge(WORLD, A, firstPaid);
        var reopened = DenWins.load(original.save(new CompoundTag(), registries), registries);
        require(reopened.next(A, den, new CompoundTag()) == DenWins.Offer.EMPTY
                && reopened.next(A, den, firstPaid) == DenWins.Offer.EMPTY && reopened.next(A, den, player) == DenWins.Offer.EMPTY,
                "A missing or older personal cursor uses the later world confirmation; a newer one stays current");
        pay(reopened, new CompoundTag(), B, den, true);
        var broken = firstPaid.copy();
        var row = broken.getCompound(DenReceipts.KEY).getCompound(WORLD + "/" + A);
        row.getCompound("sites").getCompound(Long.toString(den.chest().asLong())).putInt("paid", 2);
        require(original.next(A, den, broken) == null && DenWins.load(beforePlayer, registries).next(A, den, broken) == null,
                "Even without a high-water mark, a paid count must match its exact round");
        var stripped = new CompoundTag();
        stripped.put(DenReceipts.KEY, new CompoundTag());
        require(DenWins.load(beforePlayer, registries).next(A, den, stripped) == null,
                "A present but empty wallet cannot be mistaken for an old save");
        var wrong = new CompoundTag();
        wrong.putString(DenReceipts.KEY, "damaged receipt; keep");
        require(original.next(A, den, wrong) == null && wrong.getString(DenReceipts.KEY).equals("damaged receipt; keep"),
                "Never repair a bad personal tag into a blank wallet");
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denCursorsRecoverIndependentlyEvenWhenAnotherIslandWasLost(GameTestHelper h) {
        independentSites(h.getLevel().registryAccess());
        h.succeed();
    }

    static void independentSites(HolderLookup.Provider registries) {
        var west = at(WORLD, 0);
        var east = at(WORLD, 1);
        var lost = at(WORLD, 2);
        var book = new DenWins();
        require(book.win(west, id(60), List.of(A), 0) != null && book.win(east, id(61), List.of(A), 0) != null
                && book.win(west, id(62), List.of(A), 24_000) != null && book.win(east, id(63), List.of(A), 24_000) != null,
                "Two queues on the same personal ledger");
        var bag = new CompoundTag();
        pay(book, bag, A, west, true);
        pay(book, bag, A, east, false);
        var worldAheadEast = bag.copy();
        pay(book, worldAheadEast, A, east, false);
        book.acknowledge(WORLD, A, worldAheadEast);
        pay(book, bag, A, west, false);
        var worldBefore = book.save(new CompoundTag(), registries);
        require(book.win(lost, id(64), List.of(A), 24_000) != null, "Another site, missing from the restored world");
        pay(book, bag, A, lost, false);
        var repaired = DenWins.load(worldBefore, registries);
        var before = bag.copy();
        require(repaired.next(A, west, bag) == DenWins.Offer.EMPTY && repaired.next(A, east, bag) == DenWins.Offer.EMPTY
                && repaired.next(A, lost, bag) == DenWins.Offer.EMPTY && before.equals(bag),
                "Use the newer personal west stamp, the newer world east stamp and no credit for a missing third site");
        repaired.acknowledge(WORLD, A, bag);
        var reopened = DenWins.load(repaired.save(new CompoundTag(), registries), registries);
        require(reopened.next(A, west, new CompoundTag()) == DenWins.Offer.EMPTY
                && reopened.next(A, east, new CompoundTag()) == DenWins.Offer.EMPTY,
                "A post-save confirmation merges both high-water marks and cannot rewind either");
        for (var place : List.of(west, east, lost)) {
            require(Set.of().equals(reopened.win(place, id(70 + place.centre().getX()), List.of(A), 48_000)),
                    "A restored win is not a new first if the ledger still has the original");
            pay(reopened, bag, A, place, false);
            require(reopened.next(A, place, bag) == DenWins.Offer.EMPTY, "One repeat per actual new round");
        }
        var scope = bag.getCompound(DenReceipts.KEY).getCompound(WORLD + "/" + A);
        require(scope.getInt("count") == 3 && scope.getCompound("sites").getCompound(Long.toString(west.chest().asLong()))
                        .getInt("paid") == 3, "Rebase the cursor to the authoritative order after taking the offer");
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denRestoreStillRejectsMalformedOrBorrowedPersonalCursors(GameTestHelper h) {
        damagedPersonal(h.getLevel().registryAccess());
        h.succeed();
    }

    static void damagedPersonal(HolderLookup.Provider registries) {
        var home = at(WORLD, 0);
        var other = at(WORLD, 1);
        var data = new DenWins();
        require(data.win(home, id(71), List.of(A), 0) != null && data.win(other, id(72), List.of(A), 0) != null
                && data.win(at(WORLD, 2), id(73), List.of(B), 0) != null, "Three known and independently owned sites");
        var paid = new CompoundTag();
        pay(data, paid, A, home, true);
        var prior = data.save(new CompoundTag(), registries);
        var site = Long.toString(home.chest().asLong());
        for (int fault = 0; fault < 13; ++fault) {
            var altered = paid.copy();
            var row = altered.getCompound(DenReceipts.KEY).getCompound(WORLD + "/" + A);
            var sites = row.getCompound("sites");
            var stamp = sites.getCompound(site);
            switch (fault) {
                case 0 -> row.remove("first");
                case 1 -> row.putInt("format", 2);
                case 2 -> stamp.putInt("paid", 0);
                case 3 -> stamp.putLong("paid", 1L);
                case 4 -> stamp.remove("round");
                case 5 -> stamp.putIntArray("round", new int[]{1, 2});
                case 6 -> stamp.putUUID("round", id(72)); // the owner's different chest
                case 7 -> stamp.putUUID("round", id(73)); // a different owner
                case 8 -> stamp.putUUID("round", new UUID(0, 0));
                case 9 -> row.putInt("count", 2);
                case 10 -> row.putString("sites", "damaged");
                case 11 -> sites.put("+" + site, stamp.copy());
                case 12 -> row.putInt("first", 3);
                default -> throw new AssertionError("Unknown damaged case");
            }
            var preserve = altered.copy();
            require(data.next(A, home, altered) == null && data.next(A, other, altered) == null && preserve.equals(altered),
                    "Reject damaged input rather than treating it as an old rollback: " + fault);
            data.acknowledge(WORLD, A, altered);
            require(data.save(new CompoundTag(), registries).equals(prior), "Do not confirm a damaged cursor");
        }
    }

    private static void pay(DenWins book, CompoundTag player, UUID owner, DenGround ground, boolean first) {
        var offer = book.next(owner, ground, player);
        require(offer != null && offer.receipt() != null && offer.first() == first, "Expected one complete eligible personal receipt");
        player.put(DenReceipts.KEY, offer.receipt());
    }

    private static DenGround at(UUID world, int slot) {
        var p = new BlockPos(24 + slot * 12_288, 75, 24);
        return new DenGround(world, p, p.west(5), p.east(4), List.of());
    }

    private static UUID id(long low) { return new UUID(1, low); }

    private static void require(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }
}
