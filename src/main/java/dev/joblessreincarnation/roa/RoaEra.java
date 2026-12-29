package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.diary.PlayerDiary;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import org.jetbrains.annotations.Nullable;

/** A world milestone identified by the admitted city. Never derived from a player's personal story. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class RoaEra extends SavedData {
    private static final String NAME = "jobless_roa_era";
    private static final Factory<RoaEra> FACTORY = new Factory<>(() -> new RoaEra(new CompoundTag()),
            (tag, provider) -> new RoaEra(tag));
    private static final String CLAIMS = "staff_claims";
    private CompoundTag record;
    private final Set<UUID> recipients = new HashSet<>();
    private final boolean receiptsReadable;

    RoaEra(CompoundTag tag) {
        record = tag.copy();
        receiptsReadable = readReceipts();
    }

    // Parse once. Ordinary estate ticks should never traverse a server's entire recipient list.
    private boolean readReceipts() {
        if (!record.contains(CLAIMS)) return true;
        if (!record.contains(CLAIMS, Tag.TAG_LONG_ARRAY) || !later()) return false;
        long[] ids = record.getLongArray(CLAIMS);
        if (ids.length == 0 || (ids.length & 1) != 0) return false;
        for (int i = 0; i < ids.length; i += 2)
            if (!recipients.add(new UUID(ids[i], ids[i + 1]))) return false;
        return true;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        return record.copy();
    }

    boolean valid(UUID village) {
        return receiptsReadable && record.size() == (record.contains(CLAIMS) ? 5 : 4)
                && record.contains("version", Tag.TAG_INT) && record.getInt("version") == 1
                && record.hasUUID("village") && record.getUUID("village").equals(village)
                && flag("hosts") && flag("two_years") && (!later() || record.getBoolean("hosts"));
    }

    private boolean flag(String key) {
        return record.contains(key, Tag.TAG_BYTE) && (record.getByte(key) == 0 || record.getByte(key) == 1);
    }

    boolean later() { return record.getBoolean("two_years"); }

    static RoaEra initial(UUID village) {
        var data = new CompoundTag();
        data.putInt("version", 1);
        data.putUUID("village", village);
        data.putBoolean("hosts", false);
        data.putBoolean("two_years", false);
        return new RoaEra(data);
    }

    static @Nullable RoaEra read(MinecraftServer server) {
        ServerLevel level = server.overworld();
        var city = RoaStory.world(level);
        if (city == null) return null;
        var data = level.getDataStorage().get(FACTORY, NAME);
        if (data != null) return data.valid(city.villageId()) ? data : null;
        // A failed native read also produces null. Never overwrite a damaged world record.
        var file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat");
        if (!Files.notExists(file)) return null;
        // Keep the default in memory only. A plain 0.5.0 login must not create a new save file.
        data = initial(city.villageId());
        level.getDataStorage().set(NAME, data);
        return data;
    }

    static boolean available(MinecraftServer server) { return read(server) != null; }

    static boolean after(MinecraftServer server) {
        var era = read(server);
        return era != null && era.later();
    }

    public static boolean consistent(ServerPlayer p) {
        var era = read(p.serverLevel().getServer());
        var study = RoaStudy.read(p);
        return era != null && study.usable(RoaStory.read(p)) && era.later() == study.afterJump();
    }

    static boolean hosts(ServerLevel level) {
        var era = read(level.getServer());
        return era != null && era.record.getBoolean("hosts");
    }

    static boolean introduce(ServerLevel level) {
        var era = read(level.getServer());
        if (era == null || level != level.getServer().overworld()) return false;
        if (!era.record.getBoolean("hosts")) {
            era.record.putBoolean("hosts", true);
            era.setDirty();
        }
        return true;
    }

    private static Component text(String path, Object... args) {
        return Component.translatable("message.jobless_reincarnation.roa_timeskip." + path, args);
    }

    @FunctionalInterface
    interface Checkpoint { boolean write(CompoundTag data); }

    static void writeCheckpoint(Path path, CompoundTag record) throws IOException {
        var root = new CompoundTag();
        root.put("data", record.copy());
        NbtUtils.addCurrentDataVersion(root);
        // Drain queued vanilla saves first, otherwise an older snapshot can replace the receipt.
        IOUtilities.waitUntilIOWorkerComplete();
        Files.createDirectories(path.getParent());
        IOUtilities.writeNbtCompressed(root, path);
    }

    private Checkpoint storage(MinecraftServer server) {
        return next -> {
            if (!server.isSameThread() || read(server) != this) return false;
            try {
                writeCheckpoint(server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat"), next);
                return true;
            } catch (IOException | RuntimeException failed) {
                JoblessReincarnation.LOGGER.error("Could not checkpoint Roa progress. The old stage remains active.", failed);
                return false;
            }
        };
    }

    private boolean commit(CompoundTag next, Checkpoint storage) {
        if (!storage.write(next)) return false;
        record = next;
        setDirty(false);
        return true;
    }

    boolean publishYears(Checkpoint storage) {
        if (later() || !record.hasUUID("village") || !valid(record.getUUID("village"))) return false;
        var next = record.copy();
        next.putBoolean("hosts", true);
        next.putBoolean("two_years", true);
        return commit(next, storage);
    }

    enum Receipt { NEW, EXISTING, UNAVAILABLE }

    boolean hasStaff(UUID player) {
        return receiptsReadable && recipients.contains(player);
    }

    Receipt recordStaff(UUID player, Checkpoint storage) {
        if (!later() || !record.hasUUID("village") || !valid(record.getUUID("village"))) return Receipt.UNAVAILABLE;
        if (hasStaff(player)) return Receipt.EXISTING;
        var next = record.copy();
        long[] previous = next.getLongArray(CLAIMS);
        long[] ids = Arrays.copyOf(previous, previous.length + 2);
        ids[previous.length] = player.getMostSignificantBits();
        ids[previous.length + 1] = player.getLeastSignificantBits();
        next.putLongArray(CLAIMS, ids);
        if (!commit(next, storage)) return Receipt.UNAVAILABLE;
        recipients.add(player);
        return Receipt.NEW;
    }

    static Receipt recordStaff(ServerPlayer player) {
        var server = player.serverLevel().getServer();
        if (!server.isSameThread() || !RoaStory.eligible(player) || player.connection == null
                || player.connection.player != player || player.hasDisconnected() || !player.connection.isAcceptingMessages()
                || server.getPlayerList().getPlayer(player.getUUID()) != player) return Receipt.UNAVAILABLE;
        var era = read(server);
        if (era == null) return Receipt.UNAVAILABLE;
        return era.recordStaff(player.getUUID(), era.storage(server));
    }

    static boolean advance(ServerPlayer owner, boolean forced) {
        MinecraftServer server = owner.serverLevel().getServer();
        if (!server.isSameThread() || !RoaStory.eligible(owner) || !forced && owner.serverLevel() != server.overworld()
                || server.getPlayerList().getPlayer(owner.getUUID()) != owner
                || forced && !RoaVote.mayForce(owner)) return false;
        var era = read(server);
        if (era == null || era.later()) return false;
        var players = server.getPlayerList().getPlayers().stream().filter(p -> !p.isFakePlayer()).toList();
        if (players.stream().noneMatch(p -> RoaStudy.read(p).readyToVote())) return false;
        for (var p : players) {
            var study = RoaStudy.read(p);
            if (!study.usable(RoaStory.read(p)) || study.afterJump() || !forced && !study.readyToVote()) return false;
        }
        // Publish the irreversible world gate before any disconnect can save a newer personal stage.
        if (!era.publishYears(era.storage(server))) return false;
        var level = server.overworld();
        RoaEvent.cancel(level);
        RoaLessons.interruptWorld(level);
        var eris = RoaEstate.actor(level, true);
        if (eris != null) RoaEstate.growSafely(level, eris);
        for (ServerPlayer p : players) align(p, true);
        return true;
    }

    private static void align(ServerPlayer player, boolean present) {
        var story = RoaStory.read(player);
        var old = RoaStudy.read(player);
        if (!old.usable(story)) {
            player.displayClientMessage(text("unavailable"), true);
            return;
        }
        if (old.afterJump()) return;
        // Do not spoil the very first naming screen. The era applies to the actors immediately.
        if (!story.departed() && !story.visited()) return;
        player.setData(ModAttachments.ROA_STUDY, old.align());
        if (present && old.readyToVote()) {
            OmenGesture.years(player);
        } else if (!present) {
            NpcDialogues.travelNotice(player, Component.translatable("item.jobless_reincarnation.diary"),
                    text(story.tutor() ? "aligned" : "first_contact"));
        }
        if (present) PlayerDiary.sync(player);
    }

    /** Called when an unacquainted player actually enters the Roa story in an older world. */
    static void onContact(ServerPlayer p) {
        var server = p.serverLevel().getServer();
        var era = read(server);
        if (era == null || !era.later()) return;
        if (!RoaStudy.read(p).afterJump()) align(p, false);
        era.rememberStaff(p, era.storage(server));
    }

    /** Backfill a legacy world index only from an already claimed personal receipt.
     * A pending birthday stays pending until the owner collects at the estate or camp. */
    void rememberStaff(ServerPlayer player, Checkpoint storage) {
        var study = RoaStudy.read(player);
        if (study.claimed() && study.usable(RoaStory.read(player)) && !hasStaff(player.getUUID()))
            recordStaff(player.getUUID(), storage);
    }

    /** An integrated save can transfer Data.Player to a new host, while advancements are keyed by account. */
    static void restoreMilestones(ServerPlayer player) {
        var history = RoaStory.read(player);
        if (!history.visited()) return;
        StoryAdvancements.onRoaArrival(player);
        if (!history.tutor()) return;
        StoryAdvancements.onRoaTutor(player);
        var study = RoaStudy.read(player);
        if (!study.usable(history)) return;
        if (study.wroteLedger()) StoryAdvancements.onRoaSunday(player);
        if (study.bothGiven()) StoryAdvancements.onRoaBanquet(player);
        if (study.claimed()) StoryAdvancements.onAquaHeartia(player);
        if (study.checkpoint() == RoaStudy.Checkpoint.OMEN) StoryAdvancements.onOmen(player);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || p.isFakePlayer()) return;
        onContact(p);
        // Still before the first vanilla advancement flush. Never reconstruct a city or infer a day
        // off, two gifts, a birthday or an omen merely because someone else advanced the world.
        if (RoaStory.read(p).visited() && consistent(p)) restoreMilestones(p);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && !p.isFakePlayer()) onContact(p);
    }
}
