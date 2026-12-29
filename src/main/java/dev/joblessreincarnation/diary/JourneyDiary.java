package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.network.DiarySnapshotPayload.Advice;
import dev.joblessreincarnation.network.DiarySnapshotPayload.Page;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

/** Two personal pages derived from the current journey, never from another player's story or saved page IDs. */
public final class JourneyDiary {
    private static final String VILLAGE = "migurd_village";
    private static final Page CAMP = page("journey_camp");
    private static final Page PASS = page("rikarisu_pass");

    private JourneyDiary() {}

    private static Page page(String id) {
        String key = "diary.jobless_reincarnation." + id;
        return new Page(id, key + ".title", List.of(key + ".body"));
    }

    /** Supply the new immutable checkpoint immediately after a successful save on the server thread. */
    public static void changed(ServerPlayer p, JourneyProgress updated) {
        if (!updated.belongsTo(p) || p.connection == null || p.connection.player != p
                || p.hasDisconnected() || !p.connection.isAcceptingMessages()) return;
        PlayerDiary.journeyChanged(p, updated);
    }

    @FunctionalInterface interface Loader { JourneyProgress read() throws IOException; }

    /** Owned by one PlayerDiary session. Neither the player nor their connection is retained here. */
    static final class Cache {
        private @Nullable MigurdProgress source;
        private int unlocked;

        void reset() {
            source = null;
            unlocked = 0;
        }

        private boolean sameVisit(MigurdProgress village) {
            return source != null && source.world().equals(village.world()) && source.batch().equals(village.batch())
                    && source.player().equals(village.player());
        }

        DiaryNodes.View view(ServerPlayer player, DiaryNodes.View base, @Nullable MigurdProgress village,
                             @Nullable JourneyProgress updated) {
            Loader loader = null;
            if (updated == null && village != null && village.step() == MigurdProgress.Step.TRAVEL
                    && !sameVisit(village) && village.belongsTo(player) && MigurdDiary.canRead(player))
                loader = () -> JourneyProgress.read(player);
            try {
                return project(base, village, updated, loader);
            } catch (IOException invalid) {
                JoblessReincarnation.LOGGER.warn("Could not read the personal journey, keeping the existing diary", invalid);
                return base;
            }
        }

        DiaryNodes.View project(DiaryNodes.View base, @Nullable MigurdProgress village,
                                @Nullable JourneyProgress updated, @Nullable Loader loader) throws IOException {
            if (village == null || village.step() != MigurdProgress.Step.TRAVEL) {
                reset();
                return base;
            }
            if (!sameVisit(village)) reset();
            int at = -1;
            var pages = base.pages();
            for (int i = 0; i < pages.size(); i++) {
                var id = pages.get(i).id();
                if (VILLAGE.equals(id)) at = i + 1;
                // A custom table or an already projected view must never yield duplicate IDs.
                if (CAMP.id().equals(id) || PASS.id().equals(id)) return base;
            }
            if (at < 0) return base;
            if (updated == null && source == null && loader != null) {
                source = village; // Cache absent and unreadable saves as well, until a real commit or rebind.
                updated = loader.read();
            }
            if (updated != null && village.player().equals(updated.player()) && village.world().equals(updated.world())
                    && village.batch().equals(updated.batch())) {
                source = village;
                // A late callback for a prior stage must not roll back an observed discussion.
                unlocked = Math.max(unlocked, switch (updated.step()) {
                    case SCOUT, CAMP, MEAL, SPEAR -> 0;
                    case CLIMB, VIEWED -> 1;
                    case COMPLETE -> 2;
                });
            }
            if (unlocked == 0) return base;
            // The bundled table has 38 pages. Keep third-party additions intact if the wire is full.
            int count = Math.min(unlocked, DiarySnapshotPayload.MAX_PAGES - pages.size());
            if (count <= 0) return base;
            var result = new ArrayList<>(pages);
            result.add(at, CAMP);
            if (count == 2) result.add(at + 1, PASS);
            // The sole current hint always belongs to the last visible page, even when a
            // field note follows the story. Preserve the exact hint selected by DiaryNodes.
            var hint = base.advice();
            if (at == pages.size()) hint = hint.map(a -> new Advice(result.getLast().id(), a.textKey()));
            return new DiaryNodes.View(List.copyOf(result), hint);
        }
    }
}
