package dev.joblessreincarnation.music;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import dev.joblessreincarnation.worldgen.fittoa.FittoaRegion;
import dev.joblessreincarnation.worldgen.region.RegionLandmarks;
import dev.joblessreincarnation.worldgen.region.RegionSeed;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironment;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.neoforged.neoforge.attachment.AttachmentHolder;
import net.neoforged.neoforge.attachment.AttachmentSync;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.payload.SyncAttachmentsPayload;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MusicRegionsGameTests {
    private static BuenaVillagePlan restored(GameTestHelper h, BuenaVillageLayout layout, BuenaVillagePlan plan) {
        h.assertTrue(plan != null, "The real village assessment must accept the fixture");
        var copy = BuenaVillagePlan.load(plan.save());
        h.assertTrue(copy.id.equals(plan.id) && copy.matches(layout), "The saved plan matches the bundled layout");
        return copy;
    }

    @GameTest(template = "empty")
    public static void ordinaryVillageUsesAllFourEdgesAndEachSavedGroundHeight(GameTestHelper h) {
        var level = h.getLevel();
        var layout = BuenaVillageLayout.load(level.getServer().getResourceManager(), level.getStructureManager());
        // Same accepted slope as BuenaVillageGameTests, crossing negative Z and excluding the eight-block apron.
        var plan = restored(h, layout, BuenaVillagePlan.assess(7, 176, -88, BlockPos.ZERO, layout,
                (x,z) -> new BuenaVillagePlan.Column(64 + Math.floorDiv(x - 176, 32) + Math.floorDiv(z + 88, 48), true),
                -64, 320));
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        for (int x : new int[]{-1, 0, 88, 175, 176}) for (int z : new int[]{-1, 0, 88, 175, 176}) {
            int wx = plan.originX + x, wz = plan.originZ + z;
            if (x < 0 || x > 175 || z < 0 || z > 175) {
                h.assertValueEqual(MusicRegions.mainland(plan, null, null, wx, 100, wz), MusicRegion.NONE,
                        "Outside the village at " + x + "," + z);
                continue;
            }
            int floor = plan.height(x, z);
            low = Math.min(low, floor);
            high = Math.max(high, floor);
            h.assertValueEqual(MusicRegions.mainland(plan, null, null, wx, floor - 24, wz), MusicRegion.BUENA,
                    "Inclusive local floor at " + x + "," + z);
            h.assertValueEqual(MusicRegions.mainland(plan, null, null, wx, floor - 25, wz), MusicRegion.NONE,
                    "Below local ground cutoff at " + x + "," + z);
        }
        h.assertTrue(high > low, "The depth checks cover different elevations");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void fittoaSpawnHalfWeightAndCityMeadowFollowTheirSavedIdentity(GameTestHelper h) {
        var level = h.getLevel();
        var access = level.registryAccess();
        ResourceKey<WorldPreset> preset = ResourceKey.create(Registries.WORLD_PRESET, BuenaVillageLayout.id("fittoa"));
        var generator = (FittoaChunkGenerator) access.registryOrThrow(Registries.WORLD_PRESET)
                .getHolderOrThrow(preset).value().createWorldDimensions().overworld();
        var region = generator.region();
        var terrain = generator.layout(RandomState.create(generator.generatorSettings().value(),
                access.lookupOrThrow(Registries.NOISE), 42L));
        var layout = BuenaVillageLayout.forNewWorld(level.getServer().getResourceManager(), level.getStructureManager());
        var spawn = terrain.spawn();
        var plan = restored(h, layout, BuenaVillagePlan.assess(42L, region.originX(), region.originZ(), spawn, layout,
                (x,z) -> new BuenaVillagePlan.Column(terrain.height(x,z), true), -64, 320));
        h.assertValueEqual(MusicRegions.mainland(plan, region, null, spawn.getX(), spawn.getY(), spawn.getZ()),
                MusicRegion.BUENA, "The actual starting point is in the country theme");
        int x = region.footprint().minX() - region.transition() / 2, z = spawn.getZ();
        h.assertTrue(region.weight(x, z) == .5 && region.weight(x - 1, z) < .5, "Exact west transition boundary");
        h.assertValueEqual(MusicRegions.mainland(plan, region, null, x, region.grade() - 24, z), MusicRegion.BUENA,
                "Both Fittoa thresholds are inclusive");
        h.assertValueEqual(MusicRegions.mainland(plan, region, null, x, region.grade() - 25, z), MusicRegion.NONE,
                "Deep below Fittoa");
        h.assertValueEqual(MusicRegions.mainland(plan, region, null, x - 1, region.grade(), z), MusicRegion.NONE,
                "One column beyond the half-weight line");
        var moved = new FittoaRegion(plan.originX + 1, plan.originZ, region.grade(), region.transition());
        h.assertValueEqual(MusicRegions.mainland(plan, moved, null, 88, 80, 88), MusicRegion.NONE,
                "A shifted region cannot claim the saved village");

        // Golden seed 42 positions in RoaEnvironmentGameTests, without activating a city in the test server.
        var kind = BuenaVillageLayout.id("roa_environment_v1");
        var origin = new BlockPos(163, 77, -719);
        var marks = new RegionLandmarks(kind, new RegionSeed(42L).stream(kind.toString()).nextLong(), Map.of(
                "village_fork", new BlockPos(24, 77, 92), "west_bend", new BlockPos(-126, 79, 92),
                "avenue_bend", new BlockPos(-142, 81, -632), "west_gate", new BlockPos(163, 81, -632),
                "city_origin", origin));
        h.assertTrue(plan.height(24, 92) + 1 == marks.at("village_fork").getY(), "Road joins the sampled village");
        for (int revision : new int[]{1, 2}) {
            var city = new RoaEnvironment(1, 42L, plan.id, plan.originX, plan.originZ,
                    plan.layoutVersion.key, plan.layoutHash, marks, revision);
            int cx = origin.getX(), cz = origin.getZ() + 87, grade = origin.getY() + 3;
            h.assertValueEqual(MusicRegions.mainland(plan, region, city, cx, grade - 24, cz), MusicRegion.ROA,
                    "West gate on the depth boundary");
            h.assertValueEqual(MusicRegions.mainland(plan, region, city, cx, grade - 25, cz), MusicRegion.NONE,
                    "Below the city");
            // Western apron extends to -125 and the meadow adds 72. The road continues beyond the music.
            h.assertValueEqual(MusicRegions.mainland(plan, region, city, cx - 197, grade, cz), MusicRegion.ROA,
                    "Outer edge of the western meadow");
            h.assertValueEqual(MusicRegions.mainland(plan, region, city, cx - 198, grade, cz), MusicRegion.NONE,
                    "Road outside the western meadow");
            var foreign = new RoaEnvironment(1, 42L, new UUID(~plan.id.getMostSignificantBits(), plan.id.getLeastSignificantBits()),
                    plan.originX, plan.originZ, plan.layoutVersion.key, plan.layoutHash, marks, revision);
            h.assertValueEqual(MusicRegions.mainland(plan, region, foreign, cx, grade, cz), MusicRegion.NONE,
                    "Same geometry with another village UUID");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void missingVillageAndOtherDimensionsAreSilent(GameTestHelper h) {
        var level = h.getLevel();
        var nether = level.getServer().getLevel(Level.NETHER);
        h.assertTrue(nether != null && level.dimension() == Level.OVERWORLD, "Two actual server dimensions");
        var previous = BuenaVillageData.get(level);
        try {
            var tag = new CompoundTag();
            tag.putInt("format", 1);
            tag.putBoolean("eligible", true);
            var empty = BuenaVillageData.load(tag, level.registryAccess());
            empty.noSite(1, 0, "no_suitable_unbuilt_site");
            h.assertTrue(empty.eligible() && empty.plan() == null, "An eligible world can still lack a village");
            level.getDataStorage().set(BuenaVillageData.NAME, empty);
            h.assertValueEqual(MusicRegions.at(level, 88, 73, 88), MusicRegion.NONE, "Unbuilt village site");
            var layout = BuenaVillageLayout.forNewWorld(level.getServer().getResourceManager(), level.getStructureManager());
            var reserved = BuenaVillageData.load(tag, level.registryAccess());
            reserved.reserve(restored(h, layout, BuenaVillagePlan.assess(42L, 0, 0, new BlockPos(88, 73, 352),
                    layout, (x,z) -> new BuenaVillagePlan.Column(72, true), -64, 320)), 1, 0);
            level.getDataStorage().set(BuenaVillageData.NAME, reserved);
            h.assertValueEqual(MusicRegions.at(level, 88, 73, 88), MusicRegion.BUENA, "The same location with a valid plan");
            h.assertValueEqual(MusicRegions.at(nether, 88, 73, 88), MusicRegion.NONE, "Same coordinates in the Nether");
        } finally {
            level.getDataStorage().set(BuenaVillageData.NAME, previous);
        }
        h.succeed();
    }

    private static final class Receiver extends FakePlayer {
        final List<SyncAttachmentsPayload> received = new ArrayList<>();
        Receiver(ServerLevel level) {
            super(level, new GameProfile(UUID.randomUUID(), "MusicSync"));
            connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND),
                    this, CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet, received); }
                @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) { capture(packet, received); }
            };
        }
    }

    private static void capture(Packet<?> packet, List<SyncAttachmentsPayload> packets) {
        if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof SyncAttachmentsPayload sync)
            packets.add(sync);
    }

    @GameTest(template = "empty")
    public static void trackingOmitsThePrivateRegionAndOnlyItsOwnerReceivesOneByte(GameTestHelper h)
            throws ReflectiveOperationException {
        var owner = new Receiver(h.getLevel());
        var observer = new Receiver(h.getLevel());
        var view = new Receiver(h.getLevel());
        var type = ModAttachments.MUSIC_REGION.get();
        owner.setData(type, MusicRegion.BUENA.id());
        List<SyncAttachmentsPayload> initial = new ArrayList<>();
        AttachmentSync.syncInitialEntityAttachments(owner, observer, packet -> capture(packet, initial));
        h.assertFalse(initial.isEmpty(), "The NeoForge initial serialization path actually ran");
        for (var packet : initial) {
            h.assertFalse(packet.types().contains(type), "No private region type on first tracking");
            h.assertValueEqual(packet.syncPayload().length, 0, "No marker or region byte on first tracking");
            AttachmentSync.receiveSyncedDataAttachments(observer, observer.registryAccess(), packet.types(), packet.syncPayload());
        }
        h.assertFalse(observer.hasData(type), "Tracking cannot create a region on the remote view");
        owner.received.clear();
        AttachmentSync.syncInitialPlayerAttachments(owner);
        h.assertTrue(owner.received.stream().noneMatch(packet -> packet.types().contains(type)),
                "Generic initial sync never carries the owner-only hint; lifecycle updates provide it");

        // Same NeoForge 21.1.251 watcher injection as PrivateAttachmentSyncGameTests.
        var update = AttachmentSync.class.getDeclaredMethod("syncUpdate", AttachmentHolder.class, AttachmentType.class, List.class);
        update.setAccessible(true);
        for (int n = 0; n < 8; n++) {
            byte hint = (byte) n;
            owner.setData(type, hint);
            owner.received.clear();
            observer.received.clear();
            update.invoke(null, owner, type, List.of(observer, owner));
            h.assertTrue(observer.received.isEmpty(), "Tracking peers never receive region changes");
            h.assertValueEqual(owner.received.size(), 1, "Exactly one owner update");
            var packet = owner.received.getFirst();
            h.assertTrue(packet.types().size() == 1 && packet.types().contains(type), "Only the music region is present");
            byte[] data = packet.syncPayload();
            h.assertTrue(data.length == 2 && data[0] == 1 && data[1] == hint,
                    "One NeoForge presence marker followed by one region byte");
            AttachmentSync.receiveSyncedDataAttachments(view, view.registryAccess(), packet.types(), data);
            h.assertTrue(view.hasData(type) && view.getData(type) == hint, "Owner decodes the exact change including zero");
        }
        owner.setData(type, MusicRegion.DEMON.hint(true));
        initial.clear();
        AttachmentSync.syncInitialEntityAttachments(owner, observer, packet -> capture(packet, initial));
        h.assertFalse(initial.isEmpty(), "First tracking also runs while a battle is active");
        for (var packet : initial) {
            h.assertFalse(packet.types().contains(type), "A new tracker cannot see an active battle hint");
            h.assertValueEqual(packet.syncPayload().length, 0, "No private byte leaked into the initial update");
        }
        owner.getData(ModAttachments.SWORD_TRAINING).start();
        var saved = owner.saveWithoutId(new CompoundTag()).getCompound("neoforge:attachments");
        h.assertTrue(saved.contains(JoblessReincarnation.MOD_ID + ":sword_training"), "Control attachment is persisted");
        h.assertFalse(saved.contains(JoblessReincarnation.MOD_ID + ":music_region"), "Music region never enters player NBT");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void wireIdsAreStableAndUnknownBytesDecodeToNone(GameTestHelper h) {
        var known = List.of(MusicRegion.NONE, MusicRegion.BUENA, MusicRegion.ROA, MusicRegion.DEMON);
        for (int n = 0; n < 256; n++) {
            MusicRegion expected = n < known.size() ? known.get(n) : MusicRegion.NONE;
            h.assertTrue(MusicRegion.decode((byte)n) == expected && expected.id() == (n < 4 ? n : 0),
                    "Unsigned wire value " + n);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void battleHintsUseOnlyTheLowThreeBitsAndRetainTheOriginalArea(GameTestHelper h) {
        var regions = List.of(MusicRegion.NONE, MusicRegion.BUENA, MusicRegion.ROA, MusicRegion.DEMON);
        for (int n = 0; n < 256; n++) {
            byte hint = (byte) n;
            boolean battle = n >= 4 && n < 8;
            var area = regions.get(n & 3);
            h.assertTrue(MusicRegion.battle(hint) == battle && MusicRegion.area(hint) == area,
                    "Reserved bits must disable combat and preserve the ordinary area " + n);
            if (n < 8) h.assertTrue(area.hint(battle) == hint && area.hint(false) == area.id(),
                    "Exact round trip and unchanged ordinary wire id " + n);
        }
        h.succeed();
    }

    private MusicRegionsGameTests() {}
}
