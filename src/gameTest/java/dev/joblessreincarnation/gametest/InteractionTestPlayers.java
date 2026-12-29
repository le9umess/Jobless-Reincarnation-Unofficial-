package dev.joblessreincarnation.gametest;

import dev.joblessreincarnation.encounter.StoneTreantParty;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One synchronous interaction, including when invoked from inside a delayed test step. */
public final class InteractionTestPlayers {
    private final ServerLevel level;
    private final StoneTreantParty party;
    private final List<ServerPlayer> members = new ArrayList<>(2);
    private final List<Runnable> dropChecks = new ArrayList<>();

    private InteractionTestPlayers(ServerLevel level, StoneTreantParty party) {
        this.level = level;
        this.party = party;
    }

    public static void run(GameTestHelper h, Interaction action) {
        InteractionTestPlayers actors;
        try (var party = new StoneTreantParty(h)) {
            actors = new InteractionTestPlayers(h.getLevel(), party);
            try {
                action.run(actors);
            } finally {
                for (var player : actors.members) {
                    player.inventoryMenu.setCarried(ItemStack.EMPTY);
                    player.getInventory().clearContent();
                }
                for (var cleanup : actors.dropChecks) cleanup.run();
            }
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not register a survival actor for the interaction", failure);
        }
        var list = actors.level.getServer().getPlayerList();
        for (var player : actors.members) {
            var id = player.getUUID();
            if (!player.isRemoved() || actors.level.getEntity(id) != null || actors.level.players().contains(player)
                    || list.getPlayer(id) != null || list.getPlayers().contains(player)
                    || player.connection.isAcceptingMessages() || !player.getInventory().isEmpty()) {
                throw new IllegalStateException("Test interaction retained a player, inventory or connection: " + id);
            }
        }
    }

    public ServerPlayer at(BlockPos feet) throws ReflectiveOperationException {
        return at(Vec3.atBottomCenterOf(feet));
    }

    public ServerPlayer at(Vec3 feet) throws ReflectiveOperationException {
        var player = party.add(feet);
        members.add(player);
        return player;
    }

    // Harvest and container removal can emit real pickups. Only new items at this cell in this tick belong to us.
    public void collectDropsAt(BlockPos source) {
        var cell = new AABB(source);
        var prior = Set.copyOf(level.getEntitiesOfClass(ItemEntity.class, cell));
        dropChecks.add(() -> level.getEntitiesOfClass(ItemEntity.class, cell, item -> !prior.contains(item))
                .forEach(ItemEntity::discard));
    }

    @FunctionalInterface
    public interface Interaction {
        void run(InteractionTestPlayers actors) throws ReflectiveOperationException;
    }
}
