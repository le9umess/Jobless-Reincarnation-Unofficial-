package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.PlayerDiary;
import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.npc.GraduationExcursion;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.roa.CampCompanion;
import dev.joblessreincarnation.roa.FirstFire;
import dev.joblessreincarnation.roa.RoaStory;
import dev.joblessreincarnation.roa.RoaStudy;
import dev.joblessreincarnation.roa.TurningPointScene;
import dev.joblessreincarnation.roa.VoyageEstate;
import dev.joblessreincarnation.roa.ChapterJourney;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import dev.joblessreincarnation.worldgen.demon.VoyagePass.Place;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

/** Ordinary round trips and persisted recovery. The chapter owns its preloaded first transfer. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class VoyageService {
    private static final String PREFIX = "message.jobless_reincarnation.voyage.";
    private static final Map<ServerPlayer,Trip> TRIPS = new IdentityHashMap<>();
    private static final Map<ServerPlayer,Boolean> CHECKED = new WeakHashMap<>();
    private static final int ACK_TIMEOUT = 100;
    private static final Map<ServerPlayer, FirstArrival> JOURNAL = new WeakHashMap<>();

    public static @Nullable FirstArrival firstArrivalForDiary(ServerPlayer p) {
        return JOURNAL.get(p);
    }
    private VoyageService() {}

    private static Component text(String suffix) { return Component.translatable(PREFIX+suffix); }
    private static Component diary() { return Component.translatable("item.jobless_reincarnation.diary"); }

    /**
     * Same-level transports happen at ServerTickEvent.Post, after vanilla's position
     * baseline and chunk batch for this tick. A local connection can ACK and echo PosRot
     * before the next tick. Rebase just this authorized move, as changeDimension does.
     * Keep the native teleport ID and pending position: only the real ACK may finish it.
     */
    public static void moveInLevel(ServerPlayer player, Vec3 feet, float yaw, float pitch) {
        var level = player.serverLevel();
        var previous = player.chunkPosition();
        var connection = player.connection;
        connection.teleport(feet.x, feet.y, feet.z, yaw, pitch);
        connection.resetPosition();
        if (!previous.equals(player.chunkPosition()) && level.getEntity(player.getUUID()) == player) {
            level.getChunkSource().move(player);
            // Queue around the actual destination, never send a synthetic block or skip
            // vanilla's limit on outstanding batches, even for short-lived travel tickets.
            if (connection.chunkSender.isPending(player.chunkPosition().toLong()))
                connection.chunkSender.sendNextChunks(player);
        }
    }

    public static boolean hasTrip(ServerPlayer p) { return TRIPS.containsKey(p) || ChapterReturnService.busy(p)
            || ChapterTransit.inFlight(p); }

    private static boolean available(ServerPlayer p) {
        return safeActivity(p, false);
    }

    public static boolean safeActivity(ServerPlayer p, boolean gathering) {
        var level = p.serverLevel();
        return (gathering || level.dimension() == Level.OVERWORLD) && !p.isFakePlayer() && p.isAlive() && !p.isRemoved()
                && (gathering || !p.isSpectator()) && !p.isSleeping() && !p.isPassenger() && !p.isVehicle() && !p.isFallFlying()
                && !p.wonGame && p.getCamera() == p && !p.isChangingDimension() && !p.isUsingItem()
                && !p.isInLava() && !p.isOnFire() && (!p.isInWaterOrBubble() || gathering && p.getAirSupply() > 100)
                && p.hurtTime == 0 && p.fallDistance < 1
                && (p.getLastHurtByMob()==null || p.tickCount - p.getLastHurtByMobTimestamp() > 100)
                && (p.onGround() || p.getAbilities().flying || gathering && p.isInWaterOrBubble())
                && p.connection != null && !p.hasDisconnected() && p.connection.isAcceptingMessages()
                && p.containerMenu == p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty()
                && level.getServer().getPlayerList().getPlayer(p.getUUID()) == p
                && level.getEntity(p.getUUID()) == p && level.isPositionEntityTicking(p.blockPosition())
                && p.hasData(ModAttachments.NAMING) && p.getData(ModAttachments.NAMING).settled()
                && PaulDuel.forPlayer(p) == null && GraduationExcursion.viewStage(p) == null
                && RoaStory.read(p).ride().isEmpty() && RoaStudy.read(p).usable(RoaStory.read(p));
    }

    /** A spectator on this world's opening roster can finish their own interrupted
     * first passage and go back. This does not grant ordinary journeys or camp rewards. */
    private static boolean chapterActivity(ServerPlayer p) {
        if (!p.isSpectator()) return available(p);
        if (p.serverLevel().dimension() != Level.OVERWORLD || !safeActivity(p, true)) return false;
        var d = DemonWorlds.snapshot(p.serverLevel());
        if (d == null || !d.open() || !d.departure().roster().contains(p.getUUID())) return false;
        try {
            var r = ChapterOrigin.read(p);
            return r != null && r.pending() && r.batch().equals(d.departure().id())
                    && (r.stage() == ChapterOrigin.Stage.GATHERED || r.stage() == ChapterOrigin.Stage.RETURNING);
        } catch (IOException | RuntimeException invalid) {
            return false;
        }
    }

    public static boolean canStage(ServerPlayer p) {
        var server = p.serverLevel().getServer();
        return server.isSameThread() && !ChapterReturnService.busy(p) && !TRIPS.containsKey(p) && chapterActivity(p)
                && p.connection.player == p && p.inventoryMenu.getCarried().isEmpty() && !CampCompanion.occupied(p);
    }

    /** Shared guard for personal camp actions. Session ownership is checked by NpcDialogues. */
    public static boolean atCampReady(ServerPlayer p) {
        if (!p.serverLevel().getServer().isSameThread() || !available(p) || TRIPS.containsKey(p) || TurningPointScene.busy(p)) return false;
        var d = DemonWorlds.snapshot(p.serverLevel());
        if (d == null || !d.open() || !atCamp(p,d.atlas())) return false;
        try {
            var record = VoyagePass.read(p.serverLevel(),d,p.getUUID());
            return record == null || !record.pending();
        } catch (IOException | RuntimeException invalid) {
            return false;
        }
    }

    public static boolean atCamp(ServerPlayer p, DemonAtlas atlas) {
        if (p.serverLevel().dimension() != Level.OVERWORLD) return false;
        return nearCamp(p.position(),atlas);
    }

    static boolean nearCamp(Vec3 feet, DemonAtlas atlas) {
        return feet.distanceToSqr(VoyageLanding.campSpots(atlas).getFirst().feet()) <= 24 * 24;
    }

    enum Shore { FITTOA, REMOTE, MAIN, CAMP }

    /** Use the same closed, padded coastal gate as travel protection. No chunk or block lookup. */
    static Shore shore(DemonAtlas atlas, AABB bounds, Vec3 feet) {
        if (atlas.main().blocks(bounds.minX,bounds.minZ,bounds.maxX,bounds.maxZ))
            return nearCamp(feet,atlas) ? Shore.CAMP : Shore.MAIN;
        return atlas.intersects(bounds.minX,bounds.minZ,bounds.maxX,bounds.maxZ) ? Shore.REMOTE : Shore.FITTOA;
    }

    private static Shore shore(ServerPlayer player, DemonAtlas atlas) {
        return shore(atlas,player.getBoundingBox(),player.position());
    }

    /** A separate prompt works for the first group, late joiners and returnees.
     * Being on an island is not evidence that a player witnessed an earlier chapter. */
    public static boolean offer(ServerPlayer p) {
        var level = p.serverLevel();
        if (!level.getServer().isSameThread()) return false;
        var world = DemonWorlds.snapshot(level);
        if (world == null || !world.open()) return false;
        if (ChapterReturnService.busy(p) || !chapterActivity(p) || TRIPS.containsKey(p) || CampCompanion.occupied(p) || NpcDialogues.reading(p)
                || TurningPointScene.occupied(p)) return tell(p,"not_ready");
        try {
            var pass = recover(p,world);
            var source = shore(p,world.atlas());
            boolean pending = pass != null && pass.pending();
            if (pass == null && (source == Shore.FITTOA || source == Shore.REMOTE)) {
                var first = FirstArrival.read(p);
                if (first != null && first.stage() == FirstArrival.Stage.DREAM_PENDING)
                    return TurningPointScene.resume(p);
            }
            // Travelling back from an outlying island must not open a spectator shortcut.
            if (source == Shore.REMOTE && !pending && p.isSpectator()) return tell(p,"not_ready");
            if (source == Shore.REMOTE && !ChapterReturnService.mayDock(p)) return tell(p,"recovery");
            if (source == Shore.MAIN && !pending) return tell(p,"camp_only");
            var origin = Place.of(p);
            boolean retry = pending && pass.recover(origin.feet()) == VoyagePass.Recovery.SOURCE;
            boolean home = pending ? !retry || pass.leg()==VoyagePass.Leg.INBOUND : source == Shore.CAMP;
            String question = pending && !retry ? "recovery" : home ? "return_offer" : "depart_offer";
            var option = new NpcDialogues.Option(text(home ? "return" : "depart"),
                    () -> start(p,world,pass,origin,source,home));
            var defer = new NpcDialogues.Option(text("later"),() -> {});
            var choices = new ArrayList<NpcDialogues.Option>(4);
            if (home && !pending && !p.isSpectator() && VoyageEstate.canCollect(p))
                choices.add(new NpcDialogues.Option(text("staff_collect"), () -> {
                    if (VoyageEstate.collect(p)) PlayerDiary.sync(p);
                }));
            if (home && !pending && !p.isSpectator() && RoaLessons.campEligible(p)) {
                var server = level.getServer();
                // The trip prompt still owns the personal turn during its callback.
                choices.add(new NpcDialogues.Option(text("lesson"), () ->
                        server.tell(new TickTask(server.getTickCount(), () -> {
                            if (p.serverLevel() == level && DemonWorlds.snapshot(level) == world)
                                RoaLessons.offerCamp(p);
                        }))));
            }
            choices.add(option);
            choices.add(defer);
            return NpcDialogues.personal(p, diary(), text(question), choices.toArray(NpcDialogues.Option[]::new)) != null;
        } catch (IOException | RuntimeException problem) {
            return invalid(p,problem);
        }
    }

    private static boolean tell(ServerPlayer p, String suffix) {
        p.sendSystemMessage(text(suffix));
        return false;
    }

    private static boolean invalid(ServerPlayer p, Exception problem) {
        JoblessReincarnation.LOGGER.warn("Voyage record preserved for {}",p.getUUID(),problem);
        p.sendSystemMessage(text("record_invalid"));
        return false;
    }

    private static void start(ServerPlayer p, DemonLedger.Snapshot world, @Nullable VoyagePass previous,
                              Place offeredAt, Shore source, boolean home) {
        var level = p.serverLevel();
        if (TurningPointScene.occupied(p) || ChapterReturnService.busy(p)
                || !chapterActivity(p) || DemonWorlds.snapshot(level) != world || TRIPS.containsKey(p) || CampCompanion.occupied(p)
                || !offeredAt.matches(p.position()) || source != shore(p,world.atlas())) {
            tell(p,"not_ready");
            return;
        }
        try {
            if (!Objects.equals(previous,VoyagePass.read(level,world,p.getUUID()))) {
                tell(p,"interrupted");
                return;
            }
            if (home && ChapterReturnService.tryReturn(p, previous)) return;
            if (p.isSpectator() && home) { tell(p, "not_ready"); return; }
            var endpoint = home ? previous != null && (previous.visited() || previous.pending())
                    ? previous.home() : Place.at(world.identity().home(),0) : null;
            var trip = new Trip(p,world,previous,Place.of(p),new VoyageLanding(level,world,endpoint),source,home);
            TRIPS.put(p,trip);
            tell(p,"preparing");
        } catch (IOException | RuntimeException problem) {
            invalid(p,problem);
        }
    }

    private static final class Trip {
        final ServerPlayer player;
        final ServerGamePacketListenerImpl connection;
        final DemonLedger.Snapshot world;
        final @Nullable VoyagePass previous;
        final Place origin;
        final VoyageLanding landing;
        final Shore source;
        final boolean home;
        final long start;
        private @Nullable VoyagePass intent;
        private long deadline;

        Trip(ServerPlayer player, DemonLedger.Snapshot world, @Nullable VoyagePass previous,
             Place origin, VoyageLanding landing, Shore source, boolean home) {
            this.player = player;
            connection = player.connection;
            this.world = world;
            this.previous = previous;
            this.origin = origin;
            this.landing = landing;
            this.source = source;
            this.home = home;
            start = player.serverLevel().getServer().getTickCount();
        }

        void tick() throws IOException {
            var level = player.serverLevel();
            long now = level.getServer().getTickCount();
            if (intent != null) {
                if (now >= deadline || !player.isAlive() || player.connection != connection
                        || level.dimension() != Level.OVERWORLD) stop("recovery");
                return;
            }
            if (!chapterActivity(player) || player.connection != connection || CampCompanion.occupied(player) || world != DemonWorlds.snapshot(level)
                    || !origin.matches(player.position()) || NpcDialogues.reading(player)
                    || source != shore(player,world.atlas())
                    || now-start > 900 || now < start) {
                stop("interrupted");
                return;
            }
            var status = landing.advance(player,now);
            if (status == VoyageLanding.Status.WAITING) return;
            if (status == VoyageLanding.Status.FAILED) { stop("interrupted"); return; }
            Place dest = landing.position();
            if (!VoyageLanding.safe(level,player,dest)) { stop("interrupted"); return; }
            if (source == Shore.REMOTE && !ChapterReturnService.mayDock(player)) { stop("recovery"); return; }
            var route = previous != null && previous.pending()
                    ? previous.retry(origin,dest,home)
                    : source == Shore.REMOTE ? VoyagePass.remote(world,player.getUUID(),previous,origin,dest)
                    : VoyagePass.intent(world,player.getUUID(),previous,origin,dest,!home);
            // Record the exact destination before asking vanilla to move the player.
            route.write(level,world,previous);
            intent = route;
            deadline = now + ACK_TIMEOUT;
            Vec3 target = dest.feet();
            player.setDeltaMovement(Vec3.ZERO);
            player.resetFallDistance();
            moveInLevel(player, target, dest.yaw(), dest.pitch());
            if (!dest.matches(player.position())) { stop("interrupted"); return; }
            player.setYHeadRot(dest.yaw());
            player.setOnGround(!player.getAbilities().flying);
        }

        void accepted() throws IOException {
            if (intent == null || connection == null || player.connection != connection || connection.player != player
                    || !player.isAlive() || player.isRemoved() || player.serverLevel().getEntity(player.getUUID()) != player
                    || player.hasDisconnected() || !connection.isAcceptingMessages()
                    || player.serverLevel().getServer().getPlayerList().getPlayer(player.getUUID()) != player
                    || player.serverLevel().dimension() != Level.OVERWORLD || !intent.to().matches(player.position())
                    || world != DemonWorlds.snapshot(player.serverLevel())) return;
            if (!VoyageLanding.safe(player.serverLevel(),player,intent.to())) {
                stop("recovery");
                return;
            }
            player.setDeltaMovement(Vec3.ZERO);
            player.resetFallDistance();
            player.setOnGround(!player.getAbilities().flying);
            intent.arrive().write(player.serverLevel(),world,intent);
            CHECKED.put(player,Boolean.TRUE);
            stop(home ? "returned" : "arrived");
            if (home) FirstFire.left(player);
            else settleArrival(player, intent.arrive());
            PlayerDiary.sync(player);
        }

        void stop(@Nullable String suffix) {
            if (!TRIPS.remove(player,this)) return;
            landing.close();
            if (suffix != null && player.connection == connection && !player.hasDisconnected()) tell(player,suffix);
        }
    }

    /** Called only by the server's vanilla acknowledgement hook. */
    public static void acknowledged(ServerPlayer player) {
        if (ChapterReturnService.acknowledged(player) || ChapterJourney.acknowledged(player)
                || ChapterTransit.acknowledged(player)) return;
        var trip = TRIPS.get(player);
        if (trip == null) return;
        try { trip.accepted(); }
        catch (IOException | RuntimeException failed) {
            trip.stop(null);
            invalid(player,failed);
        }
    }

    /** Normal ACK, recovered ACK and the crash window after a completed ACK share this receipt. */
    static void settleArrival(ServerPlayer p, VoyagePass pass) throws IOException {
        if (!pass.visited()) return;
        if (pass.leg() == VoyagePass.Leg.AT_CAMP) FirstFire.arrived(p);
        var first = FirstArrival.read(p);
        if (first == null) return;
        var settled = first.stage() == FirstArrival.Stage.DEPARTURE_PENDING ? FirstArrival.reconcileArrival(p) : first;
        if (settled == null || settled.stage() != FirstArrival.Stage.ARRIVED) return;
        JOURNAL.put(p, settled);
        if (pass.leg() == VoyagePass.Leg.AT_CAMP && first.stage() != FirstArrival.Stage.ARRIVED)
            TurningPointScene.wake(p);
    }

    private static @Nullable VoyagePass recover(ServerPlayer player, DemonLedger.Snapshot world) throws IOException {
        var level = player.serverLevel();
        var previous = VoyagePass.read(level,world,player.getUUID());
        if (previous == null) return null;
        if (!previous.pending()) {
            settleArrival(player, previous);
            return previous;
        }
        switch (previous.recover(player.position())) {
            case DESTINATION -> {
                if (!VoyageLanding.safe(level,player,previous.to())) {
                    if (!CHECKED.containsKey(player)) tell(player,"recovery");
                    return previous;
                }
                var settled = previous.arrive();
                settled.write(level,world,previous);
                if (settled.leg() == VoyagePass.Leg.HOME) FirstFire.left(player);
                settleArrival(player, settled);
                PlayerDiary.sync(player);
                return settled;
            }
            case ELSEWHERE -> {
                if (!CHECKED.containsKey(player)) tell(player,"recovery");
            }
            default -> {}
        }
        return previous;
    }

    @SubscribeEvent public static void loginTick(PlayerTickEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p.tickCount < 40 || p.tickCount%20 != 0
                || CHECKED.containsKey(p) || hasTrip(p) || TurningPointScene.occupied(p) || DemonWorlds.phase(p.serverLevel()) != DemonWorlds.Phase.OPEN
                || !chapterActivity(p) || NpcDialogues.reading(p)) return;
        var world = DemonWorlds.snapshot(p.serverLevel());
        if (world == null || !world.open()) return;
        try {
            recover(p,world);
            PlayerDiary.sync(p);
        } catch (IOException | RuntimeException problem) {
            invalid(p,problem);
        } finally {
            CHECKED.put(p,Boolean.TRUE);
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (!TRIPS.isEmpty()) for (var trip : List.copyOf(TRIPS.values())) {
            if (trip.player.serverLevel().getServer() != e.getServer()) continue;
            try { trip.tick(); }
            catch (RuntimeException | IOException problem) {
                trip.stop(null);
                invalid(trip.player,problem);
            }
        }
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        var trip = TRIPS.get(p);
        if (trip != null) trip.stop(null);
        CHECKED.remove(p);
        JOURNAL.remove(p);
    }

    @SubscribeEvent public static void stopping(ServerStoppingEvent e) {
        for (var trip : List.copyOf(TRIPS.values()))
            if (trip.player.serverLevel().getServer() == e.getServer()) trip.stop(null);
        CHECKED.keySet().removeIf(p -> p.serverLevel().getServer()==e.getServer());
        JOURNAL.keySet().removeIf(p -> p.serverLevel().getServer()==e.getServer());
    }
}
