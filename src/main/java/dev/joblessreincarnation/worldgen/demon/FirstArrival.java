package dev.joblessreincarnation.worldgen.demon;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

/** A personal story checkpoint. VoyagePass remains the source of travel receipts. */
public record FirstArrival(UUID world, UUID batch, UUID player, Stage stage) {
    private static final int FORMAT = 1;

    public enum Stage { DREAM_PENDING, DEPARTURE_PENDING, ARRIVED }

    /** Projects a previously verified receipt into this player's current save without reading disk. */
    public boolean arrivedFor(ServerPlayer owner) {
        var level = owner.serverLevel();
        var server = level.getServer();
        UUID viewer = owner.getUUID();
        return server.isSameThread() && server.getPlayerList().getPlayer(viewer) == owner
                && arrivedFor(DemonWorlds.snapshot(level), viewer);
    }

    boolean arrivedFor(@Nullable DemonLedger.Snapshot opened, UUID viewer) {
        return stage == Stage.ARRIVED && player.equals(viewer) && opened != null && opened.open()
                && world.equals(opened.identity().world()) && batch.equals(opened.departure().id());
    }

    /** Returns null only when this player has no checkpoint in the verified open world. */
    public static @Nullable FirstArrival read(ServerPlayer owner) throws IOException {
        return store(owner).read();
    }

    /** Called by the opening session after this player passes the curtain and its OPEN commit succeeds. */
    static FirstArrival recordCurtain(ServerPlayer owner, DemonLedger.Snapshot sealedBefore,
                                      DemonLedger.Departure committedDeparture) throws IOException {
        return store(owner).recordCurtain(sealedBefore, committedDeparture);
    }

    /** Called by the player's server-side dream session on completion. */
    public static FirstArrival recordDreamComplete(ServerPlayer owner) throws IOException {
        return store(owner).recordDreamComplete();
    }

    /** Advances an existing checkpoint from the durable travel receipt. An absent checkpoint stays absent. */
    public static @Nullable FirstArrival reconcileArrival(ServerPlayer owner) throws IOException {
        var store = store(owner);
        return store.reconcileArrival(() -> {
            try {
                return VoyagePass.read(owner.serverLevel(), store.opened(), store.player());
            } catch (RuntimeException invalid) {
                throw new IOException("Unreadable voyage receipt", invalid);
            }
        });
    }

    // Write the intended audience before publishing OPEN. An interrupted preparation can leave
    // a file under an unused random batch id. It has no meaning until the authoritative ledger
    // names precisely that batch, roster, landing, atlas and world. Historical OPEN saves lack it.
    static void stage(Path data, DemonLedger.Snapshot before, DemonLedger.Departure departure) throws IOException {
        if (before.open() || !before.save().equals(readData(data.resolve(DemonLedger.FILE))))
            throw new IOException("Stale opening during audience preparation");
        var intended = new DemonLedger.Snapshot(before.identity(), before.atlas(), departure);
        for (var id : departure.roster()) {
            var store = new Store(data, intended, id);
            if (!Files.notExists(store.file(), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Will not overwrite an existing personal checkpoint");
        }
        DemonLedger.publish(staging(data, departure.id()), null, intended.save());
    }

    private static Path staging(Path data, UUID batch) {
        return data.resolve("jobless_first_arrival").resolve("audience").resolve(batch + ".dat");
    }

    private static Store store(ServerPlayer owner) throws IOException {
        var level = owner.serverLevel();
        var server = level.getServer();
        if (!server.isSameThread() || owner.isFakePlayer() || owner.isRemoved()
                || owner.connection == null || owner.connection.player != owner
                || owner.hasDisconnected() || !owner.connection.isAcceptingMessages()
                || server.getPlayerList().getPlayer(owner.getUUID()) != owner) {
            throw new IOException("First arrival needs the current logged-in player on the server thread");
        }
        var opened = DemonWorlds.snapshot(level);
        if (DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN || opened == null || !opened.open()) {
            throw new IOException("First arrival needs a verified open world");
        }
        var data = server.getWorldPath(LevelResource.ROOT).resolve("data");
        return new Store(data, opened, owner.getUUID());
    }

    private CompoundTag encode() {
        var tag = new CompoundTag();
        tag.putInt("format", FORMAT);
        tag.putUUID("world", world);
        tag.putUUID("batch", batch);
        tag.putUUID("player", player);
        tag.putString("stage", stage.name());
        return tag;
    }

    private static CompoundTag readData(Path file) throws IOException {
        try {
            return DemonLedger.read(file);
        } catch (RuntimeException invalid) {
            throw new IOException("Unreadable " + file.getFileName(), invalid);
        }
    }

    @FunctionalInterface
    interface ReadVoyagePass {
        @Nullable VoyagePass read() throws IOException;
    }

    /** The disk operations are shared by live sessions and tests that reopen a save. */
    record Store(Path data, DemonLedger.Snapshot opened, UUID player) {
        Store {
            if (!opened.open()) throw new IllegalArgumentException("An open ledger is required");
        }

        @Nullable FirstArrival read() throws IOException {
            var file = file();
            if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
                var departure = opened.departure();
                if (!departure.roster().contains(player)) return null;
                var prepared = staging(data, departure.id());
                if (Files.notExists(prepared, LinkOption.NOFOLLOW_LINKS)) return null;
                if (!opened.save().equals(readData(prepared))
                        || !opened.save().equals(readData(data.resolve(DemonLedger.FILE))))
                    throw new IOException("The personal opening does not match the published voyage");
                return publish(null, Stage.DREAM_PENDING);
            }
            var tag = readData(file);
            Stage stage;
            try {
                stage = Stage.valueOf(tag.getString("stage"));
            } catch (IllegalArgumentException invalid) {
                throw new IOException("Invalid first arrival stage", invalid);
            }
            var record = checkpoint(stage);
            if (!record.encode().equals(tag)) {
                throw new IOException("First arrival record has a different identity or format");
            }
            return record;
        }

        FirstArrival recordCurtain(DemonLedger.Snapshot sealedBefore,
                                   DemonLedger.Departure committedDeparture) throws IOException {
            if (sealedBefore == null || sealedBefore.open()
                    || !opened.identity().equals(sealedBefore.identity())
                    || !opened.atlas().limits().equals(sealedBefore.atlas().limits())
                    || !opened.departure().equals(committedDeparture)
                    || !committedDeparture.roster().contains(player)
                    || !opened.save().equals(readData(data.resolve(DemonLedger.FILE)))) {
                throw new IOException("First arrival does not match the committed opening");
            }
            var previous = read();
            return previous == null ? publish(null, Stage.DREAM_PENDING) : previous;
        }

        FirstArrival recordDreamComplete() throws IOException {
            var previous = read();
            if (previous == null) throw new IOException("No first arrival to continue");
            if (previous.stage() != Stage.DREAM_PENDING) return previous;
            return publish(previous, Stage.DEPARTURE_PENDING);
        }

        @Nullable FirstArrival reconcileArrival(ReadVoyagePass receipt) throws IOException {
            var previous = read();
            if (previous == null || previous.stage() != Stage.DEPARTURE_PENDING) return previous;
            var pass = receipt.read();
            if (pass == null) return previous;
            if (!pass.belongsTo(opened, player)) throw new IOException("Voyage receipt belongs to another traveller");
            return pass.visited() ? publish(previous, Stage.ARRIVED) : previous;
        }

        private Path file() {
            return data.resolve("jobless_first_arrival").resolve(player + ".dat");
        }

        private FirstArrival checkpoint(Stage stage) {
            return new FirstArrival(opened.identity().world(), opened.departure().id(), player, stage);
        }

        private FirstArrival publish(@Nullable FirstArrival previous, Stage stage) throws IOException {
            var next = checkpoint(stage);
            try {
                DemonLedger.publish(file(), previous == null ? null : previous.encode(), next.encode());
            } catch (RuntimeException invalid) {
                throw new IOException("Cannot publish first arrival checkpoint", invalid);
            }
            return next;
        }
    }
}
