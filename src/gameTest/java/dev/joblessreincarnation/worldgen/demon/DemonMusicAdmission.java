package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.worldgen.demon.DemonWorlds.Phase;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.RandomState;

/** Synchronous in-memory admission for an unbound GameTest world only. Never bind, open or save. */
public final class DemonMusicAdmission {
    @SuppressWarnings("unchecked")
    public static void check(ServerLevel level, Phase phase, DemonAtlas atlas, boolean verified,
                             Runnable test) throws ReflectiveOperationException {
        var server = level.getServer();
        if (!(server instanceof GameTestServer) || !server.isSameThread() || level != server.overworld())
            throw new IllegalStateException("Requires the isolated GameTest overworld on its server thread");
        var state = level.getChunkSource().randomState();
        var field = DemonWorlds.class.getDeclaredField("ACTIVE");
        field.setAccessible(true);
        var registry = (Map<RandomState, Object>) field.get(null);
        var ctor = Class.forName(DemonWorlds.class.getName() + "$Admission").getDeclaredConstructor(
                Phase.class, DemonAtlas.class, DemonLedger.Snapshot.class, BlockPos.class, boolean.class, boolean.class);
        ctor.setAccessible(true);
        var camp = atlas.marks().getFirst();
        var at = new BlockPos(camp.x(), 75, camp.z());
        var id = UUID.randomUUID();
        var proof = new DemonLedger.Identity(id, atlas.seed(), UUID.randomUUID(), 1, 77L, at, at, 123L);
        var departure = verified && phase == Phase.OPEN
                ? new DemonLedger.Departure(UUID.randomUUID(), id, false, List.of(id), at) : null;
        var snapshot = verified ? new DemonLedger.Snapshot(proof, atlas, departure) : null;
        var entry = ctor.newInstance(phase, atlas, snapshot, at, false, false);

        // ACTIVE is a synchronized map. Do not expose a transient admission to other threads or ticks.
        synchronized (registry) {
            if (registry.containsKey(state)) throw new IllegalStateException("Never replace a live admission");
            registry.put(state, entry);
            try {
                if (DemonWorlds.phase(level) != phase || DemonWorlds.active(state) != (verified ? atlas : null))
                    throw new AssertionError("Unexpected test admission");
                test.run();
                if (registry.get(state) != entry || DemonWorlds.snapshot(level) != snapshot)
                    throw new AssertionError("Music must not publish a new admission or change the ledger");
            } finally {
                registry.remove(state);
            }
        }
    }

    private DemonMusicAdmission() {}
}
