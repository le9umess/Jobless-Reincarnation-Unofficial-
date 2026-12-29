package dev.joblessreincarnation.magic;

import dev.joblessreincarnation.roa.farewell.PaulFarewell;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.network.FieldStormPayload;
import dev.joblessreincarnation.network.FieldStormPayload.Phase;
import dev.joblessreincarnation.network.FieldStormStrikePayload;
import dev.joblessreincarnation.npc.FamilyResidentEntity;
import dev.joblessreincarnation.npc.GraduationExamData;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** One transient local storm per caster. All simulation runs on the logical server. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class FieldStorm {
    public static final int CHANT_TICKS = 80, MANA_COST = 50;
    private static final int COOLDOWN_TICKS = 20, VIEW_DISTANCE = 64;
    private static final float DAMAGE = 6;
    private static final Map<MinecraftServer, Map<UUID, FieldStorm>> STORMS = new IdentityHashMap<>();

    private final UUID id = UUID.randomUUID();
    private final ServerPlayer owner;
    private final ServerLevel level;
    private final Vec3 centre;
    private final long startTick;
    private final Set<ServerPlayer> viewers = new HashSet<>();
    private Phase phase = Phase.FORMING;
    private long processedTick;

    private FieldStorm(ServerPlayer owner) {
        this.owner = owner;
        level = owner.serverLevel();
        centre = owner.position();
        startTick = level.getGameTime();
        processedTick = startTick;
    }

    static boolean graduated(ServerPlayer player) {
        var exam = GraduationExamData.existing(player.serverLevel());
        return exam != null && exam.passed(player.getUUID());
    }

    private static boolean present(ServerPlayer player, ServerLevel world) {
        return player.level() == world && player.isAlive() && !player.isRemoved() && !player.isSpectator()
                && world.getEntity(player.getUUID()) == player && connected(player);
    }

    private static boolean connected(ServerPlayer player) {
        return player.connection != null && player.connection.getConnection().isConnected();
    }

    public static boolean active(ServerPlayer player) {
        var storms = STORMS.get(player.serverLevel().getServer());
        return storms != null && storms.containsKey(player.getUUID());
    }

    static boolean canOpen(ServerPlayer player) {
        return !active(player) && present(player, player.serverLevel())
                && !GraduationStormCasting.active(player) && !PaulFarewell.active(player);
    }

    static boolean cast(ServerPlayer player, SpellPayment mode) {
        if (mode != SpellPayment.NORMAL || !canOpen(player) || !PaulDuel.canCast(player)
                || !SpellCatalog.CUMULONIMBUS.knows(player) || player.containerMenu != player.inventoryMenu
                || !player.isUsingItem() || player.isShiftKeyDown() || player.getUsedItemHand() != InteractionHand.MAIN_HAND
                || player.getMainHandItem() != player.getUseItem() || !SpellCasting.canUseWand(player, player.getUseItem())
                || player.getTicksUsingItem() < CHANT_TICKS || player.getCooldowns().isOnCooldown(ModContent.TRAINING_STAFF.get()))
            return false;

        var storm = new FieldStorm(player);
        boolean creative = player.getAbilities().instabuild;
        var mana = ManaGrowth.prepare(player);
        var receipt = mana.trySpendWithReceipt(MANA_COST, MagicConfig.RECOVERY_DELAY_TICKS.getAsInt(), COOLDOWN_TICKS, creative);
        if (receipt == null) return false;
        STORMS.computeIfAbsent(storm.level.getServer(), ignored -> new HashMap<>()).put(player.getUUID(), storm);
        TrainingStaffItem.cooldown(player, COOLDOWN_TICKS);
        ManaGrowth.onSpellPaid(player, receipt);
        player.syncData(ModAttachments.MANA);
        storm.syncViewers(storm.startTick, true);
        return true;
    }

    private FieldStormPayload snapshot(long now, Phase current) {
        return new FieldStormPayload(id, level.dimension().location(), centre, startTick, now, current, FieldStormPayload.RADIUS);
    }

    private boolean nearby(ServerPlayer viewer) {
        return viewer.level() == level && !viewer.isRemoved() && connected(viewer)
                && viewer.distanceToSqr(centre) <= VIEW_DISTANCE * VIEW_DISTANCE;
    }

    private void syncViewers(long now, boolean refresh) {
        viewers.removeIf(viewer -> {
            if (nearby(viewer)) return false;
            if (connected(viewer) && viewer.level() == level) PacketDistributor.sendToPlayer(viewer, snapshot(now, Phase.END));
            return true;
        });
        for (ServerPlayer viewer : level.players()) {
            if (nearby(viewer) && (viewers.add(viewer) || refresh)) {
                PacketDistributor.sendToPlayer(viewer, snapshot(now, phase));
            }
        }
    }

    private void tick() {
        long now = level.getGameTime();
        if (!present(owner, level) || now < startTick || now - startTick >= FieldStormPayload.LIFETIME_TICKS) {
            finish();
            return;
        }
        if (now <= processedTick) return;
        processedTick = now;
        long age = now - startTick;
        var next = FieldStormPayload.phaseAt(age);
        boolean changed = phase != next;
        phase = next;
        // Refresh for a joining player whose first packet arrived before the client level was ready.
        syncViewers(now, changed || age % 40 == 0);
        long rainAge = age - FieldStormPayload.FORMING_TICKS;
        if (rainAge == 20 || rainAge == 80 || rainAge == 140) strike(now);
    }

    private void strike(long now) {
        int r = FieldStormPayload.RADIUS;
        var rainColumn = new AABB(centre.x - r, level.getMinBuildHeight(), centre.z - r,
                centre.x + r, level.getMaxBuildHeight(), centre.z + r);
        DamageSource magic = owner.damageSources().indirectMagic(owner, owner);
        var target = level.getEntitiesOfClass(LivingEntity.class, rainColumn, victim -> eligible(victim, magic)).stream()
                .min(Comparator.comparing((LivingEntity victim) -> !(victim instanceof Enemy))
                        .thenComparingDouble(victim -> victim.distanceToSqr(centre)).thenComparingInt(Entity::getId));
        if (target.isEmpty()) return;
        var victim = target.get();
        Vec3 point = victim.getBoundingBox().getCenter();
        if (victim.hurt(magic, DAMAGE)) {
            var flash = new FieldStormStrikePayload(id, level.dimension().location(), now, point);
            for (var viewer : viewers) if (nearby(viewer)) PacketDistributor.sendToPlayer(viewer, flash);
        }
    }

    private boolean eligible(LivingEntity victim, DamageSource magic) {
        double dx = victim.getX() - centre.x, dz = victim.getZ() - centre.z;
        if (dx * dx + dz * dz > FieldStormPayload.RADIUS * FieldStormPayload.RADIUS || victim instanceof FamilyResidentEntity
                || !ControlSpellTargets.canAffect(owner, victim) || victim.isInvulnerableTo(magic)) return false;
        var head = BlockPos.containing(victim.getEyePosition());
        var chunk = level.getChunkSource().getChunkNow(head.getX() >> 4, head.getZ() >> 4);
        return chunk != null && level.dimensionType().hasSkyLight() && level.canSeeSky(head)
                && head.getY() > chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, head.getX() & 15, head.getZ() & 15);
    }

    private void finish() {
        var storms = STORMS.get(level.getServer());
        if (storms == null || !storms.remove(owner.getUUID(), this)) return;
        if (storms.isEmpty()) STORMS.remove(level.getServer());
        var end = snapshot(Math.max(startTick, level.getGameTime()), Phase.END);
        for (var viewer : viewers) if (connected(viewer) && viewer.level() == level) PacketDistributor.sendToPlayer(viewer, end);
        viewers.clear();
    }

    @SubscribeEvent private static void tick(ServerTickEvent.Post event) {
        var storms = STORMS.get(event.getServer());
        if (storms != null) List.copyOf(storms.values()).forEach(FieldStorm::tick);
    }

    @SubscribeEvent private static void leave(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof ServerPlayer player)) return;
        var storms = STORMS.get(level.getServer());
        if (storms == null) return;
        var own = storms.get(player.getUUID());
        if (own != null && own.owner == player) own.finish();
        for (var storm : storms.values()) storm.viewers.remove(player);
    }

    @SubscribeEvent private static void unload(LevelEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var storms = STORMS.get(level.getServer());
        if (storms != null) for (var storm : List.copyOf(storms.values())) if (storm.level == level) storm.finish();
    }

    @SubscribeEvent private static void stopped(ServerStoppedEvent event) { STORMS.remove(event.getServer()); }
}
