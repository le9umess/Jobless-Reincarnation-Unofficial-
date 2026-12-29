package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.DiarySnapshotPayload.Page;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

/** A display-only projection, scoped to one PlayerDiary session. No gameplay permissions. */
public final class MigurdDiary {
    private static final String ID = "migurd_village";
    private static final String KEY = "diary.jobless_reincarnation.migurd_village.";
    private static final Page KIN = new Page(ID, KEY + "title_kin", List.of(KEY + "body_kin"));
    private static final Page VOUCH = new Page(ID, KEY + "title_vouch", List.of(KEY + "body_vouch"));

    private MigurdDiary() {}

    /** Call synchronously after the owner's successful commit, using the returned checkpoint. */
    public static void changed(ServerPlayer p, MigurdProgress updated) {
        if (!updated.belongsTo(p) || p.connection == null || p.connection.player != p
                || p.hasDisconnected() || !p.connection.isAcceptingMessages()) return;
        PlayerDiary.migurdChanged(p, updated);
    }

    /** The registered dimension may be different from the world that owns the files. */
    static boolean canRead(ServerPlayer player) {
        var level = player.serverLevel();
        var server = level.getServer();
        return server.isSameThread() && server.getLevel(level.dimension()) == level && !player.isFakePlayer()
                && player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.wonGame
                && !player.isChangingDimension() && player.connection != null && player.connection.player == player
                && player.connection.isAcceptingMessages() && !player.hasDisconnected() && !VoyageService.hasTrip(player)
                && server.getPlayerList().getPlayer(player.getUUID()) == player && level.getEntity(player.getUUID()) == player;
    }

    @FunctionalInterface interface Loader { MigurdProgress read() throws IOException; }

    static final class Cache {
        private @Nullable FirstFireProgress source;
        private @Nullable MigurdProgress departure;

        @Nullable MigurdProgress departure() { return departure; }

        void reset() {
            source = null;
            departure = null;
        }

        DiaryNodes.View view(ServerPlayer player, DiaryNodes.View base, @Nullable FirstFireProgress fire,
                             @Nullable MigurdProgress updated) {
            // FirstFire.known validates the current server, owner and OPEN batch. Never cache
            // a transient inability to read (arrival in flight, spectator or dimension transition).
            Loader loader = null;
            if (updated == null && fire != null && !fire.equals(source) && fire.step() == FirstFireProgress.Step.VILLAGE
                    && canRead(player)) {
                loader = () -> MigurdProgress.read(player);
            }
            try {
                return project(base, fire, updated, loader);
            } catch (IOException invalid) {
                JoblessReincarnation.LOGGER.warn("Could not read the personal Migurd diary, keeping the village arrival page", invalid);
                return base;
            }
        }

        DiaryNodes.View project(DiaryNodes.View base, @Nullable FirstFireProgress fire,
                                @Nullable MigurdProgress updated, @Nullable Loader loader) throws IOException {
            if (fire == null || fire.step() != FirstFireProgress.Step.VILLAGE) {
                reset();
                return base;
            }
            if (!fire.equals(source)) reset();
            // Respect the data pack's memory order and omissions. Never append or change the hint.
            var pages = base.pages();
            for (int i = 0; i < pages.size(); i++) {
                if (!ID.equals(pages.get(i).id())) continue;
                if (updated == null && source == null && loader != null) {
                    // GATE and an unreadable record are also one attempt. Do not retry per tick
                    // or per journal request. A new connection or a real commit can replace it.
                    source = fire;
                    updated = loader.read();
                }
                if (updated != null && fire.player().equals(updated.player())
                        && fire.world().equals(updated.world()) && fire.batch().equals(updated.batch())) {
                    source = fire;
                    // A delayed older callback cannot undo a farewell or a later recognition.
                    if (updated.step() == MigurdProgress.Step.TRAVEL && (departure == null || !departure.recognized()))
                        departure = updated;
                }
                if (departure == null) return base;
                var replaced = new ArrayList<>(pages);
                replaced.set(i, departure.recognized() ? KIN : VOUCH);
                return new DiaryNodes.View(List.copyOf(replaced), base.advice());
            }
            return base;
        }
    }
}
