package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModContent;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** Re-created in the existing north wing, never written into a structure or summoned on world creation. */
public final class BoreasHost extends PathfinderMob {
    public BoreasHost(EntityType<? extends BoreasHost> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        setCanPickUpLoot(false);
        setInvulnerable(true);
        xpReward = 0;
    }

    @Override protected void registerGoals() {
        goalSelector.addGoal(3, new LookAtPlayerGoal(this, Player.class, 6));
    }

    public boolean philip() { return getType() == ModContent.PHILIP_BOREAS.get(); }

    static UUID id(ServerLevel w, boolean philip) {
        return UUID.nameUUIDFromBytes(("jobless_reincarnation:estate/" + w.getSeed()
                + (philip ? "/philip" : "/sauros")).getBytes(StandardCharsets.UTF_8));
    }

    static @Nullable BoreasHost find(ServerLevel w, boolean philip) {
        if (VoyageEstate.departed(w)) return null;
        return w.getEntity(id(w, philip)) instanceof BoreasHost host && host.isAlive()
                && host.philip() == philip ? host : null;
    }

    private static BlockPos mark(BlockPos city, SceneSite site, boolean philip) {
        if (site == SceneSite.COURTYARD) return city.offset(philip ? 61 : 71, 4, 43);
        return city.offset(philip ? 75 : 83, 4, 34);
    }

    static boolean meet(ServerLevel w, BlockPos city, SceneSite site) {
        if (VoyageEstate.departed(w)) return false;
        if (site != SceneSite.COURTYARD && site != SceneSite.HALL) return false;
        var first = find(w, true);
        var second = find(w, false);
        if (first == null) first = ModContent.PHILIP_BOREAS.get().create(w);
        if (second == null) second = ModContent.SAUROS_BOREAS.get().create(w);
        if (first == null || second == null) return false;
        var a = SceneSite.safeSpot(w, first, mark(city, site, true), 2);
        var b = SceneSite.safeSpot(w, second, mark(city, site, false), 2);
        if (a == null || b == null || a.equals(b)) return false;
        // Validate both positions before moving either resident. A canceled second join must not
        // leave a newly introduced guest in a world which has no family introduction yet.
        boolean newPhilip = !first.isAddedToLevel();
        if (!enter(w, first, a)) return false;
        if (enter(w, second, b)) return true;
        if (newPhilip) first.discard();
        return false;
    }

    private static boolean enter(ServerLevel w, BoreasHost host, BlockPos slot) {
        var prior = find(w, host.philip());
        if (!SceneSite.clear(w, host, slot)) return false;
        if (prior == null) host.setUUID(id(w, host.philip()));
        SceneSite.place(host, slot);
        host.setYRot(host.philip() ? -90 : 90);
        host.setYHeadRot(host.getYRot());
        host.setYBodyRot(host.getYRot());
        return prior == host || w.addFreshEntity(host);
    }

    static void rest(ServerLevel w, BlockPos city) {
        if (VoyageEstate.departed(w) || !w.isPositionEntityTicking(city.offset(78, 4, 32))) return;
        BoreasHost first = find(w, true);
        BoreasHost second = find(w, false);
        if (first != null && second != null && first.blockPosition().closerThan(mark(city, SceneSite.HALL, true), 4)
                && second.blockPosition().closerThan(mark(city, SceneSite.HALL, false), 4)) return;
        meet(w, city, SceneSite.HALL);
    }

    void greet(ServerPlayer player) {
        if (!NpcDialogues.validSpeaker(player, this) || find(player.serverLevel(), philip()) != this
                || RoaStory.world(player.serverLevel()) == null || NpcDialogues.reading(player)) return;
        if (RoaEvent.reserved(player.serverLevel())) {
            NpcDialogues.say(player, this, RoaEvent.msg("banquet.busy"));
            return;
        }
        var key = (philip() ? "philip." : "sauros.") + (RoaStory.read(player).lessonStarted() ? "idle_1" : "idle_2");
        NpcDialogues.say(player, this, Component.translatable("dialogue.jobless_reincarnation." + key));
    }

    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override public boolean canBeSeenAsEnemy() { return false; }
    @Override public boolean canBeLeashed() { return false; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override public boolean canChangeDimensions(Level from, Level to) { return false; }
    @Override public boolean startRiding(Entity vehicle, boolean force) { return false; }
    @Override public boolean isInvulnerableTo(DamageSource source) {
        return !(source.is(DamageTypes.GENERIC_KILL) || source.is(DamageTypes.FELL_OUT_OF_WORLD))
                || super.isInvulnerableTo(source);
    }
    @Override protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {}
}
