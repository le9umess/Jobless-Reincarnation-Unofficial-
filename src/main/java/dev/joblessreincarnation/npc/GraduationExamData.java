package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

/** One calendar for the planned Overworld Roxy. All decisions are made on the server thread. */
public final class GraduationExamData extends SavedData {
    public static final ResourceLocation CUMULONIMBUS = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "cumulonimbus");
    private static final String NAME = "jobless_graduation_exam";
    private static final String AMULET_RECEIPT = "jobless_reincarnation:graduation_amulet_tutor";
    private static final int FORMAT = 3;
    private static final Factory<GraduationExamData> FACTORY =
            new Factory<>(GraduationExamData::new, GraduationExamData::load);
    private static final long TICKS_PER_DAY = 24_000L;
    private static final long END_OF_MORNING = 3_000L;
    private static final long DEPARTURE_TIME = 22_000L;

    /** True only for the student whose scheduled dawn is immediately ahead. */
    static boolean beforeScheduledDawn(long dayTime, long bookedDay) {
        return bookedDay == Math.floorDiv(dayTime, TICKS_PER_DAY) + 1
                && Math.floorMod(dayTime, TICKS_PER_DAY) >= DEPARTURE_TIME;
    }

    public enum Stage {
        UNSEEN, INVITED, POSTPONED, BOOKED, CANCELLED, LAPSED, TEACHER_LATE, MET;

        private boolean canBook() {
            return switch (this) {
                case INVITED, POSTPONED, CANCELLED, LAPSED, TEACHER_LATE -> true;
                default -> false;
            };
        }
    }

    /** day is the raw world day and is meaningful in BOOKED and MET. */
    public record Entry(Stage stage, long day, long revision, boolean teacherArrived) {}
    private record Booking(long day, boolean teacherArrived) {}
    private record Departure(UUID owner, long day, long revision) {}
    private enum GiftStatus { PENDING, CLAIMED }
    public enum GiftResult { GIVEN, FULL, UNAVAILABLE }
    private static final Entry UNSEEN = new Entry(Stage.UNSEEN, 0, 0, false);
    private final Map<UUID, Entry> entries = new TreeMap<>();
    private final Map<UUID, Stage> expiryNotices = new TreeMap<>();
    // A new booking can coexist with the player's permanent first MET entry. Both kinds share bookings by date.
    private final Map<UUID, Booking> followUps = new TreeMap<>();
    private final Set<UUID> demonstrationSeen = new HashSet<>();
    // Both values represent a passed exam. One receipt covers the ceremony and all later conversations.
    private final Map<UUID, GiftStatus> graduates = new TreeMap<>();
    private @Nullable Departure departure;
    // The scene is transient. A consumed departure never becomes available again after restart.
    private @Nullable Departure inProgress;

    // Rebuilt from entries on load. Completed mornings stay occupied even after a clock rollback.
    private final TreeMap<Long, UUID> bookings = new TreeMap<>();
    private final Set<Long> completedDays = new HashSet<>();
    private @Nullable Long waitingAfterMeetingDay;
    // Check future arrival observations on first load and on a backwards day change.
    private long lastReconciledDay = Long.MAX_VALUE;
    private boolean teacherMissing;
    private @Nullable CompoundTag unreadable;

    public static GraduationExamData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    public static @Nullable GraduationExamData existing(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().get(FACTORY, NAME);
    }

    public Entry entry(UUID player) {
        return entries.getOrDefault(player, UNSEEN);
    }

    public Entry scheduledEntry(UUID player) {
        var first = entry(player);
        var follow = followUps.get(player);
        return follow == null ? first : new Entry(Stage.BOOKED, follow.day(), first.revision(), follow.teacherArrived());
    }

    /** Project a just-expired booking even between a clock change and the calendar's next tick. */
    Entry observedEntry(UUID player, long dayTime) {
        Entry scheduled = scheduledEntry(player);
        if (scheduled.stage() != Stage.BOOKED) return scheduled;
        long today = Math.floorDiv(dayTime, TICKS_PER_DAY);
        if (scheduled.day() > today || (scheduled.day() == today
                && Math.floorMod(dayTime, TICKS_PER_DAY) < END_OF_MORNING)) return scheduled;
        if (followUps.containsKey(player)) return entry(player);
        return new Entry(scheduled.teacherArrived() ? Stage.LAPSED : Stage.TEACHER_LATE, 0, scheduled.revision(), false);
    }

    boolean observesDeparture(UUID player, long dayTime) {
        return owns(player, departure) && departure.day() == Math.floorDiv(dayTime, TICKS_PER_DAY)
                && Math.floorMod(dayTime, TICKS_PER_DAY) < END_OF_MORNING;
    }

    public boolean demonstrationSeen(UUID player) {
        return demonstrationSeen.contains(player);
    }

    public boolean passed(UUID player) {
        return graduates.containsKey(player);
    }

    public boolean giftPending(UUID player) {
        return graduates.get(player) == GiftStatus.PENDING;
    }

    public boolean giftClaimed(UUID player) {
        return graduates.get(player) == GiftStatus.CLAIMED;
    }

    public boolean readable() {
        return unreadable == null;
    }

    public boolean teacherMissing() {
        return teacherMissing;
    }

    /** Called only for confirmed removal from the Overworld. An unloaded teacher still keeps her appointments. */
    public void teacherLeft() {
        if (teacherMissing || unreadable != null) return;
        teacherMissing = true;
        waitingAfterMeetingDay = null;
        revokeDeparture();
        if (inProgress != null) endDeparture(inProgress.owner(), inProgress.revision());
        for (UUID owner : bookings.values()) expire(owner, Stage.TEACHER_LATE);
        bookings.clear();
        setDirty();
    }

    public void teacherReturned() {
        if (!teacherMissing) return;
        teacherMissing = false;
        setDirty();
    }

    public boolean inviteOnce(UUID player) {
        if (teacherMissing || unreadable != null || entry(player).stage() != Stage.UNSEEN) return false;
        transition(player, Stage.INVITED, 0);
        return true;
    }

    public boolean reinvite(UUID player, long revision) {
        Entry current = entry(player);
        if (teacherMissing || current.revision() != revision || !current.stage().canBook()) return false;
        // A reopened invitation supersedes any reply still in flight from the previous screen.
        transition(player, Stage.INVITED, 0);
        return true;
    }

    public boolean postpone(UUID player, long revision) {
        Entry current = entry(player);
        if (current.revision() != revision || current.stage() != Stage.INVITED) return false;
        transition(player, Stage.POSTPONED, 0);
        return true;
    }

    public boolean accept(UUID player, long revision, long dayTime) {
        reconcile(dayTime);
        Entry current = entry(player);
        if (teacherMissing || current.revision() != revision || !current.stage().canBook()) return false;
        long day = reserveNext(player, dayTime);
        transition(player, Stage.BOOKED, day);
        return true;
    }

    public boolean rebook(UUID player, long revision, long dayTime) {
        if (!canRebook(player, dayTime) || entry(player).revision() != revision) return false;
        followUps.put(player, new Booking(reserveNext(player, dayTime), false));
        transition(player, Stage.MET, entry(player).day());
        return true;
    }

    public boolean canRebook(UUID player, long dayTime) {
        reconcile(dayTime);
        return !teacherMissing && entry(player).stage() == Stage.MET && !passed(player)
                && !followUps.containsKey(player) && !owns(player, departure) && !owns(player, inProgress);
    }

    private long reserveNext(UUID player, long dayTime) {
        long day = Math.floorDiv(dayTime, TICKS_PER_DAY) + 1;
        while (bookings.containsKey(day) || completedDays.contains(day)) day++;
        bookings.put(day, player);
        return day;
    }

    public boolean cancel(UUID player, long revision, long dayTime) {
        reconcile(dayTime);
        Entry current = scheduledEntry(player);
        if (current.revision() != revision || current.stage() != Stage.BOOKED) return false;
        bookings.remove(current.day());
        if (followUps.remove(player) != null) transition(player, Stage.MET, entry(player).day());
        else transition(player, Stage.CANCELLED, 0);
        return true;
    }

    /** Expire all skipped mornings, including when the village and all its residents are unloaded. */
    public void reconcile(long dayTime) {
        long today = Math.floorDiv(dayTime, TICKS_PER_DAY);
        boolean morning = Math.floorMod(dayTime, TICKS_PER_DAY) < END_OF_MORNING;
        if (waitingAfterMeetingDay != null && (waitingAfterMeetingDay != today || !morning)) {
            waitingAfterMeetingDay = null;
            revokeDeparture();
            setDirty();
        }
        if (today < lastReconciledDay) {
            for (UUID owner : bookings.tailMap(today, false).values()) {
                if (scheduledEntry(owner).teacherArrived()) recordTeacherPresence(owner, false);
            }
        }
        lastReconciledDay = today;
        long firstValidDay = morning ? today : today + 1;
        while (!bookings.isEmpty() && bookings.firstKey() < firstValidDay) {
            UUID player = bookings.pollFirstEntry().getValue();
            Stage reason = scheduledEntry(player).teacherArrived() ? Stage.LAPSED : Stage.TEACHER_LATE;
            expire(player, reason);
        }
    }

    private void expire(UUID player, Stage reason) {
        if (followUps.remove(player) != null) transition(player, Stage.MET, entry(player).day());
        else transition(player, reason, 0);
        expiryNotices.put(player, reason);
    }

    public @Nullable UUID ownerInWindow(long dayTime) {
        reconcile(dayTime);
        if (Math.floorMod(dayTime, TICKS_PER_DAY) >= END_OF_MORNING) return null;
        return bookings.get(Math.floorDiv(dayTime, TICKS_PER_DAY));
    }

    /** Movement starts late on the previous night; only the morning itself admits a meeting. */
    public boolean journeyShouldTravel(long dayTime) {
        reconcile(dayTime);
        if (teacherMissing || !readable()) return false;
        long today = Math.floorDiv(dayTime, TICKS_PER_DAY);
        long time = Math.floorMod(dayTime, TICKS_PER_DAY);
        if (time < END_OF_MORNING) return waitingAfterMeetingDay != null || bookings.containsKey(today);
        return time >= DEPARTURE_TIME && bookings.containsKey(today + 1);
    }

    /** Call only after the real Roxy has reached the gate. True once per appointment. */
    public boolean markTeacherArrived(UUID owner, long dayTime) {
        if (!owner.equals(ownerInWindow(dayTime))) return false;
        if (scheduledEntry(owner).teacherArrived()) return false;
        recordTeacherPresence(owner, true);
        return true;
    }

    private void recordTeacherPresence(UUID owner, boolean present) {
        // Arrival is evidence for the expiry decision. The owner's existing cancel control stays valid.
        Booking follow = followUps.get(owner);
        if (follow != null) followUps.put(owner, new Booking(follow.day(), present));
        else {
            Entry current = entry(owner);
            entries.put(owner, new Entry(Stage.BOOKED, current.day(), current.revision(), present));
        }
        setDirty();
    }

    /** teacherAtGateNow is a fresh physical check by the server handling this interaction. */
    public boolean meet(UUID player, long dayTime, boolean teacherAtGateNow) {
        if (!player.equals(ownerInWindow(dayTime)) || !teacherAtGateNow) return false;
        long day = scheduledEntry(player).day();
        boolean follow = followUps.remove(player) != null;
        bookings.remove(day);
        completedDays.add(day);
        waitingAfterMeetingDay = day;
        transition(player, Stage.MET, follow ? entry(player).day() : day);
        departure = new Departure(player, day, entry(player).revision());
        return true;
    }

    private static boolean owns(UUID owner, @Nullable Departure right) {
        return right != null && right.owner().equals(owner);
    }

    private void revokeDeparture() {
        if (departure == null) return;
        UUID owner = departure.owner();
        departure = null;
        transition(owner, Stage.MET, entry(owner).day());
    }

    public boolean canDepart(UUID player, long dayTime) {
        reconcile(dayTime);
        return owns(player, departure);
    }

    /** Returns a token identifying this one attempt. Zero means no departure was consumed. */
    public long consumeDeparture(UUID player, long dayTime) {
        if (inProgress != null || !canDepart(player, dayTime)) return 0;
        long day = departure.day();
        departure = null;
        waitingAfterMeetingDay = null;
        transition(player, Stage.MET, entry(player).day());
        long token = entry(player).revision();
        inProgress = new Departure(player, day, token);
        return token;
    }

    public boolean finishDemonstration(UUID player, long token) {
        if (!matchesDeparture(player, token) || !demonstrationSeen.add(player)) return false;
        transition(player, Stage.MET, entry(player).day());
        return true;
    }

    private boolean matchesDeparture(UUID player, long token) {
        return token > 0 && owns(player, inProgress) && inProgress.revision() == token;
    }

    private boolean currentTrip(ServerPlayer player, long token) {
        return matchesDeparture(player.getUUID(), token)
                && inProgress.day() == Math.floorDiv(player.serverLevel().getDayTime(), TICKS_PER_DAY);
    }

    private boolean liveStudent(ServerPlayer player) {
        ServerLevel world = player.serverLevel();
        return world.getServer().isSameThread() && world.dimension() == Level.OVERWORLD
                && world.getEntity(player.getUUID()) == player && player.isAlive() && !player.isRemoved()
                && !player.isSpectator() && !player.isFakePlayer() && this == existing(world);
    }

    /** The active scene validates the field position and the successful spell on this same server tick. */
    public boolean markPassed(ServerPlayer player, long departureToken) {
        UUID owner = player.getUUID();
        if (!liveStudent(player) || !currentTrip(player, departureToken) || !demonstrationSeen(owner)
                || passed(owner)) return false;
        graduates.put(owner, GiftStatus.PENDING);
        transition(owner, Stage.MET, entry(owner).day());
        syncGraduation(player);
        return true;
    }

    /** A rejoining graduate can recover the journal entry independently of the gift and the spell bar. */
    public static void syncGraduation(ServerPlayer player) {
        if (player.isFakePlayer() || !player.serverLevel().getServer().isSameThread()) return;
        var exam = existing(player.serverLevel());
        if (exam == null || !exam.passed(player.getUUID())) return;
        exam.restoreGiftReceipt(player);
        if (player.getData(ModAttachments.KNOWLEDGE).learn(CUMULONIMBUS)) player.syncData(ModAttachments.KNOWLEDGE);
        StoryAdvancements.onGraduationPassed(player);
    }

    /** Called at the gift cue, while this student still owns the active excursion. */
    public GiftResult tryGiveGift(ServerPlayer player, RoxyTutorEntity tutor, long departureToken) {
        if (!currentTrip(player, departureToken)) return GiftResult.UNAVAILABLE;
        return deliverGift(player, tutor);
    }

    /** A later conversation must reach the original tutor, including after a server restart. */
    public GiftResult tryGiveGift(ServerPlayer player, RoxyTutorEntity tutor) {
        if (inProgress != null || !tutor.validConversationPlayer(player)) return GiftResult.UNAVAILABLE;
        return deliverGift(player, tutor);
    }

    private GiftResult deliverGift(ServerPlayer player, RoxyTutorEntity tutor) {
        UUID owner = player.getUUID();
        if (!liveStudent(player) || !giftPending(owner) || teacherMissing || tutor.level() != player.level()
                || !GraduationJourney.isVillageTutor(tutor)) return GiftResult.UNAVAILABLE;
        if (restoreGiftReceipt(player)) return GiftResult.UNAVAILABLE;
        var inventory = player.getInventory();
        // Vanilla creative inventory can report success by discarding an item when all slots are full.
        if (inventory.getFreeSlot() < 0 || !inventory.add(ModContent.MIGURD_AMULET.get().getDefaultInstance()))
            return GiftResult.FULL;
        var playerData = player.getPersistentData();
        var persisted = playerData.getCompound(Player.PERSISTED_NBT_TAG);
        persisted.putUUID(AMULET_RECEIPT, tutor.getUUID());
        playerData.put(Player.PERSISTED_NBT_TAG, persisted);
        markGiftClaimed(owner);
        inventory.setChanged();
        player.inventoryMenu.broadcastFullState();
        return GiftResult.GIVEN;
    }

    /** Disconnect can save the inventory before the next world save. Its receipt also survives respawn and loss. */
    private boolean restoreGiftReceipt(ServerPlayer player) {
        UUID who = player.getUUID();
        var persisted = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        if (!giftPending(who) || !persisted.hasUUID(AMULET_RECEIPT)) return false;
        var plan = GraduationJourney.villagePlan(player.serverLevel().getServer().overworld());
        if (plan == null || !GraduationJourney.plannedTutorId(plan).equals(persisted.getUUID(AMULET_RECEIPT))) return false;
        markGiftClaimed(who);
        return true;
    }

    private void markGiftClaimed(UUID owner) {
        graduates.put(owner, GiftStatus.CLAIMED);
        transition(owner, Stage.MET, entry(owner).day());
    }

    public void endDeparture(UUID player, long token) {
        if (!matchesDeparture(player, token)) return;
        inProgress = null;
        if (!passed(player)) transition(player, Stage.MET, entry(player).day());
    }

    /** Consumes only this player's pending expiry message, including after a restart. */
    public @Nullable Stage takeExpiryNotice(UUID player) {
        Stage notice = expiryNotices.remove(player);
        if (notice != null) setDirty();
        return notice;
    }

    private void transition(UUID player, Stage stage, long day) {
        long revision = entry(player).revision() + 1;
        entries.put(player, new Entry(stage, day, revision, stage == Stage.MET));
        expiryNotices.remove(player);
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (unreadable != null) return unreadable.copy();
        tag.putInt("format", FORMAT);
        tag.putBoolean("teacher_missing", teacherMissing);
        // A student may now have met on several different mornings. The first MET entry stores only the first one.
        tag.putLongArray("completed_days", completedDays.stream().mapToLong(Long::longValue).sorted().toArray());
        if (waitingAfterMeetingDay == null) tag.remove("waiting_after_meeting_day");
        else tag.putLong("waiting_after_meeting_day", waitingAfterMeetingDay);
        if (departure != null) {
            CompoundTag right = new CompoundTag();
            right.putUUID("owner", departure.owner());
            right.putLong("day", departure.day());
            right.putLong("revision", departure.revision());
            tag.put("departure", right);
        } else tag.remove("departure");
        ListTag players = new ListTag();
        entries.forEach((id, entry) -> {
            CompoundTag player = new CompoundTag();
            player.putUUID("player", id);
            player.putString("stage", entry.stage().name());
            player.putLong("revision", entry.revision());
            if (entry.stage() == Stage.BOOKED || entry.stage() == Stage.MET) player.putLong("day", entry.day());
            if (entry.teacherArrived()) player.putBoolean("teacher_arrived", true);
            Stage reason = expiryNotices.get(id);
            if (reason != null) player.putString("expiry_reason", reason.name());
            Booking follow = followUps.get(id);
            if (follow != null) {
                player.putLong("next_meeting_day", follow.day());
                player.putBoolean("next_meeting_arrival", follow.teacherArrived());
            }
            if (demonstrationSeen(id)) player.putBoolean("demonstration_seen", true);
            GiftStatus gift = graduates.get(id);
            if (gift != null) player.putString("graduation_gift", gift.name());
            players.add(player);
        });
        tag.put("players", players);
        return tag;
    }

    public static GraduationExamData load(CompoundTag tag, HolderLookup.Provider registries) {
        GraduationExamData data = new GraduationExamData();
        if (tag.isEmpty()) return data;
        try {
            int format = tag.getInt("format");
            if (format < 1 || format > FORMAT || !(tag.get("players") instanceof ListTag players)
                    || (!players.isEmpty() && players.getElementType() != Tag.TAG_COMPOUND)) {
                throw new IllegalArgumentException("Unsupported graduation calendar format");
            }
            for (int i = 0; i < players.size(); i++) data.restore(players.getCompound(i), format);
            data.teacherMissing = tag.getBoolean("teacher_missing");
            if (format >= 2) {
                for (long day : tag.getLongArray("completed_days")) {
                    if (data.bookings.containsKey(day)) throw new IllegalArgumentException("Completed morning has a booking");
                    data.completedDays.add(day);
                }
            }
            if (!data.teacherMissing && tag.contains("waiting_after_meeting_day", Tag.TAG_LONG)) {
                long day = tag.getLong("waiting_after_meeting_day");
                if (data.completedDays.contains(day)) data.waitingAfterMeetingDay = day;
            }
            if (format >= 2 && tag.contains("departure", Tag.TAG_COMPOUND)) {
                CompoundTag right = tag.getCompound("departure");
                UUID owner = right.getUUID("owner");
                long day = right.getLong("day"), revision = right.getLong("revision");
                Entry first = data.entry(owner);
                if (!right.contains("day", Tag.TAG_LONG) || first.stage() != Stage.MET || first.revision() != revision
                        || data.waitingAfterMeetingDay == null || data.waitingAfterMeetingDay != day
                        || data.followUps.containsKey(owner) || data.passed(owner))
                    throw new IllegalArgumentException("Invalid departure permit");
                data.departure = new Departure(owner, day, revision);
            }
            return data;
        } catch (RuntimeException invalid) {
            JoblessReincarnation.LOGGER.warn("Could not read the graduation calendar; preserving its saved data", invalid);
            GraduationExamData preserved = new GraduationExamData();
            preserved.unreadable = tag.copy();
            return preserved;
        }
    }

    private void restore(CompoundTag player, int format) {
        UUID id = player.getUUID("player");
        Stage stage = Stage.valueOf(player.getString("stage"));
        long revision = player.getLong("revision");
        if (entries.containsKey(id) || stage == Stage.UNSEEN || revision < 1) {
            throw new IllegalArgumentException("Invalid player record");
        }
        long day = player.getLong("day");
        if (stage == Stage.BOOKED || stage == Stage.MET) {
            if (!player.contains("day", Tag.TAG_LONG) || bookings.containsKey(day) || completedDays.contains(day)) {
                throw new IllegalArgumentException("Invalid or duplicate appointment date");
            }
            if (stage == Stage.BOOKED) bookings.put(day, id);
            else completedDays.add(day);
        }
        boolean arrived = stage == Stage.MET || (stage == Stage.BOOKED && player.getBoolean("teacher_arrived"));
        entries.put(id, new Entry(stage, day, revision, arrived));
        if (format == 1) {
            if ((stage == Stage.LAPSED || stage == Stage.TEACHER_LATE) && player.getBoolean("expiry_notice"))
                expiryNotices.put(id, stage);
            return;
        }
        if (player.getBoolean("demonstration_seen")) {
            if (stage != Stage.MET) throw new IllegalArgumentException("Demonstration without a meeting");
            demonstrationSeen.add(id);
        }
        if (format >= 3 && player.contains("graduation_gift")) {
            if (!demonstrationSeen(id)) throw new IllegalArgumentException("Graduation without a demonstration");
            graduates.put(id, GiftStatus.valueOf(player.getString("graduation_gift")));
        }
        if (player.contains("next_meeting_day", Tag.TAG_LONG)) {
            long next = player.getLong("next_meeting_day");
            if (stage != Stage.MET || passed(id) || bookings.containsKey(next) || completedDays.contains(next))
                throw new IllegalArgumentException("Invalid continuation booking");
            followUps.put(id, new Booking(next, player.getBoolean("next_meeting_arrival")));
            bookings.put(next, id);
        }
        if (player.contains("expiry_reason", Tag.TAG_STRING)) {
            Stage reason = Stage.valueOf(player.getString("expiry_reason"));
            if (reason != Stage.LAPSED && reason != Stage.TEACHER_LATE) throw new IllegalArgumentException("Invalid expiry reason");
            expiryNotices.put(id, reason);
        }
    }
}
