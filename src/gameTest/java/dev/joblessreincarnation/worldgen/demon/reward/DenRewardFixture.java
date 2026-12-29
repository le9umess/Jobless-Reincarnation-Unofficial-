package dev.joblessreincarnation.worldgen.demon.reward;

import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;

/** In-memory world facts for workbench tests inside DemonMusicAdmission.check(OPEN). */
public final class DenRewardFixture {
    private DenRewardFixture() {}

    public static void withWin(ServerPlayer owner, Runnable run) {
        var level = owner.serverLevel();
        var server = level.getServer();
        if (!(server instanceof GameTestServer) || !server.isSameThread() || server.overworld() != level)
            throw new IllegalStateException("Temporary den data requires the GameTest overworld thread");
        var world = DemonWorlds.identity(level).orElseThrow();
        var ledger = new DenWins();
        // Only the award history is synthetic. No unlock flag on the actor or replacement recipe checks.
        var ground = new DenGround(world, new BlockPos(25, 87, 30), new BlockPos(29, 87, 29),
                new BlockPos(31, 87, 30), List.of());
        if (ledger.win(ground, UUID.randomUUID(), List.of(owner.getUUID()), level.getGameTime()) == null)
            throw new IllegalStateException("No fixture win");
        using(owner, ledger, run);
    }

    @SuppressWarnings("unchecked")
    static void using(ServerPlayer owner, DenWins ledger, Runnable run) {
        var level = owner.serverLevel();
        if (!(level.getServer() instanceof GameTestServer) || !level.getServer().isSameThread()
                || level != level.getServer().overworld()) throw new IllegalStateException("Requires isolated GameTest");
        try {
            var field = DimensionDataStorage.class.getDeclaredField("cache");
            field.setAccessible(true);
            var cache = (Map<String, SavedData>) field.get(level.getDataStorage());
            boolean present = cache.containsKey(DenWins.NAME);
            if (cache.get(DenWins.NAME) != null) throw new IllegalStateException("Never replace a real ledger");
            cache.put(DenWins.NAME, ledger);
            try {
                run.run();
            } finally {
                if (present) cache.put(DenWins.NAME, null);
                else cache.remove(DenWins.NAME);
            }
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Cannot isolate the GameTest victory ledger", failure);
        }
    }
}
