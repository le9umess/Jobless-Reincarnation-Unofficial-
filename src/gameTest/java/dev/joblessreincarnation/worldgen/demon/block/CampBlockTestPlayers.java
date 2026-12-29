package dev.joblessreincarnation.worldgen.demon.block;

import dev.joblessreincarnation.encounter.StoneTreantParty;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

final class CampBlockTestPlayers {
    private final GameTestHelper test;
    private final StoneTreantParty party;

    private CampBlockTestPlayers(GameTestHelper test, StoneTreantParty party) {
        this.test = test;
        this.party = party;
    }

    // Open a fresh, registered party within each interaction tick, including delayed callbacks.
    static void run(GameTestHelper test, Interaction interaction) {
        try (var party = new StoneTreantParty(test)) {
            interaction.run(new CampBlockTestPlayers(test, party));
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not set up a registered camp test player", failure);
        }
    }

    ServerPlayer add(int relativeX, int relativeZ) throws ReflectiveOperationException {
        var feet = test.absolutePos(new BlockPos(relativeX, 2, relativeZ));
        return party.add(Vec3.atBottomCenterOf(feet));
    }

    @FunctionalInterface
    interface Interaction {
        void run(CampBlockTestPlayers players) throws ReflectiveOperationException;
    }
}
