package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Access;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

/**
 * One traveller's confirmed milestones after the village. The director owns the current scene,
 * combat outcome, cooking, attendance and inventory space. Never use another member's checkpoint.
 */
public record JourneyProgress(UUID world, UUID batch, UUID player, Step step, Opening opening, boolean meatClaimed) {
    private static final int FORMAT = 1;

    public enum Step { SCOUT, CAMP, MEAL, SPEAR, CLIMB, VIEWED, COMPLETE }
    public enum Opening { NONE, PLAYER, ERIS, PEACEFUL }

    public JourneyProgress {
        Objects.requireNonNull(world);
        Objects.requireNonNull(batch);
        Objects.requireNonNull(player);
        Objects.requireNonNull(step);
        Objects.requireNonNull(opening);
        if ((step == Step.SCOUT) != (opening == Opening.NONE) || (step == Step.SCOUT && meatClaimed))
            throw new IllegalArgumentException("Inconsistent journey checkpoint");
    }

    /** Identity check for a cached diary view only. Live transitions recheck the older records. */
    public boolean belongsTo(ServerPlayer p) {
        var level = p.serverLevel();
        var server = level.getServer();
        if (!server.isSameThread() || !player.equals(p.getUUID()) || server.getPlayerList().getPlayer(player) != p
                || DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN) return false;
        var opened = DemonWorlds.snapshot(level);
        return opened != null && opened.open() && opened.identity().world().equals(world)
                && opened.departure().id().equals(batch);
    }

    /** No file is created at SCOUT. HOME is readable but never authorizes the encounter. */
    public static JourneyProgress read(ServerPlayer p) throws IOException {
        return current(p, Access.READ).read();
    }

    /** Only after the encounter or the peaceful demonstration has actually finished. */
    public JourneyProgress clear(ServerPlayer p, Opening result) throws IOException {
        return current(p, Access.VILLAGE).clear(this, result);
    }

    public JourneyProgress advance(ServerPlayer p, Step next) throws IOException {
        return current(p, Access.VILLAGE).advance(this, next);
    }

    public boolean canClaimMeat() { return step == Step.CAMP && !meatClaimed; }

    /** Call after reserving room for one portion. Bringing one's own meat is equally valid. */
    public JourneyProgress claimMeat(ServerPlayer p) throws IOException {
        return current(p, Access.VILLAGE).claimMeat(this);
    }

    private static Store current(ServerPlayer p, Access access) throws IOException {
        // The village guard verifies a live connection, VILLAGE, the current pass, and (for
        // mutations) the physical main island. A transient cold cell may not trigger a load.
        var level = p.serverLevel();
        if (access == Access.VILLAGE && (!level.getServer().isSameThread()
                || !level.isPositionEntityTicking(p.blockPosition()) || !level.areEntitiesLoaded(p.chunkPosition().toLong())))
            throw new IOException("Journey site is not active");
        return new Store(MigurdProgress.current(p, access), access);
    }

    private CompoundTag encode() {
        var tag = new CompoundTag();
        tag.putInt("format", FORMAT);
        tag.putUUID("world", world);
        tag.putUUID("batch", batch);
        tag.putUUID("player", player);
        tag.putString("step", step.name());
        tag.putString("opening", opening.name());
        tag.putBoolean("meat_claimed", meatClaimed);
        return tag;
    }

    /** Bound to the same admitted identity as the old files. No migration or write to any of them. */
    record Store(MigurdProgress.Store village, Access access) {
        Store {
            if (access != Access.READ && access != Access.VILLAGE) throw new IllegalArgumentException("Wrong journey access");
        }

        Path file() { return village.data().resolve("jobless_journey").resolve(village.player() + ".dat"); }

        JourneyProgress read() throws IOException {
            var old = village.read();
            if (old.step() != MigurdProgress.Step.TRAVEL) throw new IOException("Journey requires the farewell");
            var path = file();
            if (!Files.notExists(path.getParent(), LinkOption.NOFOLLOW_LINKS)
                    && !Files.isDirectory(path.getParent(), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Unexpected journey directory");
            if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS))
                return new JourneyProgress(old.world(), old.batch(), old.player(), Step.SCOUT, Opening.NONE, false);
            try {
                var tag = DemonLedger.read(path);
                var value = new JourneyProgress(old.world(), old.batch(), old.player(),
                        Step.valueOf(tag.getString("step")), Opening.valueOf(tag.getString("opening")),
                        tag.getBoolean("meat_claimed"));
                if (value.step == Step.SCOUT || !tag.equals(value.encode()))
                    throw new IOException("Foreign or unsupported journey checkpoint");
                return value;
            } catch (RuntimeException invalid) {
                throw new IOException("Malformed journey checkpoint", invalid);
            }
        }

        private JourneyProgress commit(JourneyProgress expected, Step step, Opening opening, boolean claimed) throws IOException {
            if (access != Access.VILLAGE || !expected.equals(read())) throw new IOException("Stale or read-only journey");
            var next = new JourneyProgress(expected.world, expected.batch, expected.player, step, opening, claimed);
            DemonLedger.publish(file(), expected.step == Step.SCOUT ? null : expected.encode(), next.encode());
            return next;
        }

        JourneyProgress clear(JourneyProgress old, Opening result) throws IOException {
            if (old.step != Step.SCOUT || result == null || result == Opening.NONE)
                throw new IOException("Invalid journey opening");
            return commit(old, Step.CAMP, result, false);
        }

        JourneyProgress advance(JourneyProgress old, Step next) throws IOException {
            boolean valid = switch (old.step) {
                case CAMP -> next == Step.MEAL;
                case MEAL -> next == Step.SPEAR;
                case SPEAR -> next == Step.CLIMB;
                case CLIMB -> next == Step.VIEWED;
                case VIEWED -> next == Step.COMPLETE;
                case SCOUT, COMPLETE -> false;
            };
            if (!valid) throw new IOException("Invalid journey transition");
            return commit(old, next, old.opening, old.meatClaimed);
        }

        JourneyProgress claimMeat(JourneyProgress old) throws IOException {
            if (!old.canClaimMeat()) throw new IOException("No journey portion due");
            return commit(old, Step.CAMP, old.opening, true);
        }
    }
}
