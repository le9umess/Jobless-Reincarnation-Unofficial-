package dev.joblessreincarnation.worldgen.demon;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The first chapter gathering only. The scene owns admission, transfer and vanilla ACKs.
 * No inventory, world phase, old trip or personal story state is advanced by this file.
 */
public record ChapterOrigin(UUID world, UUID batch, UUID player, Stage stage,
                            Spot source, Spot safe, Spot field, @Nullable Spot from, @Nullable Spot target) {
    public enum Stage { PREPARED, GATHERED, RETURNING, HOME }
    public enum Recovery { UNMOVED, AT_FIELD, AT_DESTINATION, RETRY_RETURN, ELSEWHERE, NONE }
    public enum Status { WAITING, READY, FAILED }

    public record Spot(ResourceKey<Level> dimension, Vec3 feet, float yaw, float pitch) {
        public Spot {
            Objects.requireNonNull(dimension);
            if (!(Math.abs(feet.x) < 30_000_000 && Math.abs(feet.z) < 30_000_000
                    && feet.y >= DimensionType.MIN_Y && feet.y <= DimensionType.MAX_Y
                    && Float.isFinite(yaw) && Math.abs(pitch) <= 90))
                throw new IllegalArgumentException("Invalid chapter coordinates");
        }

        public static Spot of(ServerPlayer p) {
            return new Spot(p.serverLevel().dimension(), p.position(), p.getYRot(), p.getXRot());
        }

        public boolean matches(ServerPlayer p) {
            return dimension == p.serverLevel().dimension() && feet.distanceToSqr(p.position()) <= 1.0e-6;
        }

        boolean matches(Spot actual) {
            return dimension == actual.dimension && feet.distanceToSqr(actual.feet) <= 1.0e-6;
        }

        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putString("dimension", dimension.location().toString());
            tag.putDouble("x", feet.x);
            tag.putDouble("y", feet.y);
            tag.putDouble("z", feet.z);
            tag.putFloat("yaw", yaw);
            tag.putFloat("pitch", pitch);
            return tag;
        }

        static Spot parse(CompoundTag tag) {
            var key = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(tag.getString("dimension")));
            return new Spot(key, new Vec3(tag.getDouble("x"), tag.getDouble("y"), tag.getDouble("z")),
                    tag.getFloat("yaw"), tag.getFloat("pitch"));
        }
    }

    public ChapterOrigin {
        Objects.requireNonNull(stage);
        Objects.requireNonNull(player);
        if (world.version() != 4 || world.variant() != 2 || batch.version() != 4 || batch.variant() != 2
                || field.dimension != Level.OVERWORLD || safe.dimension != source.dimension
                || source.feet.distanceToSqr(safe.feet) > 64
                || safe.yaw != source.yaw || safe.pitch != source.pitch
                || (from == null) != (target == null)
                || (stage == Stage.RETURNING && target == null)
                || (target != null && (stage == Stage.PREPARED || stage == Stage.GATHERED
                    || target.dimension != Level.OVERWORLD && target.dimension != source.dimension
                    || target.yaw != source.yaw || target.pitch != source.pitch)))
            throw new IllegalArgumentException("Invalid chapter origin");
    }

    public boolean pending() { return stage != Stage.HOME; }

    public Recovery recovery(ServerPlayer p) throws IOException {
        if (!equals(read(p))) throw new IOException("Stale chapter recovery");
        return classify(Spot.of(p));
    }

    Recovery classify(Spot actual) {
        return switch (stage) {
            case HOME -> Recovery.NONE;
            case PREPARED -> source.matches(actual) ? Recovery.UNMOVED
                    : field.matches(actual) ? Recovery.AT_FIELD : Recovery.ELSEWHERE;
            case GATHERED -> field.matches(actual) ? Recovery.AT_FIELD : Recovery.ELSEWHERE;
            case RETURNING -> target.matches(actual) ? Recovery.AT_DESTINATION
                    : from.matches(actual) ? Recovery.RETRY_RETURN : Recovery.ELSEWHERE;
        };
    }

    /** Only inspect already-loaded columns here. Swim/fly origins need a nearby dry foothold. */
    public static @Nullable Spot safeSource(ServerPlayer p) {
        if (!mobile(p) || !p.serverLevel().isInWorldBounds(p.blockPosition())) return null;
        var level = p.serverLevel();
        var overworld = level.getServer().overworld();
        if (level != overworld && (!p.canChangeDimensions(level, overworld)
                || !p.canChangeDimensions(overworld, level))) return null;
        return ChapterLanding.nearby(level, p, Spot.of(p));
    }

    public static @Nullable ChapterOrigin read(ServerPlayer p) throws IOException {
        return store(p).read();
    }

    /** Shared by the countdown survey and the later write-ahead reservation. Never loads terrain. */
    public static boolean safeField(ServerLevel level, ServerPlayer p, Vec3 feet) {
        return level == p.serverLevel().getServer().overworld() && level.getServer().isSameThread()
                && ChapterLanding.safe(level, p, new Spot(Level.OVERWORLD, feet, 0, 0));
    }

    /** Call only for a selected participant immediately before transferring to the reserved field. */
    public static boolean prepare(ServerPlayer p, UUID batch, Spot field) throws IOException {
        var s = store(p);
        if (s.snapshot.open() || !mobile(p) || field.dimension != Level.OVERWORLD
                || !p.serverLevel().isInWorldBounds(p.blockPosition())) return false;
        var old = s.read();
        var source = Spot.of(p);
        if (old != null && old.pending())
            return old.batch.equals(batch) && old.stage == Stage.PREPARED && old.field.equals(field) && !s.rollback(old)
                    && old.source.matches(source) && ChapterLanding.safe(p.serverLevel(), p, old.safe)
                    && safeField(p.serverLevel().getServer().overworld(), p, field.feet());
        var safe = safeSource(p);
        if (safe == null || !safeField(p.serverLevel().getServer().overworld(), p, field.feet())) return false;
        var next = new ChapterOrigin(s.snapshot.identity().world(), batch, p.getUUID(),
                Stage.PREPARED, source, safe, field, null, null);
        s.write(old, next);
        return true;
    }

    /** Keep the record returned by read() with the current connection and ACK id. */
    public boolean confirmGathered(ServerPlayer p) throws IOException {
        var s = store(p);
        if (!equals(s.read()) || !mobile(p) || !field.matches(p)
                || !ChapterLanding.safe(p.serverLevel(), p, field)) return false;
        if (stage == Stage.GATHERED) return !s.rollback(this);
        if (stage != Stage.PREPARED || s.snapshot.open() || s.rollback(this)) return false;
        s.write(this, changed(Stage.GATHERED, null, null));
        return true;
    }

    public static boolean confirmGathered(ServerPlayer p, UUID batch) throws IOException {
        var record = read(p);
        return record != null && record.batch.equals(batch) && record.confirmGathered(p);
    }

    /** The original location can have been in water. Cancellation never teleports or changes blocks. */
    public boolean cancelUnmoved(ServerPlayer p) throws IOException {
        var s = store(p);
        if (!equals(s.read()) || !mobile(p) || !source.matches(p) || s.snapshot.open() && !s.rollback(this)) return false;
        if (stage == Stage.HOME && target == null) return true;
        if (stage != Stage.PREPARED) return false;
        s.write(this, changed(Stage.HOME, null, null));
        return true;
    }

    public static boolean cancelUnmoved(ServerPlayer p, UUID batch) throws IOException {
        var record = read(p);
        return record != null && record.batch.equals(batch) && record.cancelUnmoved(p);
    }

    /** For a rollback before OPEN, or a first return explicitly authorized by the travel service.
     * Reading the file, logging in and querying recovery never start a transfer. */
    public static ReturnPlan beginReturn(ServerPlayer p) throws IOException {
        var s = store(p);
        var record = s.read();
        if (record == null || !record.pending()) throw new IOException("No chapter return pending");
        return new ReturnPlan(p, s, record);
    }

    public static ReturnPlan beginReturn(ServerPlayer p, UUID batch) throws IOException {
        var plan = beginReturn(p);
        if (!plan.record.batch.equals(batch)) throw new IOException("Wrong chapter batch");
        return plan;
    }

    /** A live request owns one expiring region ticket at most. Always close on stop, including ACK timeout. */
    public static final class ReturnPlan implements AutoCloseable {
        private final ServerPlayer owner;
        private final net.minecraft.server.network.ServerGamePacketListenerImpl connection;
        private final Store store;
        private final Spot start;
        private final ChapterLanding search;
        private ChapterOrigin record;
        private int readyAt;
        private boolean closed, ready;

        private ReturnPlan(ServerPlayer p, Store store, ChapterOrigin record) throws IOException {
            if (!mobile(p) || record.stage == Stage.PREPARED && (store.snapshot.open() && !store.rollback(record) || record.source.matches(p)))
                throw new IOException("Not eligible for a chapter return");
            this.owner = p;
            this.connection = p.connection;
            this.store = store;
            this.record = record;
            start = Spot.of(p);
            search = new ChapterLanding(p, record, store.snapshot.identity().home());
        }

        public Status advance() throws IOException {
            if (closed) return Status.FAILED;
            if (ready) return owner.serverLevel().getServer().getTickCount() == readyAt ? Status.READY : fail();
            try {
                if (!mobile(owner) || connection != owner.connection || !start.matches(owner)
                        || DemonWorlds.snapshot(owner.serverLevel()) != store.snapshot) return fail();
                var status = search.advance(owner);
                if (status == Status.FAILED) return fail();
                if (status == Status.READY) {
                    var next = record.changed(Stage.RETURNING, start, search.position());
                    store.write(record, next);
                    record = next;
                    readyAt = owner.serverLevel().getServer().getTickCount();
                    ready = true;
                }
                return status;
            } catch (IOException | RuntimeException problem) {
                close();
                throw problem;
            }
        }

        /** Consume READY in the same server tick, before any other travel or placement. */
        public Spot destination() {
            if (!ready || closed) throw new IllegalStateException("No confirmed return target");
            return record.target;
        }

        ChapterOrigin intent() {
            if (!ready || closed) throw new IllegalStateException("No confirmed return intent");
            return record;
        }

        public boolean confirmReturned(ServerPlayer p) throws IOException {
            return ready && !closed && p == owner && p.connection == connection && record.confirmReturned(p);
        }

        private Status fail() { close(); return Status.FAILED; }
        @Override public void close() {
            if (!closed) search.close();
            closed = true;
        }
    }

    /** Use after a correlated vanilla ACK, or after checking the actual endpoint on a fresh login. */
    public boolean confirmReturned(ServerPlayer p) throws IOException {
        var s = store(p);
        if (!equals(s.read()) || target == null || !mobile(p) || !target.matches(p)
                || !ChapterLanding.safe(p.serverLevel(), p, target)) return false;
        if (stage == Stage.HOME) return !s.snapshot.open() || batch.equals(s.snapshot.departure().id())
                && s.snapshot.departure().roster().contains(player);
        if (stage != Stage.RETURNING) return false;
        s.write(this, changed(Stage.HOME, from, target));
        return true;
    }

    public static boolean confirmReturned(ServerPlayer p, UUID batch) throws IOException {
        var record = read(p);
        return record != null && record.batch.equals(batch) && record.confirmReturned(p);
    }

    ChapterOrigin changed(Stage next, @Nullable Spot origin, @Nullable Spot dest) {
        return new ChapterOrigin(world, batch, player, next, source, safe, field, origin, dest);
    }

    private static boolean live(ServerPlayer p) {
        var level = p.serverLevel();
        var server = level.getServer();
        return server.isSameThread() && !p.isFakePlayer() && !p.isRemoved()
                && p.connection != null && p.connection.player == p && !p.hasDisconnected()
                && p.connection.isAcceptingMessages() && server.getPlayerList().getPlayer(p.getUUID()) == p
                && level.getEntity(p.getUUID()) == p;
    }

    private static boolean mobile(ServerPlayer p) {
        return live(p) && p.isAlive() && !p.wonGame && !p.isChangingDimension()
                && p.connection instanceof ChapterReturnService.TeleportState state && !state.jr$chapterPending()
                && !p.isSleeping() && !p.isPassenger() && !p.isVehicle() && p.getCamera() == p;
    }

    private static Store store(ServerPlayer p) throws IOException {
        if (!live(p)) throw new IOException("Chapter origin requires the connected server player");
        var level = p.serverLevel();
        var snapshot = DemonWorlds.snapshot(level);
        var phase = DemonWorlds.phase(level);
        if (snapshot == null || phase != (snapshot.open() ? DemonWorlds.Phase.OPEN : DemonWorlds.Phase.SEALED))
            throw new IOException("Chapter origin requires a verified world");
        var root = level.getServer().getWorldPath(LevelResource.ROOT);
        return new Store(root.resolve("data"), snapshot, p.getUUID());
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putInt("format", 1);
        tag.putUUID("world", world);
        tag.putUUID("batch", batch);
        tag.putUUID("player", player);
        tag.putString("stage", stage.name());
        tag.put("source", source.save());
        tag.put("safe", safe.save());
        tag.put("field", field.save());
        if (target != null) {
            tag.put("from", from.save());
            tag.put("target", target.save());
        }
        return tag;
    }

    record Store(Path data, DemonLedger.Snapshot snapshot, UUID player) {
        Path file() { return data.resolve("jobless_chapter_origin").resolve(player + ".dat"); }

        boolean rollback(ChapterOrigin r) throws IOException {
            return new ChapterReturnService.Journal(this).load(r).kind() == ChapterReturnService.Kind.ROLLBACK;
        }

        private ChapterOrigin decode(CompoundTag tag) throws IOException {
            try {
                var value = new ChapterOrigin(tag.getUUID("world"), tag.getUUID("batch"), tag.getUUID("player"),
                        Stage.valueOf(tag.getString("stage")), Spot.parse(tag.getCompound("source")),
                        Spot.parse(tag.getCompound("safe")), Spot.parse(tag.getCompound("field")),
                        tag.contains("from") ? Spot.parse(tag.getCompound("from")) : null,
                        tag.contains("target") ? Spot.parse(tag.getCompound("target")) : null);
                if (!value.world.equals(snapshot.identity().world()) || !value.player.equals(player)
                        || !value.save().equals(tag)) throw new IOException("Foreign or malformed chapter origin");
                // A completed, rolled-back attempt may predate this world's eventual opening.
                if (snapshot.open() && value.pending() && (value.stage == Stage.PREPARED
                        || !snapshot.departure().id().equals(value.batch)
                        || !snapshot.departure().roster().contains(player)) && !rollback(value))
                    throw new IOException("Chapter origin does not belong to the opening roster");
                return value;
            } catch (RuntimeException bad) {
                throw new IOException("Invalid chapter origin", bad);
            }
        }

        @Nullable ChapterOrigin read() throws IOException {
            var file = file();
            if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return null;
            try {
                var r = decode(DemonLedger.read(file));
                if (r.pending() && new ChapterReturnService.Journal(this).load(r).kind() == ChapterReturnService.Kind.DONE)
                    throw new IOException("Replayed a settled chapter return");
                return r;
            }
            catch (RuntimeException bad) { throw new IOException("Cannot read chapter origin", bad); }
        }

        void write(@Nullable ChapterOrigin old, ChapterOrigin next) throws IOException {
            if (!Objects.equals(old, read())) throw new IOException("Stale chapter transition");
            var tag = next.save();
            if (!next.equals(decode(tag))) throw new IOException("Chapter origin failed round trip");
            if (next.equals(old)) return;
            if (old == null || old.stage == Stage.HOME) {
                if (snapshot.open() || next.stage != Stage.PREPARED || old != null && old.batch.equals(next.batch))
                    throw new IOException("Cannot reuse a finished chapter");
                new ChapterReturnService.Journal(this).arm(next);
            } else {
                boolean valid = switch (next.stage) {
                    case PREPARED -> false;
                    case GATHERED -> !snapshot.open() && old.stage == Stage.PREPARED;
                    case RETURNING -> old.stage != Stage.PREPARED || !snapshot.open() || rollback(old);
                    case HOME -> old.stage == Stage.PREPARED && (!snapshot.open() || rollback(old)) && next.target == null
                            || old.stage == Stage.RETURNING && old.target.equals(next.target) && old.from.equals(next.from);
                };
                if (!valid || !next.equals(old.changed(next.stage, next.from, next.target)))
                    throw new IOException("Invalid chapter origin transition");
            }
            DemonLedger.publish(file(), old == null ? null : old.save(), tag);
        }
    }
}
