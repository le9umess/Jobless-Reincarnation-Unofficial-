package dev.joblessreincarnation.worldgen.demon;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

/**
 * Personal conversation and road checkpoints. The caller owns the actual scene,
 * distance, speaker lease and live choice revision. No story, item or trip is inferred.
 */
public record FirstFireProgress(UUID world, UUID batch, UUID player, Step step) {
    private static final int FORMAT = 1;

    public FirstFireProgress {
        Objects.requireNonNull(world);
        Objects.requireNonNull(batch);
        Objects.requireNonNull(player);
        Objects.requireNonNull(step);
    }

    public boolean belongsTo(ServerPlayer p) {
        var server = p.serverLevel().getServer();
        var opened = DemonWorlds.snapshot(p.serverLevel());
        return server.isSameThread() && server.getPlayerList().getPlayer(p.getUUID()) == p
                && player.equals(p.getUUID()) && opened != null && opened.open()
                && opened.identity().world().equals(world) && opened.departure().id().equals(batch);
    }

    public enum Step {
        NEW, ASK_FIRST, WAKE_FIRST, NAME_AFTER_WAKE, CALM_AFTER_ASK, FRIENDS,
        READY, TRAVELLING, WARNED, CLEARED, VILLAGE;

        public boolean canAdvanceTo(Step next) {
            return switch (this) {
                case NEW -> next == ASK_FIRST || next == WAKE_FIRST;
                case ASK_FIRST -> next == CALM_AFTER_ASK;
                case WAKE_FIRST -> next == NAME_AFTER_WAKE;
                case NAME_AFTER_WAKE, CALM_AFTER_ASK -> next == FRIENDS;
                case FRIENDS -> next == READY;
                case READY -> next == TRAVELLING;
                case TRAVELLING -> next == WARNED;
                case WARNED -> next == CLEARED;
                case CLEARED -> next == VILLAGE;
                case VILLAGE -> false;
            };
        }
    }

    /** Read at admission or diary refresh, never as a per-tick predicate. A missing file stays absent. */
    public static FirstFireProgress read(ServerPlayer owner) throws IOException {
        var store = current(owner);
        if (store == null) throw new IOException("First fire requires a connected owner in a verified open save");
        return store.read();
    }

    /** Current receipt only. Late travellers need neither a curtain receipt nor a place on the opening roster. */
    public static boolean visiting(ServerPlayer owner) throws IOException {
        var store = current(owner);
        return store != null && present(owner, store);
    }

    /** Commit exactly one confirmed step. A stale or repeated response never counts as a new transition. */
    public FirstFireProgress advance(ServerPlayer owner, Step next) throws IOException {
        var store = current(owner);
        if (store == null || !present(owner, store)) throw new IOException("No current first-fire visit");
        return store.advance(this, next);
    }

    private static @Nullable Store current(ServerPlayer p) {
        var level = p.serverLevel();
        var server = level.getServer();
        if (!server.isSameThread() || p.isFakePlayer() || p.isRemoved() || p.connection == null
                || p.connection.player != p || p.hasDisconnected() || !p.connection.isAcceptingMessages()
                || server.getPlayerList().getPlayer(p.getUUID()) != p
                || server.getLevel(level.dimension()) != level || level.getEntity(p.getUUID()) != p) return null;
        var opened = DemonWorlds.snapshot(level);
        if (DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN || opened == null || !opened.open()) return null;
        var data = server.getWorldPath(LevelResource.ROOT).resolve("data");
        return new Store(data, opened, p.getUUID());
    }

    private static boolean present(ServerPlayer p, Store store) throws IOException {
        if (p.serverLevel().dimension() != Level.OVERWORLD || !p.isAlive() || p.isSpectator()
                || p.wonGame || p.isChangingDimension() || VoyageService.hasTrip(p)) return false;
        try {
            var pass = VoyagePass.read(p.serverLevel(), store.opened(), store.player());
            return store.admits(pass, ChapterOrigin.read(p));
        } catch (RuntimeException invalid) {
            throw new IOException("Unreadable first-fire travel credentials", invalid);
        }
    }

    private CompoundTag encode() {
        var tag = new CompoundTag();
        tag.putInt("format", FORMAT);
        tag.putUUID("world", world);
        tag.putUUID("batch", batch);
        tag.putUUID("player", player);
        tag.putString("step", step.name());
        return tag;
    }

    /** Disk operations shared with isolated GameTest fixtures. Never writes NEW. */
    record Store(Path data, DemonLedger.Snapshot opened, UUID player) {
        Store {
            if (!opened.open()) throw new IllegalArgumentException("First fire requires OPEN");
        }

        boolean admits(@Nullable VoyagePass pass, @Nullable ChapterOrigin origin) throws IOException {
            if (pass == null || !pass.belongsTo(opened, player) || !pass.visited()
                    || pass.pending() || pass.leg() != VoyagePass.Leg.AT_CAMP) return false;
            // An opening traveller keeps GATHERED until the first return. RETURNING can
            // survive a restart while the old-format pass still says AT_CAMP.
            if (origin == null) return true;
            if (!player.equals(origin.player()) || !opened.identity().world().equals(origin.world())) return false;
            if (origin.stage() == ChapterOrigin.Stage.GATHERED)
                return pass.batch().equals(origin.batch()) && opened.departure().roster().contains(player);
            if (origin.stage() != ChapterOrigin.Stage.HOME) return false;
            if (origin.target() == null) return true;
            // A crash may have published HOME before closing the pass. Do not use that old AT_CAMP.
            var store = new ChapterOrigin.Store(data, opened, player);
            var proof = new ChapterReturnService.Journal(store).load(origin);
            return proof.kind() == ChapterReturnService.Kind.DONE && proof.matches(origin)
                    && (proof.camp() == null || !pass.operation().equals(proof.camp().operation()));
        }

        Path file() { return data.resolve("jobless_first_fire").resolve(player + ".dat"); }

        private FirstFireProgress at(Step step) {
            return new FirstFireProgress(opened.identity().world(), opened.departure().id(), player, step);
        }

        FirstFireProgress read() throws IOException {
            var path = file();
            if (!Files.notExists(path.getParent(), LinkOption.NOFOLLOW_LINKS)
                    && !Files.isDirectory(path.getParent(), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Unexpected first-fire directory");
            if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return at(Step.NEW);
            try {
                var data = DemonLedger.read(path);
                var value = at(Step.valueOf(data.getString("step")));
                if (value.step == Step.NEW || !value.encode().equals(data))
                    throw new IOException("Foreign or unsupported first-fire checkpoint");
                return value;
            } catch (RuntimeException bad) {
                throw new IOException("Invalid first-fire checkpoint", bad);
            }
        }

        FirstFireProgress advance(FirstFireProgress expected, Step next) throws IOException {
            if (!expected.step.canAdvanceTo(next)) throw new IOException("Invalid first-fire transition");
            if (!expected.equals(read())) throw new IOException("Stale first-fire checkpoint");
            var updated = at(next);
            DemonLedger.publish(file(), expected.step == Step.NEW ? null : expected.encode(), updated.encode());
            return updated;
        }
    }
}
