package dev.joblessreincarnation.magic;

import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.encounter.coyote.DenBattles;
import dev.joblessreincarnation.encounter.coyote.PaxCoyoteEntity;
import dev.joblessreincarnation.npc.FamilyResidentEntity;
import dev.joblessreincarnation.npc.RoxyTutorEntity;
import dev.joblessreincarnation.npc.SylphietteEntity;
import dev.joblessreincarnation.roa.MigurdActor;
import dev.joblessreincarnation.roa.RikarisuGuard;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Shared checks for control effects, direct projectile hits and splash damage. */
final class ControlSpellTargets {
    static boolean permitted(@Nullable Entity source, LivingEntity target) {
        // Keep physical impacts, but reject effects even when a spell acts without dealing damage.
        if (target instanceof RikarisuGuard || target instanceof MigurdActor) return false;
        // Ask the live encounter, not a projectile UUID, stale field position or a cached team.
        return !(target instanceof PaxCoyoteEntity) || target.level().isClientSide
                || DenBattles.mayAffect(source, target);
    }

    static double speed(LivingEntity target) {
        if (!(target instanceof PaxCoyoteEntity)) return 0;
        var speed = target.getAttribute(Attributes.MOVEMENT_SPEED);
        return speed == null ? 0 : speed.getValue();
    }

    static boolean reduced(double before, double after) {
        return Double.isFinite(before) && after >= 0 && after < before;
    }

    static boolean displaced(Vec3 before, Vec3 after) {
        double impulse = after.subtract(before).lengthSqr();
        return Double.isFinite(impulse) && impulse > 0;
    }

    static void slowed(@Nullable Entity owner, LivingEntity target, double before) {
        if (before > 0 && reduced(before, speed(target))) credit(owner, target);
    }

    static void pushed(Entity owner, LivingEntity target, Vec3 before) {
        if (target instanceof PaxCoyoteEntity && displaced(before, target.getDeltaMovement())) credit(owner, target);
    }

    private static void credit(@Nullable Entity owner, LivingEntity target) {
        if (owner instanceof ServerPlayer player && target instanceof PaxCoyoteEntity && player.isAlive()
                && !player.isRemoved() && !player.isSpectator() && !player.isFakePlayer()
                && target.isAlive() && !target.isRemoved() && player.level() == target.level()
                && player.serverLevel().getEntity(target.getUUID()) == target
                && player.serverLevel().getEntity(player.getUUID()) == player
                && DenBattles.mayAffect(player, target)) DenBattles.controlled(player, target);
    }

    static boolean canAffect(ServerPlayer caster, LivingEntity target) {
        if (caster == target || caster.level() != target.level() || !caster.isAlive() || caster.isRemoved()
                || caster.isSpectator() || !target.isAlive() || target.isRemoved() || target.isSpectator()
                || target instanceof ArmorStand || !PaulDuel.mayAffect(caster, target) || !permitted(caster, target)) return false;

        if (target instanceof FamilyResidentEntity resident)
            return PaulDuel.spellTarget(caster, resident);
        if (target instanceof RoxyTutorEntity || target instanceof SylphietteEntity
                || target instanceof dev.joblessreincarnation.npc.CaravaggioEntity
                || target instanceof dev.joblessreincarnation.roa.RoaActor
                || target instanceof dev.joblessreincarnation.roa.RuijerdActor) return false;
        if (target instanceof Player player)
            return !player.getAbilities().invulnerable && !player.isInvulnerable()
                    && PaulDuel.forPlayer(player) == null && caster.serverLevel().getServer().isPvpAllowed()
                    && caster.canHarmPlayer(player);

        if (target instanceof OwnableEntity pet && pet.getOwnerUUID() != null)
            return canAffectPet(caster, pet, pet.getOwnerUUID());

        var team = caster.getTeam();
        return team == null || team.isAllowFriendlyFire() || !team.isAlliedTo(target.getTeam());
    }

    private static boolean canAffectPet(ServerPlayer caster, OwnableEntity pet, UUID ownerId) {
        var server = caster.serverLevel().getServer();
        if (ownerId.equals(caster.getUUID()) || !server.isPvpAllowed()) return false;
        var casterTeam = caster.getTeam();
        if (casterTeam == null || casterTeam.isAllowFriendlyFire()) return true;

        var owner = pet.getOwner();
        if (owner == null) owner = server.getPlayerList().getPlayer(ownerId);
        if (owner != null) return !casterTeam.isAlliedTo(owner.getTeam());

        // Teams store player names. For an offline owner use the local UUID cache;
        // if the name is unknown, preserve friendly-fire protection.
        var profiles = server.getProfileCache();
        return profiles != null && profiles.get(ownerId)
                .map(profile -> !casterTeam.isAlliedTo(server.getScoreboard().getPlayersTeam(profile.getName())))
                .orElse(false);
    }

    private ControlSpellTargets() {}
}
