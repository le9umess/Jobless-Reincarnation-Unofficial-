package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.roa.MigurdIntroductions;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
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
 * Personal, immutable Migurd checkpoints. Only a confirmed introduction creates a file.
 * The scene owns the speaker, distance, group lease, turn revision and inventory reservation.
 * Commit against the checkpoint offered to this player, never the leader's or a fresh substitute.
 */
public record MigurdProgress(UUID world, UUID batch, UUID player, Step step, Introduction introduction,
                             boolean bladeClaimed, long mealDay, boolean reported) {
    private static final int FORMAT = 1;
    private static final long NO_MEAL = -1L;
    private static final long DAY = 24_000L;

    public enum Introduction { NONE, AMULET, TEACHER, GUARANTOR }
    public enum Step { GATE, HEARTH, OVERNIGHT, FAREWELL, TRAVEL }
    enum Access { READ, VILLAGE, REPORT }

    public MigurdProgress {
        Objects.requireNonNull(world);
        Objects.requireNonNull(batch);
        Objects.requireNonNull(player);
        Objects.requireNonNull(step);
        Objects.requireNonNull(introduction);
        boolean beforeMeal = step == Step.GATE || step == Step.HEARTH;
        if ((step == Step.GATE) != (introduction == Introduction.NONE)
                || (bladeClaimed && step != Step.TRAVEL)
                || (reported && (step != Step.TRAVEL || !kin(introduction)))
                || beforeMeal != (mealDay == NO_MEAL) || mealDay < NO_MEAL || mealDay > Long.MAX_VALUE / DAY)
            throw new IllegalArgumentException("Inconsistent Migurd checkpoint");
    }

    private static boolean kin(Introduction answer) {
        return answer == Introduction.AMULET || answer == Introduction.TEACHER;
    }

    public boolean recognized() { return kin(introduction); }
    /** Personal eligibility. report(p) separately revalidates the HOME receipt and the Buena site. */
    public boolean canReport() { return step == Step.TRAVEL && recognized() && !reported; }
    public boolean canClaimBlade() { return step == Step.TRAVEL && !bladeClaimed; }

    /** A day number, not a tick. A clock rollback must not reopen yesterday's meal. */
    public boolean canMeal(long day) {
        return mealDay != NO_MEAL && day > mealDay && day <= Long.MAX_VALUE / DAY;
    }

    public static boolean canIntroduce(ServerPlayer p, Introduction answer) {
        return MigurdIntroductions.allowed(p, answer);
    }

    /** Identity only, for a cached projection. No file access or action permission. */
    public boolean belongsTo(ServerPlayer p) {
        var level = p.serverLevel();
        var server = level.getServer();
        if (!server.isSameThread() || !player.equals(p.getUUID()) || server.getPlayerList().getPlayer(player) != p
                || DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN) return false;
        var opened = DemonWorlds.snapshot(level);
        return opened != null && opened.open() && opened.identity().world().equals(world)
                && opened.departure().id().equals(batch);
    }

    /** Only after VILLAGE. A valid completed visit can be read on either shore. */
    public static MigurdProgress read(ServerPlayer p) throws IOException {
        return current(p, Access.READ).read();
    }

    public MigurdProgress introduce(ServerPlayer p, Introduction answer) throws IOException {
        var store = current(p, Access.VILLAGE);
        if (!canIntroduce(p, answer)) throw new IOException("Unavailable Migurd introduction");
        return store.introduce(this, answer);
    }

    /** The speaker rechecks the encounter. Only a fresh answer in person can replace a guarantee. */
    public MigurdProgress recognizeLater(ServerPlayer p, Introduction answer) throws IOException {
        var store = current(p, Access.VILLAGE);
        if (!kin(answer) || !canIntroduce(p, answer)) throw new IOException("Unavailable Migurd recognition");
        return store.recognizeLater(this, answer);
    }

    /** HEARTH -> OVERNIGHT records the shared meal. FAREWELL -> TRAVEL leaves the blade pending. */
    public MigurdProgress advance(ServerPlayer p, Step next) throws IOException {
        return current(p, Access.VILLAGE).advance(this, next, day(p));
    }

    /** Call only after reserving room for the real blade. A full inventory leaves TRAVEL unclaimed. */
    public MigurdProgress claimBlade(ServerPlayer p) throws IOException {
        return current(p, Access.VILLAGE).claimBlade(this);
    }

    public MigurdProgress claimMeal(ServerPlayer p) throws IOException {
        return current(p, Access.VILLAGE).claimMeal(this, day(p));
    }

    public MigurdProgress report(ServerPlayer p) throws IOException {
        return current(p, Access.REPORT).report(this);
    }

    private static long day(ServerPlayer p) {
        return Math.floorDiv(p.serverLevel().getDayTime(), DAY);
    }

    static Store current(ServerPlayer p, Access access) throws IOException {
        var level = p.serverLevel();
        var server = level.getServer();
        // On a Nether re-login the diary reads the same world/batch ledger. Only mutations
        // require the player to be physically in the overworld, on the matching shore.
        if (!server.isSameThread() || server.getLevel(level.dimension()) != level
                || (access != Access.READ && level != server.overworld()) || p.isFakePlayer() || p.isRemoved()
                || !p.isAlive() || p.isSpectator() || p.wonGame || p.isChangingDimension()
                || p.connection == null || p.connection.player != p || p.hasDisconnected()
                || !p.connection.isAcceptingMessages() || server.getPlayerList().getPlayer(p.getUUID()) != p
                || level.getEntity(p.getUUID()) != p || VoyageService.hasTrip(p))
            throw new IOException("No active Migurd reader");
        var opened = DemonWorlds.snapshot(level);
        if (DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN || opened == null || !opened.open())
            throw new IOException("Migurd requires a verified OPEN world");
        var store = new Store(server.getWorldPath(LevelResource.ROOT).resolve("data"), opened, p.getUUID());
        try {
            if (!store.admits(VoyagePass.read(level, opened, p.getUUID()), ChapterOrigin.read(p), access))
                throw new IOException("Missing Migurd visit or wrong shore");
            if (access == Access.REPORT) {
                var village = BuenaVillageData.get(level);
                var plan = village == null || !village.compatible() ? null : village.plan();
                if (plan == null || !opened.identity().village().equals(plan.id) || !plan.bounds().isInside(p.blockPosition()))
                    throw new IOException("Report requires the original Buena village");
            } else if (access == Access.VILLAGE && VoyageService.shore(opened.atlas(), p.getBoundingBox(), p.position())
                    != VoyageService.Shore.MAIN) {
                throw new IOException("Migurd scene outside the main island");
            }
        } catch (RuntimeException malformed) {
            throw new IOException("Invalid Migurd travel evidence", malformed);
        }
        return store;
    }

    private CompoundTag encode() {
        var tag = new CompoundTag();
        tag.putInt("format", FORMAT);
        tag.putUUID("world", world);
        tag.putUUID("batch", batch);
        tag.putUUID("player", player);
        tag.putString("step", step.name());
        tag.putString("introduction", introduction.name());
        tag.putBoolean("blade_claimed", bladeClaimed);
        tag.putLong("meal_day", mealDay);
        tag.putBoolean("reported", reported);
        return tag;
    }

    /** Isolated storage and transition rules. Gameplay goes through current() for each commit. */
    record Store(Path data, DemonLedger.Snapshot opened, UUID player) {
        Store {
            if (!opened.open()) throw new IllegalArgumentException("Migurd requires OPEN");
        }

        boolean admits(@Nullable VoyagePass pass, @Nullable ChapterOrigin origin, Access access) throws IOException {
            if (pass == null || !pass.belongsTo(opened, player) || !pass.visited() || pass.pending()) return false;
            var fire = new FirstFireProgress.Store(data, opened, player);
            if (fire.read().step() != FirstFireProgress.Step.VILLAGE) return false;
            if (pass.leg() == VoyagePass.Leg.AT_CAMP)
                return access != Access.REPORT && fire.admits(pass, origin);
            if (access == Access.VILLAGE || pass.leg() != VoyagePass.Leg.HOME) return false;
            // Solo and late visitors have no gathering file. A completed rollback can predate OPEN.
            if (origin == null) return true;
            if (!origin.player().equals(player) || !origin.world().equals(opened.identity().world())
                    || origin.stage() != ChapterOrigin.Stage.HOME) return false;
            if (origin.target() == null) return true;
            var journal = new ChapterReturnService.Journal(new ChapterOrigin.Store(data, opened, player));
            var proof = journal.load(origin);
            return proof.kind() == ChapterReturnService.Kind.DONE && proof.matches(origin);
        }

        Path file() { return data.resolve("jobless_migurd").resolve(player + ".dat"); }

        private MigurdProgress state(Step step, Introduction intro, boolean blade, long day, boolean report) {
            return new MigurdProgress(opened.identity().world(), opened.departure().id(), player, step, intro, blade, day, report);
        }

        MigurdProgress read() throws IOException {
            var path = file();
            if (!Files.notExists(path.getParent(), LinkOption.NOFOLLOW_LINKS)
                    && !Files.isDirectory(path.getParent(), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Unexpected Migurd directory");
            if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS))
                return state(Step.GATE, Introduction.NONE, false, NO_MEAL, false);
            try {
                var tag = DemonLedger.read(path);
                var record = state(Step.valueOf(tag.getString("step")), Introduction.valueOf(tag.getString("introduction")),
                        tag.getBoolean("blade_claimed"), tag.getLong("meal_day"), tag.getBoolean("reported"));
                if (record.step == Step.GATE || !tag.equals(record.encode()))
                    throw new IOException("Foreign or unsupported Migurd checkpoint");
                return record;
            } catch (RuntimeException invalid) {
                throw new IOException("Malformed Migurd checkpoint", invalid);
            }
        }

        private MigurdProgress commit(MigurdProgress expected, MigurdProgress updated) throws IOException {
            if (!expected.equals(read())) throw new IOException("Stale Migurd checkpoint");
            DemonLedger.publish(file(), expected.step == Step.GATE ? null : expected.encode(), updated.encode());
            return updated;
        }

        MigurdProgress introduce(MigurdProgress old, Introduction answer) throws IOException {
            if (old.step != Step.GATE || answer == null || answer == Introduction.NONE)
                throw new IOException("Invalid introduction");
            return commit(old, state(Step.HEARTH, answer, false, NO_MEAL, false));
        }

        MigurdProgress recognizeLater(MigurdProgress old, Introduction answer) throws IOException {
            if (old.step != Step.TRAVEL || !old.bladeClaimed || old.introduction != Introduction.GUARANTOR || !kin(answer))
                throw new IOException("Not a pending Migurd recognition");
            return commit(old, state(old.step, answer, old.bladeClaimed, old.mealDay, old.reported));
        }

        MigurdProgress advance(MigurdProgress old, Step next, long today) throws IOException {
            if (old.step == Step.HEARTH && next == Step.OVERNIGHT && today >= 0 && today <= Long.MAX_VALUE / DAY)
                return commit(old, state(next, old.introduction, false, today, old.reported));
            if ((old.step == Step.OVERNIGHT && next == Step.FAREWELL)
                    || (old.step == Step.FAREWELL && next == Step.TRAVEL))
                return commit(old, state(next, old.introduction, false, old.mealDay, old.reported));
            throw new IOException("Invalid Migurd transition");
        }

        MigurdProgress claimBlade(MigurdProgress old) throws IOException {
            if (!old.canClaimBlade()) throw new IOException("No pending Migurd blade");
            return commit(old, state(old.step, old.introduction, true, old.mealDay, old.reported));
        }

        MigurdProgress claimMeal(MigurdProgress old, long today) throws IOException {
            if (!old.canMeal(today)) throw new IOException("No Migurd meal due");
            return commit(old, state(old.step, old.introduction, old.bladeClaimed, today, old.reported));
        }

        MigurdProgress report(MigurdProgress old) throws IOException {
            if (!old.canReport()) throw new IOException("No personal report due");
            return commit(old, state(old.step, old.introduction, old.bladeClaimed, old.mealDay, true));
        }
    }
}
