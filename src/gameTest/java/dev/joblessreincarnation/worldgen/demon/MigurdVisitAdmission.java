package dev.joblessreincarnation.worldgen.demon;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.storage.LevelResource;

/** Like DemonMusicAdmission, but the first registered probe is the solo opening witness.
 * A second, late visitor has a personal ticket and never joins that original roster. */
public final class MigurdVisitAdmission {
    private MigurdVisitAdmission() {}

    @FunctionalInterface public interface Body { void run() throws Exception; }

    public static void check(ServerLevel level, DemonAtlas atlas, ServerPlayer owner, ServerPlayer peer, Body body)
            throws Exception {
        check(level,atlas,owner,peer,MigurdProgress.Step.GATE,body);
    }

    public static void check(ServerLevel level, DemonAtlas atlas, ServerPlayer owner, ServerPlayer peer,
                             MigurdProgress.Step expectedPeer, Body body) throws Exception {
        try (var scope = open(level, atlas, owner, peer, expectedPeer)) {
            body.run();
            scope.verify();
        }
    }

    /** Test-only lease for a batch that advances real world ticks. Finish it on the server thread. */
    @SuppressWarnings("unchecked")
    public static Scope open(ServerLevel level, DemonAtlas atlas, ServerPlayer owner, ServerPlayer peer,
                             MigurdProgress.Step expectedPeer) throws Exception {
        var server = level.getServer();
        if (!(server instanceof GameTestServer) || !server.isSameThread() || server.overworld() != level
                || owner == peer || !atlas.hasRoom()) throw new IllegalStateException("Isolated server only");
        var key = level.getChunkSource().randomState();
        var field = DemonWorlds.class.getDeclaredField("ACTIVE");
        field.setAccessible(true);
        var active = (Map<RandomState, Object>) field.get(null);
        var constructor = Class.forName(DemonWorlds.class.getName() + "$Admission").getDeclaredConstructor(
                DemonWorlds.Phase.class, DemonAtlas.class, DemonLedger.Snapshot.class,
                BlockPos.class, boolean.class, boolean.class);
        constructor.setAccessible(true);
        var home = new BlockPos(167, 76, -579);
        var landing = VoyageLanding.campSpots(atlas).getFirst();
        var identity = new DemonLedger.Identity(UUID.randomUUID(), atlas.seed(), UUID.randomUUID(),
                1, 77L, new BlockPos(88, 75, 352), home, 123L);
        var departure = new DemonLedger.Departure(UUID.randomUUID(), owner.getUUID(), false,
                List.of(owner.getUUID()), BlockPos.containing(landing.feet()));
        var opened = new DemonLedger.Snapshot(identity, atlas, departure);
        var admission = constructor.newInstance(DemonWorlds.Phase.OPEN, atlas, opened, home, false, false);
        var data = server.getWorldPath(LevelResource.ROOT).resolve("data");
        var files = new ArrayList<Path>();
        for (var player : List.of(owner, peer)) {
            if (server.getPlayerList().getPlayer(player.getUUID()) != player || player.isFakePlayer()
                    || level.getEntity(player.getUUID()) != player
                    || VoyageService.shore(atlas, player.getBoundingBox(), player.position()) != VoyageService.Shore.MAIN)
                throw new AssertionError("Expected a registered solo traveller at an inland position");
            var id = player.getUUID();
            files.add(data.resolve("jobless_voyage").resolve(id + ".dat"));
            files.add(new FirstFireProgress.Store(data, opened, id).file());
            files.add(new MigurdProgress.Store(data, opened, id).file());
        }
        for (var file : files) {
            if (Files.isSymbolicLink(file.getParent()) || !Files.notExists(file, LinkOption.NOFOLLOW_LINKS))
                throw new IllegalStateException("Do not replace existing records");
        }

        synchronized (active) {
            if (active.containsKey(key)) throw new IllegalStateException("Do not replace a running admission");
            active.put(key, admission);
        }
        Body cleanup = () -> {
            active.remove(key, admission);
            for (var file : files) Files.deleteIfExists(file);
        };
        try {
            if (DemonWorlds.snapshot(level) != opened || DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN)
                throw new AssertionError("Inactive test admission");
            if (ChapterOrigin.read(owner) != null || ChapterOrigin.read(peer) != null)
                throw new AssertionError("Unexpected gathering record");
            var first = ticket(level, opened, owner, landing);
            var second = ticket(level, opened, peer, landing);
            return new Scope(() -> {
                if (!first.equals(VoyagePass.read(level, opened, owner.getUUID()))
                        || !second.equals(VoyagePass.read(level, opened, peer.getUUID()))
                        || FirstFireProgress.read(owner).step() != FirstFireProgress.Step.VILLAGE
                        || ChapterOrigin.read(owner) != null
                        || new ChapterOrigin.Store(data, opened, peer.getUUID()).read() != null
                        || new MigurdProgress.Store(data, opened, peer.getUUID()).read().step() != expectedPeer)
                    throw new AssertionError("Village visit changed a travel or solo admission receipt");
            }, cleanup);
        } catch (Exception | Error failure) {
            try { cleanup.run(); }
            catch (Exception cleanupFailure) { failure.addSuppressed(cleanupFailure); }
            throw failure;
        }
    }

    public static final class Scope implements AutoCloseable {
        private final Body verifier;
        private final Body cleanup;
        private boolean closed;

        private Scope(Body verifier, Body cleanup) {
            this.verifier = verifier;
            this.cleanup = cleanup;
        }

        public void verify() throws Exception { verifier.run(); }

        @Override public void close() throws Exception {
            if (closed) return;
            closed = true;
            cleanup.run();
        }
    }

    private static VoyagePass ticket(ServerLevel level, DemonLedger.Snapshot opened,
                                     ServerPlayer p, VoyagePass.Place landing) throws Exception {
        var intent = VoyagePass.intent(opened, p.getUUID(), null,
                VoyagePass.Place.at(opened.identity().home(), 0), landing, true);
        intent.write(level, opened, null);
        var arrived = intent.arrive();
        arrived.write(level, opened, intent);
        if (!FirstFireProgress.visiting(p)) throw new AssertionError("No confirmed AT_CAMP receipt");
        return arrived;
    }
}
