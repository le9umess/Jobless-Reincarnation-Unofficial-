package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/** Private, remote speech for the student whose original tutor and horse completed an assisted arrival. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class GraduationAssistNotices {
    public static final String TREE = "message.jobless_reincarnation.graduation.trip.arrived_at_tree";
    public static final String HOME = "message.jobless_reincarnation.graduation.trip.arrived_at_village";
    private static final Map<ServerPlayer, Integer> checkAt = new WeakHashMap<>();

    private GraduationAssistNotices() {}

    static void atTree(ServerPlayer student, UUID trip, BlockPos tree) {
        // No bound speaker entity: the tutor may have just left the student's tracking range.
        RoxyDialogues.narrate(student, null, Component.translatable(TREE, tree.getX(), tree.getY(), tree.getZ()),
                noticeId(trip, TREE));
    }

    private static UUID noticeId(UUID trip, String key) {
        return UUID.nameUUIDFromBytes((trip + "/" + key).getBytes(StandardCharsets.UTF_8));
    }

    private record Receipt(UUID trip, boolean pending) {}

    /** Kept alongside the return obligation. A completed receipt survives clearTrip and ordinary restarts. */
    static final class Mail {
        private static final String TAG = "assisted_return_notices";
        private final Map<UUID, Receipt> byStudent = new HashMap<>();

        void save(CompoundTag tag) {
            if (byStudent.isEmpty()) {
                tag.remove(TAG);
                return;
            }
            var entries = new ListTag();
            byStudent.forEach((student, receipt) -> {
                var entry = new CompoundTag();
                entry.putUUID("student", student);
                entry.putUUID("trip", receipt.trip());
                entry.putBoolean("pending", receipt.pending());
                entries.add(entry);
            });
            tag.put(TAG, entries);
        }

        void load(CompoundTag tag) {
            byStudent.clear();
            if (!tag.contains(TAG)) return;
            if (!(tag.get(TAG) instanceof ListTag entries)
                    || !entries.isEmpty() && entries.getElementType() != Tag.TAG_COMPOUND)
                throw new IllegalArgumentException("Invalid graduation return notices");
            for (int i = 0; i < entries.size(); i++) {
                CompoundTag entry = entries.getCompound(i);
                if (!entry.hasUUID("student") || !entry.hasUUID("trip") || !entry.contains("pending", Tag.TAG_BYTE))
                    throw new IllegalArgumentException("Invalid graduation return notice");
                var receipt = new Receipt(entry.getUUID("trip"), entry.getBoolean("pending"));
                if (byStudent.putIfAbsent(entry.getUUID("student"), receipt) != null)
                    throw new IllegalArgumentException("Duplicate graduation return notice owner");
            }
        }
    }

    /** First make the receipt durable; the journey can then retire even if its student is offline. */
    static boolean returned(ServerLevel world, @Nullable UUID student, UUID trip) {
        if (student == null) return true; // Old return-only saves did not record the student.
        var data = ExcursionTravelData.get(world);
        if (!data.readable()) return false;
        var mail = data.assistMail.byStudent;
        var previous = mail.get(student);
        if (previous == null || !previous.trip().equals(trip)) {
            mail.put(student, new Receipt(trip, true));
            if (!data.checkpoint(world)) {
                if (previous == null) mail.remove(student);
                else mail.put(student, previous);
                return false;
            }
        } else if (!previous.pending()) return true;
        ServerPlayer online = world.getServer().getPlayerList().getPlayer(student);
        if (online != null) checkAt.putIfAbsent(online, online.tickCount + 1);
        return true;
    }

    /** The playback client also deduplicates this trip's stable notice ID if a write must be retried. */
    static boolean deliver(ServerPlayer student) {
        var world = student.serverLevel().getServer().overworld();
        var data = ExcursionTravelData.existing(world);
        if (data == null || !data.readable()) return true;
        var mail = data.assistMail.byStudent;
        UUID owner = student.getUUID();
        var receipt = mail.get(owner);
        if (receipt == null || !receipt.pending()) return true;
        if (!student.isAlive() || student.isRemoved() || student.isSpectator()
                || student.connection == null || !student.connection.getConnection().isConnected()) return false;
        RoxyDialogues.narrate(student, null, Component.translatable(HOME), noticeId(receipt.trip(), HOME));
        mail.put(owner, new Receipt(receipt.trip(), false));
        if (data.checkpoint(world)) return true;
        mail.put(owner, receipt);
        return false;
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) checkAt.put(player, player.tickCount + 20);
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) checkAt.put(player, player.tickCount + 20);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) checkAt.remove(player);
    }

    @SubscribeEvent
    public static void tick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Integer due = checkAt.get(player);
        if (due == null || player.tickCount < due) return;
        if (deliver(player)) checkAt.remove(player);
        else checkAt.put(player, player.tickCount + 100);
    }
}
