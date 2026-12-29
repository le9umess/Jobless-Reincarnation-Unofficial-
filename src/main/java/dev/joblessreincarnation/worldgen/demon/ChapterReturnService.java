package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.PlayerDiary;
import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.npc.GraduationExcursion;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.roa.CampCompanion;
import dev.joblessreincarnation.roa.RoaStory;
import dev.joblessreincarnation.roa.TurningPointGuard;
import dev.joblessreincarnation.roa.TurningPointScene;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Recovery;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Spot;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Stage;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Store;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

/** Only undoes an aborted gathering or honours a confirmed first return. No vote, outbound transfer or story award. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class ChapterReturnService {
    private ChapterReturnService() {}

    /** Implemented by the existing server-side acknowledgement mixin. No reflection or client types. */
    public interface TeleportState {
        int jr$chapterTeleportId();
        boolean jr$chapterPending();
    }

    private static final Map<ServerPlayer, Trip> TRIPS = new IdentityHashMap<>();
    private record Check(long due, ChapterOrigin origin) {}
    private static final Map<ServerPlayer, Check> CHECK = new IdentityHashMap<>();
    private static final int ACK_TICKS = 100;
    private static long now(ServerPlayer p) { return p.serverLevel().getServer().getTickCount(); }

    public static boolean busy(ServerPlayer p) { return TRIPS.containsKey(p); }

    /** Admission check for a NEW gathering only. Must not gate first travel or dream recovery. */
    public static boolean blocked(ServerPlayer p) {
        if (busy(p) || CHECK.containsKey(p)) return true;
        try {
            var r = ChapterOrigin.read(p);
            if (r == null) return false;
            if (r.pending()) return true;
            return r.target() != null && journal(p).load(r).kind != Kind.DONE;
        } catch (IOException | RuntimeException invalid) {
            warn(p, invalid);
            return true;
        }
    }

    /** Before releasing the old party, also for a player who is no longer online.
     * True means no obligation, already resolved, or durably queued. Never roll back an OPEN participant. */
    public static boolean cancel(ServerLevel overworld, UUID batch, UUID player) {
        var server = overworld.getServer();
        if (!server.isSameThread() || overworld != server.overworld()) return false;
        try {
            var s = store(overworld, player);
            var r = s.read();
            if (r == null || !r.pending()) return true;
            if (!batch.equals(r.batch())) return false;
            if (!new Journal(s).cancel(r)) return false;
            var p = server.getPlayerList().getPlayer(player);
            if (p != null && !busy(p)) {
                // A cancelled preparation can still be in flowing water. Retire it before
                // the next movement tick, without issuing a teleport or changing the pose.
                if (canRetireHere(p, r) && r.cancelUnmoved(p)) CHECK.remove(p);
                else CHECK.put(p, new Check(now(p) + 1, r));
            }
            return true;
        } catch (IOException | RuntimeException bad) {
            JoblessReincarnation.LOGGER.error("Cannot record canceled gathering for {} / {}", batch, player, bad);
            return false;
        }
    }

    /** Called inside VoyageService.start after the original prompt and pass checks.
     * False alone permits the old journey. A pending or malformed record must never fall through. */
    public static boolean tryReturn(ServerPlayer p, @Nullable VoyagePass previous) {
        if (busy(p)) return true;
        try {
            if (!live(p)) return true;
            var s = store(p.serverLevel(), p.getUUID());
            var r = s.read();
            if (r == null) return false;
            var j = new Journal(s);
            var proof = j.load(r);
            if (!r.pending()) {
                if (r.target() == null || proof.kind == Kind.DONE) return false;
                settle(p, r, proof);
                return true;
            }
            if (!participant(s, r) || proof.kind == Kind.ROLLBACK || !VoyageService.atCamp(p, s.snapshot().atlas())
                    || previous == null || !previous.equals(VoyagePass.read(p.serverLevel(), s.snapshot(), p.getUUID()))
                    || !eligiblePass(s, r, previous) || proof.camp != null && !proof.camp.equals(previous)
                    || !retryHere(r, proof, Spot.of(p))) {
                tell(p, "recovery");
                return true;
            }
            // The personal dialogue still owns its callback. Revalidate after that turn is released.
            CHECK.remove(p);
            TRIPS.put(p, new Trip(p, r, proof, previous));
            tell(p, "preparing");
        } catch (IOException | RuntimeException bad) {
            warn(p, bad);
        }
        return true;
    }

    /** Only a matching vanilla id on the original connection can consume this operation. */
    public static boolean acknowledged(ServerPlayer p) {
        var t = TRIPS.get(p);
        if (t == null || t.sent == null || t.connection != p.connection || !(p.connection instanceof TeleportState state)
                || !accepted(state, t.teleportId, now(p), t.deadline)) return false;
        try {
            if (!live(p) || t.plan == null || !t.sent.target.matches(p)
                    || !t.sent.equals(journal(p).load(t.origin)) || !t.currentPass()
                    || !t.plan.confirmReturned(p)) {
                tell(p, "recovery");
            } else {
                settle(p, ChapterOrigin.read(p), t.sent);
            }
        } catch (IOException | RuntimeException failure) {
            warn(p, failure);
        } finally { t.stop(); }
        return true;
    }

    static boolean accepted(TeleportState state, int expected, long at, long deadline) {
        return !state.jr$chapterPending() && state.jr$chapterTeleportId() == expected
                && at < deadline && at >= deadline - ACK_TICKS;
    }

    /** A detour can change which camp pass is current. Never overwrite a pass bound into an
     * unfinished chapter return or a rollback that has not settled yet. */
    static boolean mayDock(ServerPlayer p) throws IOException {
        if (busy(p)) return false;
        var storage = store(p.serverLevel(), p.getUUID());
        return mayDock(storage);
    }

    static boolean mayDock(Store storage) throws IOException {
        var r = storage.read();
        if (r == null) return true;
        if (!r.pending() && r.target() == null) return true;
        var proof = new Journal(storage).load(r);
        if (!r.pending()) return proof.kind == Kind.DONE;
        return r.stage() == Stage.GATHERED && participant(storage, r) && proof.kind == Kind.ARMED;
    }

    private static boolean participant(Store s, ChapterOrigin r) {
        var d = s.snapshot().departure();
        return d != null && d.id().equals(r.batch()) && d.roster().contains(r.player());
    }

    static boolean eligiblePass(Store s, ChapterOrigin r, VoyagePass pass) {
        return participant(s, r) && pass.belongsTo(s.snapshot(), r.player()) && pass.visited()
                && pass.leg() == VoyagePass.Leg.AT_CAMP;
    }

    static boolean retryHere(ChapterOrigin r, Proof proof, Spot actual) {
        if (r.stage() == Stage.GATHERED) return proof.kind == Kind.ARMED;
        return r.stage() == Stage.RETURNING && r.classify(actual) == Recovery.RETRY_RETURN
                && (proof.kind == Kind.ARMED || proof.kind == Kind.CAMP && proof.from.matches(actual));
    }

    private static Store store(ServerLevel level, UUID player) throws IOException {
        var server = level.getServer();
        if (!server.isSameThread()) throw new IOException("Wrong thread");
        var d = DemonWorlds.snapshot(level);
        if (d == null || DemonWorlds.phase(level) != (d.open() ? DemonWorlds.Phase.OPEN : DemonWorlds.Phase.SEALED))
            throw new IOException("No verified chapter");
        return new Store(server.getWorldPath(LevelResource.ROOT).resolve("data"), d, player);
    }

    private static Journal journal(ServerPlayer p) throws IOException {
        return new Journal(store(p.serverLevel(), p.getUUID()));
    }

    private static boolean live(ServerPlayer p) {
        var level = p.serverLevel();
        return level.getServer().isSameThread() && p.connection != null && p.connection.player == p
                && !p.hasDisconnected() && p.connection.isAcceptingMessages() && !p.isRemoved()
                && !p.isFakePlayer() && p.isAlive() && !p.wonGame && !p.isChangingDimension()
                && level.getServer().getPlayerList().getPlayer(p.getUUID()) == p && level.getEntity(p.getUUID()) == p;
    }

    static boolean unmoved(ChapterOrigin r, net.minecraft.resources.ResourceKey<Level> dimension, Vec3 feet) {
        return r.stage() == Stage.PREPARED && r.source().dimension() == dimension
                && r.source().feet().distanceToSqr(feet) <= 1.0e-6;
    }

    private static boolean canRetireHere(ServerPlayer p, ChapterOrigin r) {
        return live(p) && !p.isSleeping() && !p.isPassenger() && !p.isVehicle() && p.getCamera() == p
                && p.connection instanceof TeleportState state && !state.jr$chapterPending()
                && unmoved(r, p.serverLevel().dimension(), p.position());
    }

    private static boolean idle(ServerPlayer p) {
        return live(p) && p.connection instanceof TeleportState state && !state.jr$chapterPending()
                && p.getCamera() == p && !p.isPassenger() && !p.isVehicle() && !p.isFallFlying() && !p.isSleeping()
                && p.hurtTime == 0 && !p.isOnFire() && !p.isInLava() && !p.isInWaterOrBubble() && p.fallDistance < 1
                && (p.onGround() || p.getAbilities().flying)
                && (p.getLastHurtByMob() == null || p.tickCount - p.getLastHurtByMobTimestamp() > 100)
                && p.containerMenu == p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty() && !p.isUsingItem()
                && !NpcDialogues.reading(p) && !TurningPointScene.occupied(p) && !CampCompanion.occupied(p)
                && PaulDuel.forPlayer(p) == null && GraduationExcursion.viewStage(p) == null
                && RoaStory.read(p).ride().isEmpty() && TurningPointGuard.ready(p);
    }

    /** A look packet between the dialogue callback and creation of the plan is legal.
     * Keep the complete saved intent bound to this plan, not to the earlier camera angles. */
    static boolean sameIntent(ChapterOrigin original, ChapterOrigin intent, Spot queued, Spot destination) {
        return intent != null && intent.from() != null && intent.from().matches(queued)
                && intent.equals(original.changed(Stage.RETURNING, intent.from(), destination));
    }

    private static final class Trip {
        final ServerPlayer p;
        final ServerGamePacketListenerImpl connection;
        final ChapterOrigin origin;
        final Proof before;
        final @Nullable VoyagePass pass;
        final Spot start;
        final long started;
        ChapterOrigin.ReturnPlan plan;
        DemonLedger.Snapshot queryWorld;
        Proof sent;
        int teleportId;
        long deadline;

        Trip(ServerPlayer p, ChapterOrigin r, Proof before, @Nullable VoyagePass pass) {
            this.p = p;
            this.connection = p.connection;
            this.origin = r;
            this.before = before;
            this.pass = pass;
            this.start = Spot.of(p);
            this.started = now(p);
        }

        boolean currentPass() throws IOException {
            if (pass == null) return true;
            var s = store(p.serverLevel(), p.getUUID());
            return eligiblePass(s, origin, pass) && pass.equals(VoyagePass.read(p.serverLevel(), s.snapshot(), p.getUUID()));
        }

        void tick() throws IOException {
            long at = now(p);
            if (p.connection != connection || !p.isAlive() || p.isRemoved() || p.hasDisconnected() || at < started) {
                stop();
                return;
            }
            if (sent != null) {
                if (at >= deadline || !(connection instanceof TeleportState state)
                        || state.jr$chapterTeleportId() != teleportId) interrupt();
                return;
            }
            if (at == started) return;
            if (at - started > 800 || !start.matches(p) || !idle(p)) { interrupt(); return; }
            if (pass == null && plan != null && queryWorld != DemonWorlds.snapshot(p.serverLevel())) {
                // A different group may have committed OPEN while this canceled player's chunks were cold.
                plan.close();
                plan = null;
            }
            if (plan == null) {
                if (!origin.equals(ChapterOrigin.read(p)) || !before.equals(journal(p).load(origin))
                        || !currentPass() || pass != null && !VoyageService.atCamp(p, store(p.serverLevel(), p.getUUID()).snapshot().atlas())) {
                    interrupt();
                    return;
                }
                queryWorld = DemonWorlds.snapshot(p.serverLevel());
                plan = ChapterOrigin.beginReturn(p, origin.batch());
            }
            var state = plan.advance();
            if (state == ChapterOrigin.Status.WAITING) return;
            if (state == ChapterOrigin.Status.FAILED || !currentPass()) { interrupt(); return; }
            var to = plan.destination();
            var level = p.serverLevel();
            var target = level.getServer().getLevel(to.dimension());
            if (target == null || !ChapterLanding.safe(target, p, to) || !idle(p)
                    || target != level && !p.canChangeDimensions(level, target)) { interrupt(); return; }
            var pending = plan.intent();
            if (!sameIntent(origin, pending, start, to))
                throw new IOException("Chapter operation changed before transfer");
            var j = journal(p);
            var proof = j.start(pending, before, pass);
            int prior = ((TeleportState) connection).jr$chapterTeleportId();
            var feet = to.feet();
            if (target == level) {
                VoyageService.moveInLevel(p, feet, to.yaw(), to.pitch());
            } else {
                var transition = new DimensionTransition(target, feet, Vec3.ZERO, to.yaw(), to.pitch(),
                        DimensionTransition.DO_NOTHING);
                if (p.changeDimension(transition) != p) { interrupt(); return; }
            }
            var access = (TeleportState) connection;
            if (p.connection != connection || p.serverLevel() != target || !to.matches(p)
                    || !access.jr$chapterPending() || access.jr$chapterTeleportId() == prior) {
                interrupt();
                return;
            }
            teleportId = access.jr$chapterTeleportId();
            sent = proof;
            deadline = at + ACK_TICKS;
            p.setDeltaMovement(Vec3.ZERO);
            p.resetFallDistance();
            p.setYHeadRot(to.yaw());
            p.setOnGround(!p.getAbilities().flying);
        }

        void interrupt() {
            stop();
            if (p.connection == connection && !p.hasDisconnected()) tell(p, "recovery");
        }

        void stop() {
            TRIPS.remove(p, this);
            if (plan != null) plan.close();
        }
    }

    /** At most one transfer per login. A delayed ACK in the same connection is never a recovery receipt. */
    private static void check(ServerPlayer p) throws IOException {
        var d = DemonWorlds.snapshot(p.serverLevel());
        if (d == null || busy(p)) return;
        var r = ChapterOrigin.read(p);
        if (r == null) return;
        var j = journal(p);
        var proof = j.load(r);
        if (!r.pending()) {
            if (r.target() != null && proof.kind != Kind.DONE) settle(p, r, proof);
            return;
        }
        if (participant(j.s, r) && r.stage() == Stage.GATHERED) return; // The dream/outbound service owns this.
        if (proof.kind == Kind.ARMED && !d.open()) {
            if (!j.cancel(r)) return;
            proof = j.load(r);
        }
        var where = r.classify(Spot.of(p));
        if (where == Recovery.AT_DESTINATION) {
            if (!proof.matches(r) || !canSettle(p, r, proof) || !r.confirmReturned(p)) {
                tell(p, "recovery");
                return;
            }
            settle(p, ChapterOrigin.read(p), proof);
        } else if (proof.kind == Kind.ROLLBACK) {
            if (where == Recovery.UNMOVED) {
                if (!r.cancelUnmoved(p)) tell(p, "recovery");
            } else if ((where == Recovery.AT_FIELD || where == Recovery.RETRY_RETURN) && r.field().matches(p)) {
                if (!idle(p)) { tell(p, "recovery"); return; }
                TRIPS.put(p, new Trip(p, r, proof, null));
            } else tell(p, "recovery");
        } else if (r.stage() == Stage.RETURNING) tell(p, "recovery");
    }

    private static boolean canSettle(ServerPlayer p, ChapterOrigin r, Proof proof) throws IOException {
        var j = journal(p);
        if (!proof.matches(r) || !proof.equals(j.load(r))) return false;
        if (proof.kind == Kind.ROLLBACK) return !participant(j.s, r);
        if (proof.kind != Kind.CAMP || proof.camp == null || !eligiblePass(j.s, r, proof.camp)) return false;
        var pass = VoyagePass.read(p.serverLevel(), j.s.snapshot(), p.getUUID());
        return proof.camp.equals(pass) || r.stage() == Stage.HOME && proof.settled().equals(pass);
    }

    /** Commit order: validated arrival -> HOME in origin -> close matching camp pass -> seal proof.
     * Replaying after a stop between writes performs only the missing bookkeeping. */
    private static void settle(ServerPlayer p, ChapterOrigin r, Proof proof) throws IOException {
        if (r == null || r.stage() != Stage.HOME || !canSettle(p, r, proof))
            throw new IOException("Inconsistent chapter return receipt");
        var j = journal(p);
        if (proof.camp != null) {
            var pass = VoyagePass.read(p.serverLevel(), j.s.snapshot(), p.getUUID());
            if (proof.camp.equals(pass)) proof.settled().write(p.serverLevel(), j.s.snapshot(), proof.camp);
            else if (!proof.settled().equals(pass)) throw new IOException("Another voyage superseded this operation");
        }
        j.write(r, proof, new Proof(Kind.DONE, proof.operation, proof.camp, proof.from, proof.target));
        if (proof.camp != null) dev.joblessreincarnation.roa.FirstFire.left(p);
        tell(p, "origin_returned");
        if (p.serverLevel().dimension() == Level.OVERWORLD && j.s.snapshot().open()) PlayerDiary.sync(p);
    }

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || p.isFakePlayer()
                || DemonWorlds.snapshot(p.serverLevel()) == null) return;
        try {
            var s = store(p.serverLevel(), p.getUUID());
            var r = s.read();
            if (r == null || participant(s, r) && r.stage() == Stage.GATHERED) return;
            if (!r.pending() && (r.target() == null || new Journal(s).load(r).kind == Kind.DONE)) return;
            // A verified endpoint may be left as soon as the login teleport is acknowledged.
            CHECK.put(p, new Check(now(p) + 1, r));
        } catch (IOException | RuntimeException bad) { warn(p, bad); }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        var server = e.getServer();
        for (var p : List.copyOf(CHECK.keySet())) {
            if (p.serverLevel().getServer() != server) continue;
            var pending = CHECK.get(p);
            long time = now(p), due = pending.due();
            if (time < due) continue;
            if (p.isRemoved() || p.hasDisconnected()) { CHECK.remove(p); continue; }
            if (p.connection instanceof TeleportState state && state.jr$chapterPending() && time - due < 600) continue;
            if (p.isInWaterOrBubble() && canRetireHere(p, pending.origin())) {
                try {
                    CHECK.remove(p);
                    if (!pending.origin().cancelUnmoved(p)) tell(p, "recovery");
                    continue;
                } catch (IOException | RuntimeException bad) { CHECK.remove(p); warn(p, bad); continue; }
            }
            if (time - due >= 20 && (time - due) % 10 != 0) continue;
            if (!idle(p)) {
                if (time - due >= 600) { CHECK.remove(p); if (blocked(p)) tell(p, "recovery"); }
                continue;
            }
            CHECK.remove(p);
            try { check(p); }
            catch (IOException | RuntimeException error) { warn(p, error); }
        }
        for (var t : List.copyOf(TRIPS.values())) {
            if (t.p.serverLevel().getServer() != server) continue;
            try { t.tick(); }
            catch (IOException | RuntimeException error) { t.stop(); warn(t.p, error); }
        }
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        CHECK.remove(p);
        var t = TRIPS.get(p);
        if (t != null) t.stop();
    }

    @SubscribeEvent public static void stopping(ServerStoppingEvent event) {
        var server = event.getServer();
        CHECK.keySet().removeIf(p -> p.serverLevel().getServer() == server);
        for (var t : List.copyOf(TRIPS.values())) if (t.p.serverLevel().getServer() == server) t.stop();
    }

    private static void tell(ServerPlayer p, String suffix) {
        p.sendSystemMessage(Component.translatable("message.jobless_reincarnation.voyage." + suffix));
    }

    private static void warn(ServerPlayer p, Exception e) {
        JoblessReincarnation.LOGGER.error("Preserving inconsistent chapter return for {}", p.getUUID(), e);
        if (!p.hasDisconnected()) tell(p, "record_invalid");
    }

    enum Kind { ARMED, ROLLBACK, CAMP, DONE }

    /** Immutable preparation evidence and an independently checked return operation.
     * Never turn a mismatched OPEN roster into permission based on a player file alone. */
    record Proof(Kind kind, UUID operation, @Nullable VoyagePass camp, @Nullable Spot from, @Nullable Spot target) {
        Proof {
            if (operation.version() != 4 || operation.variant() != 2 || (from == null) != (target == null)
                    || kind == Kind.ARMED && (from != null || camp != null)
                    || kind == Kind.ROLLBACK && camp != null || kind == Kind.CAMP && camp == null
                    || (kind == Kind.CAMP || kind == Kind.DONE) && from == null)
                throw new IllegalArgumentException("Invalid return evidence");
        }

        boolean matches(ChapterOrigin r) {
            return from != null && from.equals(r.from()) && target.equals(r.target());
        }

        VoyagePass settled() {
            // The original format only stores overworld coordinates. Keep that last actual
            // overworld leg intact and record the real cross-dimensional endpoint exclusively in ChapterOrigin.
            return new VoyagePass(camp.world(), camp.batch(), camp.player(), operation, VoyagePass.Leg.HOME,
                    true, camp.home(), camp.from(), camp.to());
        }
    }

    record Journal(Store s) {
        Path file(ChapterOrigin r) {
            return s.data().resolve("jobless_chapter_return").resolve(r.batch().toString()).resolve(s.player() + ".dat");
        }

        private CompoundTag encode(ChapterOrigin r, Proof proof) {
            var data = new CompoundTag();
            data.putInt("format", 1);
            data.put("sealed", new DemonLedger.Snapshot(s.snapshot().identity(), s.snapshot().atlas(), null).save());
            data.put("origin", r.changed(Stage.PREPARED, null, null).save());
            data.putString("kind", proof.kind.name());
            data.putUUID("operation", proof.operation);
            if (proof.camp != null) data.put("camp", proof.camp.save());
            if (proof.from != null) {
                data.put("from", proof.from.save());
                data.put("target", proof.target.save());
            }
            return data;
        }

        private Proof decode(ChapterOrigin r, CompoundTag tag) throws IOException {
            try {
                var proof = new Proof(Kind.valueOf(tag.getString("kind")), tag.getUUID("operation"),
                        tag.contains("camp") ? VoyagePass.parse(tag.getCompound("camp"), s.snapshot(), s.player()) : null,
                        tag.contains("from") ? Spot.parse(tag.getCompound("from")) : null,
                        tag.contains("target") ? Spot.parse(tag.getCompound("target")) : null);
                if (!r.world().equals(s.snapshot().identity().world()) || !r.player().equals(s.player())
                        || !tag.equals(encode(r, proof)) || proof.camp != null && !eligiblePass(s, r, proof.camp)
                        || proof.kind == Kind.ROLLBACK && participant(s, r))
                    throw new IOException("Foreign chapter return proof");
                return proof;
            } catch (RuntimeException bad) {
                throw new IOException("Unreadable chapter return proof", bad);
            }
        }

        Proof load(ChapterOrigin r) throws IOException {
            try { return decode(r, DemonLedger.read(file(r))); }
            catch (RuntimeException bad) { throw new IOException("Damaged chapter return proof", bad); }
        }

        void write(ChapterOrigin r, @Nullable Proof expected, Proof next) throws IOException {
            var tag = encode(r, next);
            if (!next.equals(decode(r, tag))) throw new IOException("Noncanonical return evidence");
            DemonLedger.publish(file(r), expected == null ? null : encode(r, expected), tag);
        }

        void arm(ChapterOrigin r) throws IOException {
            if (s.snapshot().open() || r.stage() != Stage.PREPARED) throw new IOException("Late origin reservation");
            if (Files.notExists(file(r), LinkOption.NOFOLLOW_LINKS)) {
                write(r, null, new Proof(Kind.ARMED, UUID.randomUUID(), null, null, null));
            } else if (load(r).kind != Kind.ARMED) throw new IOException("Retired origin reservation");
        }

        boolean cancel(ChapterOrigin r) throws IOException {
            var proof = load(r);
            if (proof.kind == Kind.ROLLBACK) return true;
            if (s.snapshot().open() || proof.kind != Kind.ARMED || !r.pending()) return false;
            write(r, proof, new Proof(Kind.ROLLBACK, UUID.randomUUID(), null, null, null));
            return true;
        }

        Proof start(ChapterOrigin r, Proof before, @Nullable VoyagePass camp) throws IOException {
            if (r.stage() != Stage.RETURNING || !r.equals(s.read()) || !before.equals(load(r)))
                throw new IOException("Changed return operation");
            if (camp == null) {
                if (before.kind != Kind.ROLLBACK || !r.field().matches(r.from()) || participant(s, r))
                    throw new IOException("Not a canceled gathering");
            } else if (!eligiblePass(s, r, camp) || before.kind != Kind.ARMED
                    && !(before.kind == Kind.CAMP && camp.equals(before.camp))) {
                throw new IOException("Changed first voyage receipt");
            }
            var proof = new Proof(camp == null ? Kind.ROLLBACK : Kind.CAMP, UUID.randomUUID(), camp, r.from(), r.target());
            write(r, before, proof);
            return proof;
        }
    }
}
