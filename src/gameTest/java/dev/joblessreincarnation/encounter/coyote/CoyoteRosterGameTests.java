package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.coyote.CoyotePack.Kind;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real SavedData payloads and pack snapshots, using compressed NBT without touching world storage. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CoyoteRosterGameTests {
    private static final UUID WORLD = id(1), ELSEWHERE = id(2), OLD_TARGET = id(3), NEW_TARGET = id(4);
    private static final List<UUID> ROSTER = List.of(id(10), id(11), id(12), id(13));
    private static final List<UUID> OTHER_ROSTER = List.of(id(20), id(21), id(22), id(23));
    private static final UUID PACK = ROSTER.getFirst();
    private static final BlockPos HOME = new BlockPos(-10961, 103, 12849);
    private static final BlockPos FAR = HOME.offset(256, 0, -256);
    private static final int ALL = 0b1111;

    @GameTest(template = "empty")
    public static void coyoteRosterRoundTripsHomeOrderAndHorizontalExclusion(GameTestHelper h) throws IOException {
        verifyRegistration(h.getLevel().registryAccess());
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void coyoteRosterReopenDoesNotTreatColdMembersAsDead(GameTestHelper h) throws IOException {
        verifyColdMembers(h.getLevel().registryAccess());
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void coyoteRosterReloadDoesNotReplayOrdersOrSuccessionHowl(GameTestHelper h) throws IOException {
        verifySuccession(h.getLevel().registryAccess());
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void coyoteRosterRetirementNeverLeaksAcrossWorlds(GameTestHelper h) throws IOException {
        verifyWorldAndRetirement(h.getLevel().registryAccess());
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void coyoteRosterUnrecognizedAndCorruptPayloadsStayOpaque(GameTestHelper h) throws IOException {
        verifyCorrupt(h.getLevel().registryAccess());
        h.succeed();
    }

    static void verifyRegistration(HolderLookup.Provider registries) throws IOException {
        var data = new CoyoteGroups();
        var fresh = snapshot(data, registries);
        check(!data.register(WORLD, HOME, ROSTER.subList(0, 3)), "Partial generation cannot reserve a roster");
        check(!data.register(WORLD, HOME, List.of(id(10), id(11), id(12), id(13), id(14))), "No fifth member");
        check(!data.register(WORLD, HOME, List.of(id(10), id(11), id(11), id(13))), "No duplicate member");
        check(!data.register(WORLD, HOME, Arrays.asList(id(10), id(11), null, id(13))), "No missing member");
        check(!data.isDirty() && fresh.equals(snapshot(data, registries)), "Refused registrations leave a clean payload");

        var home = HOME.mutable();
        var candidates = new ArrayList<>(ROSTER);
        check(data.clearOf(WORLD, HOME.east(128)), "Second candidate can preflight before the first commits");
        check(data.register(WORLD, home, candidates) && data.isDirty(), "First valid registration binds and dirties the world row");
        check(!data.clearOf(WORLD, HOME.east(128)) && !data.register(WORLD, HOME.east(128), OTHER_ROSTER),
                "A same-tick commit invalidates the second candidate at the inclusive boundary");
        home.move(2, 0, -1);
        candidates.set(1, id(90));
        var view = group(data, WORLD, PACK);
        check(view.home().equals(HOME) && view.members().equals(ROSTER), "Registration freezes the original home and order");

        var tag = snapshot(data, registries);
        check(tag.contains("format", Tag.TAG_INT) && tag.getInt("format") == 1 && tag.hasUUID("world")
                && WORLD.equals(tag.getUUID("world")) && tag.contains("groups", Tag.TAG_COMPOUND), "Write the versioned world envelope");
        var write = row(tag, PACK);
        check(write.contains("home", Tag.TAG_LONG) && HOME.asLong() == write.getLong("home")
                && write.contains("dead", Tag.TAG_INT) && write.getInt("dead") == 0,
                "Store packed home and an integer death mask");
        for (int slot = 0; slot < ROSTER.size(); slot++) {
            check(write.hasUUID("m" + slot) && ROSTER.get(slot).equals(write.getUUID("m" + slot)), "Persist each rank " + slot);
        }

        tag.putString("fixture_future_field", "top-level extension");
        write.putString("fixture_future_field", "row extension");
        var reopened = CoyoteGroups.load(roundTrip(tag), registries);
        check(!reopened.isDirty() && snapshot(reopened, registries).equals(tag), "Reopen preserves opaque extensions without writes");
        view = group(reopened, WORLD, PACK);
        check(view.home().equals(HOME) && view.members().equals(ROSTER) && view.brain().leader() == 0,
                "Cold reopen retains four named members and the first rank");
        check(!reopened.clearOf(WORLD, HOME.offset(64, 120, 0)), "Exactly 64 horizontal blocks is occupied");
        check(!reopened.clearOf(WORLD, HOME.offset(-45, 100, 45)), "Inner diagonal is occupied regardless of altitude");
        check(!reopened.clearOf(WORLD, HOME.offset(128, -100, 0)), "Exactly 128 remains occupied");
        check(reopened.clearOf(WORLD, HOME.offset(128, -100, 1)), "Just outside the horizontal circle is clear");
        check(reopened.clearOf(WORLD, HOME.east(160)), "A live pack does not reserve the death radius");
        check(!reopened.register(WORLD, FAR, List.of(id(20), id(21), ROSTER.getLast(), id(23))),
                "A distant roster still cannot borrow a member already reserved by this world");
        check(!reopened.register(WORLD, HOME.east(64), OTHER_ROSTER), "The same spacing gate applies to writes");
        check(!reopened.isDirty() && snapshot(reopened, registries).equals(tag),
                "Rejected spacing and duplicate checks preserve both opaque fields");
        check(reopened.register(WORLD, HOME.east(129), OTHER_ROSTER), "A distinct roster one block outside can register");
        var legacy = snapshot(reopened, registries);
        row(legacy, OTHER_ROSTER.getFirst()).putLong("home", HOME.east(65).asLong());
        var retained = CoyoteGroups.load(roundTrip(legacy), registries);
        check(retained.authoritative(WORLD) && !retained.isDirty() && legacy.equals(snapshot(retained, registries))
                && !retained.clearOf(WORLD, HOME.east(193)), "Preserve old 65-block homes and honor both reservations");
        check(reopened.death(WORLD, PACK, ROSTER.getLast()), "Record a confirmed death alongside opaque fields");
        var updated = snapshot(reopened, registries);
        check(updated.getString("fixture_future_field").equals("top-level extension")
                && row(updated, PACK).getString("fixture_future_field").equals("row extension")
                && row(updated, PACK).getInt("dead") == 8, "Successful writes also preserve unknown fields");
    }

    static void verifyColdMembers(HolderLookup.Provider registries) throws IOException {
        var data = populated();
        var brain = group(data, WORLD, PACK).brain();
        var warning = brain.tick(100, OLD_TARGET, ALL, ALL, 0);
        check(warning != null && warning.kind() == Kind.WARN_HIGH && warning.slot() == 0, "Witness the original rank leading");
        var cancel = brain.tick(101, OLD_TARGET, 0b1110, ALL, 0);
        check(cancel != null && cancel.kind() == Kind.CANCEL && brain.leader() == 0 && brain.deadMask() == 0,
                "An unloaded leader cancels the round without any confirmed death");
        for (long tick = 102; tick <= 120; tick++)
            check(brain.tick(tick, OLD_TARGET, 0b1110, ALL, 0) == null, "Cancelled attack must take its rest");
        var helper = brain.tick(121, OLD_TARGET, 0b1110, ALL, 0);
        check(helper != null && helper.kind() == Kind.WARN_HIGH && helper.slot() == 1
                && brain.leader() == 0 && brain.deadMask() == 0, "Visible members attack without promoting a substitute");

        var reopened = reopen(data, registries);
        var stillCold = group(reopened, WORLD, PACK);
        check(stillCold.members().equals(ROSTER) && stillCold.brain().leader() == 0 && stillCold.brain().deadMask() == 0,
                "A cold member keeps its original identity and rank in the real saved row");
        check(stillCold.brain().tick(143, OLD_TARGET, 0b1110, 1, 0) == null, "An absent wolf cannot attack");
        var local = stillCold.brain().tick(144, OLD_TARGET, 0b0111, ALL, 0);
        check(local != null && local.slot() == 0 && local.kind() == Kind.WARN_HIGH,
                "An absent nonleader cannot stop the rest of the pack");
        check(!reopened.register(WORLD, HOME, OTHER_ROSTER), "A cold pack still reserves its original home");
        check(!reopened.register(WORLD, FAR, List.of(id(20), id(21), id(22), PACK)),
                "A cold original member cannot be recruited into a new pack");
        var resumed = stillCold.brain().tick(145, OLD_TARGET, ALL, ALL, 0);
        check(resumed == null && OLD_TARGET.equals(stillCold.brain().target()) && !stillCold.brain().finish(warning, true),
                "When the fourth wolf returns the original attack continues; no replay of old orders");
        check(!reopened.isDirty() && snapshot(reopened, registries).equals(snapshot(data, registries)),
                "Presence, targeting and attack orders never enter the persisted roster");
    }

    static void verifySuccession(HolderLookup.Provider registries) throws IOException {
        var data = populated();
        var group = group(data, WORLD, PACK);
        var brain = group.brain();
        check(data.death(WORLD, PACK, ROSTER.get(1)), "Confirm a junior death before the leader");
        var oldOrder = brain.tick(10, OLD_TARGET, 0b1101, ALL, 0);
        check(oldOrder != null && oldOrder.kind() == Kind.WARN_HIGH && OLD_TARGET.equals(brain.target()),
                "Save during a genuine locked order");

        var duringWarning = group(reopen(data, registries), WORLD, PACK).brain();
        check(duringWarning.deadMask() == 2 && duringWarning.leader() == 0 && duringWarning.firstSlot() == -1
                && duringWarning.target() == null && !duringWarning.finish(oldOrder, true), "Save only preserves confirmed deaths");
        var newOrder = duringWarning.tick(11, NEW_TARGET, 0b1101, ALL, 0);
        check(newOrder != null && newOrder.kind() == Kind.WARN_HIGH && NEW_TARGET.equals(newOrder.target()),
                "A reopen can issue a new warning against a different target");

        check(data.death(WORLD, PACK, PACK) && brain.leader() == 2 && brain.deadMask() == 3,
                "Confirmed leader death skips the already dead next rank");
        check(row(snapshot(data, registries), PACK).getInt("dead") == 3, "The persisted mask is updated before the howl");
        var afterDeath = reopen(data, registries);
        var restored = group(afterDeath, WORLD, PACK).brain();
        check(restored.leader() == 2 && restored.deadMask() == 3 && restored.target() == null
                && restored.tick(11, null, 0b1100, ALL, 0) == null,
                "A pending succession howl and cancellation do not replay after reopen");
        check(!afterDeath.death(WORLD, PACK, PACK) && !afterDeath.death(WORLD, PACK, id(99)) && !afterDeath.isDirty(),
                "Duplicate or foreign deaths cannot dirty the restored row");

        var canceled = brain.tick(11, OLD_TARGET, 0b1100, ALL, 0);
        check(canceled != null && canceled.kind() == Kind.CANCEL, "The live group cancels the previous attack");
        check(brain.tick(12, null, 0b1000, ALL, 0) == null && brain.leader() == 2,
                "The successor keeps rank while absent and cannot howl from a cold chunk");
        var howl = brain.tick(13, null, 0b1100, ALL, 0);
        check(howl != null && howl.kind() == Kind.HOWL && howl.slot() == 2 && howl.target() == null,
                "The newly loaded successor howls once in the live encounter");
        check(brain.tick(14, null, 0b1100, ALL, 0) == null && snapshot(data, registries).equals(snapshot(afterDeath, registries)),
                "Howling adds no durable action state");
        check(group(reopen(data, registries), WORLD, PACK).brain().tick(15, null, 0b1100, ALL, 0) == null,
                "Reopen after the howl is still quiet");

        check(data.death(WORLD, PACK, ROSTER.get(2)), "The last surviving rank keeps the original pack key");
        check(group(data, WORLD, PACK).brain().leader() == 3 && data.death(WORLD, PACK, ROSTER.get(3)),
                "The last confirmed death removes the pack");
        var extinct = reopen(data, registries);
        check(extinct.find(WORLD, PACK) == null && extinct.clearOf(WORLD, HOME)
                && snapshot(extinct, registries).getCompound("groups").isEmpty(), "No replacement row after extinction");
        check(!extinct.death(WORLD, PACK, ROSTER.get(3)) && !extinct.isDirty(), "No stale death can resurrect the row");
    }

    static void verifyWorldAndRetirement(HolderLookup.Provider registries) throws IOException {
        var first = populated();
        var second = new CoyoteGroups();
        check(second.register(ELSEWHERE, HOME, ROSTER), "A separate legitimate world can use the same fixture identities");
        check(first.register(WORLD, FAR, OTHER_ROSTER) && first.death(WORLD, PACK, ROSTER.getLast()), "Two packs in the first world");
        first = reopen(first, registries);
        second = reopen(second, registries);
        var before = snapshot(first, registries);
        check(first.find(ELSEWHERE, PACK) == null && !first.clearOf(ELSEWHERE, FAR.east(128)),
                "Do not expose availability or membership from another world");
        check(!first.register(ELSEWHERE, FAR.east(128), List.of(id(30), id(31), id(32), id(33)))
                && !first.death(ELSEWHERE, PACK, PACK) && !first.retire(ELSEWHERE, PACK)
                && !first.isDirty() && snapshot(first, registries).equals(before), "Foreign writes preserve the original bound row");

        var prior = group(first, WORLD, PACK);
        check(first.retire(WORLD, PACK) && prior.brain().deadMask() == 8,
                "Retirement removes the reservation without assigning invented deaths");
        check(!first.retire(WORLD, PACK), "No repeated retirement");
        var reopened = reopen(first, registries);
        check(reopened.find(WORLD, PACK) == null && reopened.clearOf(WORLD, HOME)
                && group(reopened, WORLD, OTHER_ROSTER.getFirst()).members().equals(OTHER_ROSTER),
                "Retirement persists independently of the other pack");
        check(group(second, ELSEWHERE, PACK).brain().deadMask() == 0 && !second.clearOf(ELSEWHERE, HOME),
                "The other world's identically keyed pack is untouched");
    }

    static void verifyCorrupt(HolderLookup.Provider registries) throws IOException {
        var data = populated();
        check(data.register(WORLD, FAR, OTHER_ROSTER), "Prepare two non-overlapping groups");
        var valid = snapshot(data, registries);
        var corruptions = List.of(
                new Fault("unknown format", tag -> tag.putInt("format", 2)),
                new Fault("number with the wrong tag type", tag -> tag.putByte("format", (byte) 1)),
                new Fault("missing world identity", tag -> tag.remove("world")),
                new Fault("missing group table", tag -> tag.remove("groups")),
                new Fault("missing rank", tag -> row(tag, PACK).remove("m2")),
                new Fault("member with a malformed UUID", tag -> row(tag, PACK).putIntArray("m2", new int[] {0, 1})),
                new Fault("repeated rank", tag -> row(tag, PACK).putUUID("m2", ROSTER.get(1))),
                new Fault("member repeated in another pack", tag -> row(tag, OTHER_ROSTER.getFirst()).putUUID("m2", ROSTER.get(1))),
                new Fault("key disagrees with the first rank", tag -> row(tag, PACK).putUUID("m0", id(99))),
                new Fault("home with the wrong tag type", tag -> row(tag, PACK).putInt("home", 103)),
                new Fault("out-of-range death bits", tag -> row(tag, PACK).putInt("dead", 16)),
                new Fault("overlapping saved homes", tag -> row(tag, OTHER_ROSTER.getFirst()).putLong("home", HOME.east(64).asLong()))
        );
        opaque(registries, new CompoundTag(), "empty file payload");
        for (var fault : corruptions) {
            var changed = valid.copy();
            fault.change().accept(changed);
            changed.putString("fixture_future_field", "retain despite corrupt roster");
            opaque(registries, changed, fault.description());
        }
    }

    private record Fault(String description, Consumer<CompoundTag> change) {}

    private static void opaque(HolderLookup.Provider registries, CompoundTag input, String reason) throws IOException {
        var loaded = CoyoteGroups.load(roundTrip(input), registries);
        check(loaded.find(WORLD, PACK) == null && !loaded.clearOf(WORLD, FAR.east(128)),
                "A damaged ledger supplies no usable roster or clear home: " + reason);
        check(!loaded.register(WORLD, FAR.east(128), List.of(id(30), id(31), id(32), id(33)))
                && !loaded.death(WORLD, PACK, PACK) && !loaded.retire(WORLD, PACK) && !loaded.isDirty(),
                "No repair by mutation: " + reason);
        check(roundTrip(snapshot(loaded, registries)).equals(input), "Preserve the exact typed payload: " + reason);
    }

    private static CoyoteGroups populated() {
        var data = new CoyoteGroups();
        check(data.register(WORLD, HOME, ROSTER), "Fixture registration");
        return data;
    }

    private static CoyoteGroups.Group group(CoyoteGroups data, UUID world, UUID pack) {
        var group = data.find(world, pack);
        if (group == null) throw new AssertionError("Missing pack " + pack);
        return group;
    }

    private static CompoundTag row(CompoundTag source, UUID pack) {
        return source.getCompound("groups").getCompound(pack.toString());
    }

    private static CompoundTag snapshot(CoyoteGroups data, HolderLookup.Provider registries) {
        return data.save(new CompoundTag(), registries);
    }

    private static CoyoteGroups reopen(CoyoteGroups data, HolderLookup.Provider registries) throws IOException {
        return CoyoteGroups.load(roundTrip(snapshot(data, registries)), registries);
    }

    private static CompoundTag roundTrip(CompoundTag payload) throws IOException {
        var root = new CompoundTag();
        root.put("data", payload);
        var bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(root, bytes);
        return NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()), NbtAccounter.unlimitedHeap())
                .getCompound("data");
    }

    private static UUID id(long number) {
        return new UUID(0x5a00000000004000L, 0x8000000000000000L | number);
    }

    private static void check(boolean result, String context) {
        if (!result) throw new AssertionError(context);
    }
}
