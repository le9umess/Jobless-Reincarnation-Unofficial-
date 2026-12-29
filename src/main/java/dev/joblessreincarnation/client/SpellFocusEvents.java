package dev.joblessreincarnation.client;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.StoneCannonProjectile;
import dev.joblessreincarnation.magic.WaterBolt;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class SpellFocusEvents {
    private static final CastVisibility<Player> WATER = new CastVisibility<>();
    private static final CastVisibility<Player> STONE = new CastVisibility<>();

    private SpellFocusEvents() {}

    static CastVisibility.Focus water(ClientLevel level, int caster) { return gather(WATER, level, caster); }
    static CastVisibility.Focus stone(ClientLevel level, int caster) { return gather(STONE, level, caster); }

    private static CastVisibility.Focus gather(CastVisibility<Player> channel, ClientLevel level, int caster) {
        if (caster >= 0 && level.getEntity(caster) instanceof Player player && !player.isRemoved()) {
            return channel.gather(player, player.tickCount);
        }
        return channel.gather(null, 0);
    }

    // Projectile.recreateFromPacket has already resolved its owner. The projectile itself isn't indexed yet.
    @SubscribeEvent(priority = EventPriority.LOWEST)
    private static void joined(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ClientLevel level)) return;
        var entity = event.getEntity();
        if (entity instanceof WaterBolt bolt) release(WATER, level, bolt.getOwner());
        else if (entity instanceof StoneCannonProjectile stone) release(STONE, level, stone.getOwner());
    }

    private static void release(CastVisibility<Player> channel, ClientLevel level, Entity owner) {
        if (owner instanceof Player player && player.level() == level && !player.isRemoved()
                && level.getEntity(player.getId()) == player) channel.release(player, player.tickCount);
    }

    @SubscribeEvent
    private static void left(EntityLeaveLevelEvent event) {
        if (event.getLevel() instanceof ClientLevel && event.getEntity() instanceof Player player) {
            WATER.forget(player);
            STONE.forget(player);
        }
    }

    @SubscribeEvent private static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel) reset();
    }

    @SubscribeEvent private static void logout(ClientPlayerNetworkEvent.LoggingOut event) { reset(); }

    private static void reset() {
        WATER.clear();
        STONE.clear();
    }
}
