package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.io.IOException;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

/** One returning visitor's directions. No admission, advancement, ticket or shared party state. */
final class CampReturn {
    enum Target {
        GATE(1, "migurd.enter_gate"),
        HEARTH(1, "migurd.chief_hearth"),
        FAREWELL(1, "migurd.farewell_gate"),
        SCOUT(2, "journey.treant_ahead"),
        CAMP(3, "journey.light_camp"),
        MEAL(3, "journey.talk_meal"),
        SPEAR(3, "journey.talk_spear"),
        CLIMB(4, "journey.climb_pass"),
        VIEWED(4, "journey.talk_pass"),
        END(-1, "journey.chapter_complete_070");

        private final int mark;
        final String key;

        Target(int mark, String suffix) {
            this.mark = mark;
            key = "hint.jobless_reincarnation." + suffix;
        }

        /** P1 is the distant village landmark. Only the local director knows the live door. */
        @Nullable BlockPos destination(DemonAtlas atlas) {
            if (mark < 0) return null;
            var at = atlas.marks().get(mark);
            int ground = new IslandTerrain(atlas, atlas.main()).sample(at.x(), at.z()).ground();
            return new BlockPos(at.x(), ground + 1, at.z());
        }
    }

    static @Nullable Target next(FirstFireProgress fire, MigurdProgress village, @Nullable JourneyProgress road) {
        if (fire.step() != FirstFireProgress.Step.VILLAGE || !village.player().equals(fire.player())
                || !village.world().equals(fire.world()) || !village.batch().equals(fire.batch())) return null;
        return switch (village.step()) {
            case GATE -> Target.GATE;
            case HEARTH -> Target.HEARTH;
            case OVERNIGHT, FAREWELL -> Target.FAREWELL;
            case TRAVEL -> {
                if (road == null || !road.player().equals(fire.player()) || !road.world().equals(fire.world())
                        || !road.batch().equals(fire.batch())) yield null;
                yield switch (road.step()) {
                    case SCOUT -> Target.SCOUT;
                    case CAMP -> Target.CAMP;
                    case MEAL -> Target.MEAL;
                    case SPEAR -> Target.SPEAR;
                    case CLIMB -> Target.CLIMB;
                    case VIEWED -> Target.VIEWED;
                    case COMPLETE -> Target.END;
                };
            }
        };
    }

    private @Nullable Target cached;
    private @Nullable RoaGuidance marker;
    private @Nullable BlockPos goal;
    private long retry;

    /** A passive diary snapshot may consult the advice but must not take the HUD. */
    @Nullable String hint(ServerPlayer p, FirstFireProgress fire, boolean request) {
        var level = p.serverLevel();
        long now = level.getGameTime();
        if (now < retry) return null;
        if (cached == null || request) {
            try {
                if (!FirstFireProgress.visiting(p)) {
                    reset();
                    return null;
                }
                var village = MigurdProgress.read(p);
                var road = village.step() == MigurdProgress.Step.TRAVEL ? JourneyProgress.read(p) : null;
                var fresh = next(fire, village, road);
                if (fresh != cached) reset();
                cached = fresh;
            } catch (IOException failure) {
                reset();
                retry = now + 200;
                FirstFire.problem(p, failure);
                return null;
            }
        }
        if (cached == null) return null;
        if (request && cached != Target.END) {
            var atlas = DemonWorlds.active(level.getChunkSource().randomState());
            if (atlas == null) return null;
            hide();
            goal = cached.destination(atlas);
            if (goal != null) {
                marker = RoaGuidance.forPlayer(p, goal);
                route(p);
            }
        }
        return cached.key;
    }

    /** Keep only an explicitly requested route alive. Never resume it after a local handoff. */
    void tick(ServerPlayer p, boolean atCamp) {
        if (marker == null) {
            if (!atCamp) reset();
            return;
        }
        var level = p.serverLevel();
        var atlas = DemonWorlds.active(level.getChunkSource().randomState());
        var box = p.getBoundingBox();
        if (atlas == null || !atlas.main().blocks(box.minX, box.minZ, box.maxX, box.maxZ)
                || MigurdVisit.guiding(p) || IslandJourney.guiding(p) || FirstFire.guiding(p)) {
            reset();
            return;
        }
        if (goal != null && cached != null)
            route(p);
    }

    private void route(ServerPlayer p) {
        if (dev.joblessreincarnation.encounter.coyote.DenBattles.showingMarker(p)) marker.relinquish();
        else marker.route(goal, Component.translatable(cached.key), p.serverLevel().getGameTime());
    }

    void reset() {
        hide();
        cached = null;
        retry = 0;
    }

    private void hide() {
        if (marker != null) marker.hide();
        marker = null;
        goal = null;
    }
}
