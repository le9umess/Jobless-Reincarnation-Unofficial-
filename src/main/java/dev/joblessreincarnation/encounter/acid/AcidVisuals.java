package dev.joblessreincarnation.encounter.acid;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Small transient projections for current trackers, including late arrivals. No client controls damage. */
public final class AcidVisuals {
    private static final String FLIGHT = "shot";
    private static final String[] SLOTS = {"patch0", "patch1"};

    public record Flight(Vec3 from, Vec3 to, long born, int ticks) {}
    public record Patch(Vec3 centre, long born) {}

    private AcidVisuals() {}

    static void define(SynchedEntityData.Builder builder) {
        builder.define(AcidWolfEntity.ACID_VISUAL, new CompoundTag());
    }

    private static CompoundTag data(AcidWolfEntity wolf) {
        return wolf.getEntityData().get(AcidWolfEntity.ACID_VISUAL);
    }

    private static void publish(AcidWolfEntity wolf, CompoundTag tag) {
        wolf.getEntityData().set(AcidWolfEntity.ACID_VISUAL,tag);
    }

    private static CompoundTag point(Vec3 p, long born) {
        var tag = new CompoundTag();
        tag.putDouble("x",p.x);
        tag.putDouble("y",p.y);
        tag.putDouble("z",p.z);
        tag.putLong("t",born);
        return tag;
    }

    private static Vec3 read(CompoundTag tag) {
        return new Vec3(tag.getDouble("x"),tag.getDouble("y"),tag.getDouble("z"));
    }

    static void launch(AcidWolfEntity wolf, Vec3 from, Vec3 to, long born, int ticks) {
        var snapshot = data(wolf).copy();
        var shot = point(from,born);
        shot.put("end",point(to,born));
        shot.putInt("duration",ticks);
        snapshot.put(FLIGHT,shot);
        publish(wolf,snapshot);
    }

    static void land(AcidWolfEntity wolf) {
        if (!data(wolf).contains(FLIGHT)) return;
        var snapshot = data(wolf).copy();
        snapshot.remove(FLIGHT);
        publish(wolf,snapshot);
    }

    static void pools(AcidWolfEntity wolf, List<AcidWolfCombat.Pool> pools) {
        // Only one shot per wolf per tick, so the spawn time identifies its fixed patch.
        var tag = data(wolf);
        boolean changed = false;
        for (int i=0;i<SLOTS.length;i++) {
            var key = SLOTS[i];
            if (i >= pools.size()) changed |= tag.contains(key);
            else if (!tag.contains(key) || tag.getCompound(key).getLong("t") != pools.get(i).born()) changed = true;
        }
        if (!changed) return;
        var snapshot = tag.copy();
        for (int i=0;i<SLOTS.length;i++) {
            if (i >= pools.size()) snapshot.remove(SLOTS[i]);
            else {
                var pool = pools.get(i);
                var c = pool.centre();
                snapshot.put(SLOTS[i],point(new Vec3(c.x(),c.y(),c.z()),pool.born()));
            }
        }
        publish(wolf,snapshot);
    }

    static void rinse(AcidWolfEntity wolf, Vec3 centre) {
        if (!(wolf.level() instanceof ServerLevel server)) return;
        server.sendParticles(ParticleTypes.WHITE_SMOKE,centre.x,centre.y+.1,centre.z,
                5,.45,.08,.45,.025);
        server.playSound(null,centre.x,centre.y,centre.z,SoundEvents.FIRE_EXTINGUISH,
                SoundSource.HOSTILE,.38F,1.35F);
    }

    public static @Nullable Flight flight(AcidWolfEntity wolf) {
        var tag = data(wolf);
        if (!tag.contains(FLIGHT,Tag.TAG_COMPOUND)) return null;
        var shot = tag.getCompound(FLIGHT);
        return new Flight(read(shot),read(shot.getCompound("end")),shot.getLong("t"),shot.getInt("duration"));
    }

    public static List<Patch> patches(AcidWolfEntity wolf) {
        var tag = data(wolf);
        if (!tag.contains(SLOTS[0])) return List.of();
        var list = new ArrayList<Patch>(2);
        for (var key : SLOTS) {
            if (!tag.contains(key,Tag.TAG_COMPOUND)) continue;
            var stain = tag.getCompound(key);
            list.add(new Patch(read(stain),stain.getLong("t")));
        }
        return List.copyOf(list);
    }
}
