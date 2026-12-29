package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.encounter.StoneTreantSpawns;
import dev.joblessreincarnation.encounter.coyote.DenRound.Phase;
import dev.joblessreincarnation.encounter.coyote.DenRound.PlayerState;
import dev.joblessreincarnation.encounter.coyote.DenRound.WolfState;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.reward.DenGround;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.EventHooks;
import org.jetbrains.annotations.Nullable;

/** One disposable pack. Only a confirmed win is persistent. None of these entities owns loot. */
final class DenBout implements CoyoteHunt.Site, AutoCloseable {
    interface Arena {
        BlockPos centre();
        boolean authentic();
        boolean permits(BlockPos feet);
        @Nullable BlockPos pad(int slot, PaxCoyoteEntity actor);
    }

    static Arena at(ServerLevel level, DenGround den) {
        return new Arena() {
            public BlockPos centre() { return den.centre(); }
            public boolean authentic() { return den.authentic(level); }
            public boolean permits(BlockPos feet) { return den.safe(level,feet); }
            public BlockPos pad(int slot, PaxCoyoteEntity actor) { return den.pad(level,slot,actor); }
        };
    }

    private final ServerLevel level;
    private final Arena arena;
    private final DenRound round;
    private final List<PaxCoyoteEntity> members = new ArrayList<>();
    private final Map<UUID,Vec3> progress = new HashMap<>();
    private final Map<UUID,Long> lastMoved = new HashMap<>();
    private CoyoteGroups.Group roster;
    private long last = -1, sampled = -1, verified = -1;
    private Set<UUID> reachable = Set.of(), observedFighters = Set.of();
    private boolean closed;

    DenBout(ServerLevel level, Arena arena, DenRound round) {
        this.level = level;
        this.arena = arena;
        this.round = round;
    }

    BlockPos centre() { return arena.centre(); }
    List<PaxCoyoteEntity> wolves() { return List.copyOf(members); }
    CoyoteGroups.Group group() { return roster; }
    @Override public boolean wild() { return false; }
    @Override public boolean safe(ServerLevel w, BlockPos feet) {
        return w == level && !closed && arena.permits(feet);
    }

    static PlayerState state(ServerLevel level,BlockPos centre,@Nullable ServerPlayer player) {
        if (player == null || player.level() != level || player.isFakePlayer() || player.isSpectator()
                || player.isCreative() || player.isChangingDimension() || player.connection == null
                || player.connection.player != player || player.hasDisconnected()
                || !player.connection.isAcceptingMessages()
                || level.getServer().getPlayerList().getPlayer(player.getUUID()) != player)
            return PlayerState.UNAVAILABLE;
        // A dead participant can wait online while teammates finish, even before selecting Respawn.
        if (!player.isAlive()) return PlayerState.DEAD;
        if (player.isRemoved() || level.getEntity(player.getUUID()) != player) return PlayerState.UNAVAILABLE;
        return DenReach.inside(centre,player.position()) ? PlayerState.INSIDE : PlayerState.OUTSIDE;
    }

    private long clock() { return Math.max(last,level.getGameTime()); }

    @Override public boolean participant(ServerPlayer p) {
        return !closed && StoneTreantSpawns.traveler(p)
                && round.canFight(p.getUUID(),clock(),state(level,arena.centre(),p));
    }

    boolean live(PaxCoyoteEntity wolf) {
        return !closed && wolf.level()==level && !wolf.isRemoved() && wolf.watch()==this
                && round.liveWolf(wolf.getUUID()) && members.contains(wolf)
                && level.getEntity(wolf.getUUID())==wolf;
    }

    boolean allows(PaxCoyoteEntity wolf,@Nullable Entity source) {
        return source instanceof ServerPlayer p && live(wolf) && participant(p)
                && DenReach.inside(arena.centre(),wolf.position());
    }

    boolean mayHurt(PaxCoyoteEntity wolf, DamageSource source) {
        if (!live(wolf)) return false;
        var attacker = source.getEntity();
        var direct = source.getDirectEntity();
        if (direct instanceof Projectile shot) {
            var owner = shot.getOwner();
            if (owner == null || owner != attacker) return false;
            if (owner instanceof Player) return allows(wolf,owner);
        }
        if (direct instanceof Player && direct != attacker) return false;
        if (direct instanceof net.minecraft.world.entity.item.PrimedTnt tnt && tnt.getOwner() instanceof Player owner)
            return attacker == owner && allows(wolf,owner);
        if (attacker instanceof Player) return allows(wolf,attacker);
        if (attacker instanceof OwnableEntity pet && pet.getOwnerUUID()!=null)
            return allows(wolf,pet.getOwner());
        return true; // Fall damage, fire and other environmental losses count toward clearing.
    }

    void credit(PaxCoyoteEntity wolf,@Nullable Entity source) {
        if (allows(wolf,source))
            round.credit(source.getUUID(),wolf.getUUID(),clock(),PlayerState.INSIDE);
    }

    void died(PaxCoyoteEntity wolf,DamageSource source) {
        if (!live(wolf)) return;
        credit(wolf,source.getEntity());
        if (round.wolfDied(wolf.getUUID()) && roster.brain().died(wolf.getUUID())) {
            roster.hunt().changed(level,roster);
            sampled = -1;
        }
    }

    private boolean start(long now) {
        // Pick an actual clear pad for the larger founder, then assign the smaller members.
        // A one-block slope next to guard_1 need not make the whole site unusable.
        var used = new HashSet<BlockPos>();
        var pads = new ArrayList<BlockPos>();
        for (int rank=0;rank<round.wolfCount();rank++) {
            var wolf = ModContent.PAX_COYOTE.get().create(level);
            if (wolf == null) return false;
            members.add(wolf);
            wolf.sizeGuard(rank==0);
            var pad = free(wolf,used);
            if (pad == null) return false;
            used.add(pad);
            pads.add(pad);
            wolf.moveTo(pad.getBottomCenter(),CoyoteHunt.bearing(pad.getBottomCenter(),arena.centre().getBottomCenter()),0);
            EventHooks.finalizeMobSpawn(wolf,level,level.getCurrentDifficultyAt(pad),MobSpawnType.EVENT,null);
            if (wolf.isSpawnCancelled() || wolf.getSpawnType()!=MobSpawnType.EVENT || !wolf.isAlive()) return false;
        }
        var ids = members.stream().map(Entity::getUUID).toList();
        if (new HashSet<>(ids).size()!=ids.size()) return false;
        roster = new CoyoteGroups.Group(arena.centre(),ids,CoyotePack.guards(ids),new CoyoteHunt(this));
        for (int rank=0;rank<members.size();rank++) members.get(rank).guard(this,roster,rank);
        for (var wolf : members) {
            if (!level.addFreshEntity(wolf) || level.getEntity(wolf.getUUID()) != wolf) return false;
            progress.put(wolf.getUUID(),wolf.position());
            lastMoved.put(wolf.getUUID(),now);
        }
        for (int rank=0;rank<members.size();rank++) {
            var wolf = members.get(rank);
            if (level.getEntity(ids.get(rank)) != wolf || !wolf.isAlive()
                    || !wolf.position().equals(pads.get(rank).getBottomCenter())
                    || !safe(level,wolf.blockPosition()) || !level.noCollision(wolf,wolf.getBoundingBox())) return false;
        }
        return arena.authentic() && round.start(ids);
    }

    private @Nullable BlockPos free(PaxCoyoteEntity wolf,Set<BlockPos> used) {
        for (int n=0;n<6;n++) {
            var pad = arena.pad(n,wolf);
            if (pad != null && !used.contains(pad)) return pad;
        }
        return null;
    }

    private void bringBack(PaxCoyoteEntity wolf,long now) {
        var pos = free(wolf,Set.of());
        if (pos == null) return;
        roster.hunt().interrupt(roster,wolf);
        wolf.setTarget(null);
        wolf.setDeltaMovement(Vec3.ZERO);
        wolf.fallDistance = 0;
        wolf.teleportTo(pos.getX()+.5,pos.getY(),pos.getZ()+.5);
        progress.put(wolf.getUUID(),wolf.position());
        lastMoved.put(wolf.getUUID(),now);
        sampled = -1;
    }

    DenRound.Actions step(long now) {
        if (closed) throw new IllegalStateException("Closed den encounter");
        if (now > last) last = now;
        if (level.getDifficulty()==Difficulty.PEACEFUL || (verified < 0 || now - verified >= 20) && !arena.authentic())
            round.abort();
        if (verified<0 || now-verified>=20) verified=now;
        var states = new HashMap<UUID,PlayerState>();
        var fighters = new ArrayList<ServerPlayer>();
        for (UUID id : round.participants()) {
            var player = level.getServer().getPlayerList().getPlayer(id);
            var state = state(level,arena.centre(),player);
            states.put(id,state);
            if (state==PlayerState.INSIDE && participant(player)) fighters.add(player);
        }
        var observed = new HashMap<UUID,WolfState>();
        boolean inContact=false;
        if (round.phase()==Phase.FIGHTING) {
            var current = members.stream().filter(this::live).filter(Entity::isAlive).toList();
            Set<UUID> ids = new HashSet<>();
            for (var player : fighters) ids.add(player.getUUID());
            if (sampled<0 || now-sampled>=10 || !ids.equals(observedFighters)) {
                reachable = DenReach.reachable(level,arena.centre(),current,fighters);
                observedFighters = ids;
                sampled = now;
            }
            for (var wolf : current) {
                var id=wolf.getUUID();
                boolean present = safe(level,wolf.blockPosition()) && DenReach.inside(arena.centre(),wolf.position());
                boolean close = false;
                if (present && reachable.contains(id)) {
                    for (var p : fighters) {
                        if (wolf.distanceToSqr(p)<=4*4 && wolf.hasLineOfSight(p)) { close=true; break; }
                    }
                }
                var before = progress.get(id);
                if (close || before==null || before.distanceToSqr(wolf.position()) > .25) {
                    progress.put(id,wolf.position());
                    lastMoved.put(id,now);
                }
                boolean moving = now-lastMoved.getOrDefault(id,now)<40;
                boolean connected = present && reachable.contains(id);
                if (connected && (close || moving)) inContact=true;
                observed.put(id,present && (close || moving && connected) ? WolfState.CLEAR : WolfState.STRANDED);
            }
        }
        var actions=round.tick(now,states,observed,inContact);
        if (round.phase()==Phase.READY) {
            boolean success = false;
            try { success = start(now); }
            finally { if (!success) { round.abort(); removeMembers(); } }
        }
        for (UUID id : actions.returnWolves()) {
            if (level.getEntity(id) instanceof PaxCoyoteEntity wolf && live(wolf)) bringBack(wolf,now);
        }
        return actions;
    }

    private void removeMembers() {
        for (var wolf : members) if (!wolf.isRemoved()) wolf.discard();
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        round.abort();
        removeMembers();
    }
}
