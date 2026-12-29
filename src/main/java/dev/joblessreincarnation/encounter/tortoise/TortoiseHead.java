package dev.joblessreincarnation.encounter.tortoise;

import dev.joblessreincarnation.encounter.tortoise.GreatTortoiseEntity.Motion;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.entity.PartEntity;

/** One permanent hit proxy. Never added to the world independently and never takes area damage. */
final class TortoiseHead extends PartEntity<GreatTortoiseEntity> {
    // Adult head bounds in block units from R1 checks/body.json. The model faces local -Z.
    private static final AABB IDLE = new AABB(-.558608, .623830, -3.618773, .558608, 1.431650, -2.591354);
    private static final AABB WALK = new AABB(-.654825, .393913, -3.606, .488774, 1.295413, -2.441668);
    private static final AABB PEEK = new AABB(-.507582, .458814, -3.047412, .616193, 1.253716, -1.894518);
    private static final AABB TUCK = new AABB(-.558608, .141030, -1.470301, .558608, 1.029497, -.407784);

    private EntityDimensions size = EntityDimensions.scalable(1, 1);
    private int mirrored;

    TortoiseHead(GreatTortoiseEntity parent) {
        super(parent);
        noPhysics = true;
    }

    // Measured forward extents for 07's PEEK animation. Until T11 the beak is behind the
    // shell lip (2.264 blocks). Use the outer scan envelope after the extension completes.
    private static AABB peek(long age) {
        if (age <= 0) return TUCK;
        if (age > 18) return PEEK.move(0, 0, -3.067 - PEEK.minZ);
        double reach = age <= 10 ? 1.470301 + (2.259 - 1.470301) * age / 10
                : 2.259 + (3.047412 - 2.259) * (age - 10) / 8;
        double t = (reach + TUCK.minZ) / (TUCK.minZ - PEEK.minZ);
        return new AABB(TUCK.minX + t * (PEEK.minX - TUCK.minX), TUCK.minY + t * (PEEK.minY - TUCK.minY),
                -reach, TUCK.maxX + t * (PEEK.maxX - TUCK.maxX), TUCK.maxY + t * (PEEK.maxY - TUCK.maxY),
                TUCK.maxZ + t * (PEEK.maxZ - TUCK.maxZ));
    }

    static AABB bounds(Vec3 feet, float yaw, float scale, Motion phase, long age) {
        AABB box = switch (phase) {
            case IDLE -> IDLE;
            case WALK -> WALK;
            case PEEK -> peek(age);
            default -> TUCK;
        };
        double angle = Math.toRadians(yaw), sin = Math.sin(angle), cos = Math.cos(angle);
        double lateral = (box.minX + box.maxX) * .5 * scale;
        double reach = -(box.minZ + box.maxZ) * .5 * scale;
        double x = feet.x - sin * reach - cos * lateral;
        double z = feet.z + cos * reach - sin * lateral;
        double rx = (Math.abs(cos) * box.getXsize() + Math.abs(sin) * box.getZsize()) * .5 * scale;
        double rz = (Math.abs(sin) * box.getXsize() + Math.abs(cos) * box.getZsize()) * .5 * scale;
        return new AABB(x - rx, feet.y + box.minY * scale, z - rz,
                x + rx, feet.y + box.maxY * scale, z + rz);
    }

    void follow() {
        var body = getParent();
        AABB box = bounds(body.position(), body.yBodyRot, body.getScale(), body.visualPhase(),
                body.level().getGameTime() - body.motionStartTick());
        float width = (float) Math.max(box.getXsize(), box.getZsize());
        float height = (float) box.getYsize();
        if (width != size.width() || height != size.height()) {
            size = EntityDimensions.scalable(width, height);
            refreshDimensions();
        }
        setPos((box.minX + box.maxX) * .5, box.minY, (box.minZ + box.maxZ) * .5);
        setBoundingBox(box);
    }

    void mirrorCooldown() { mirrored = invulnerableTime = getParent().invulnerableTime; }

    // Only lend a cooldown actively lowered on this proxy, never a stale copy after a body hit.
    boolean lowered() {
        return invulnerableTime >= 0 && invulnerableTime < mirrored && invulnerableTime < getParent().invulnerableTime;
    }

    @Override public boolean is(Entity entity) { return this == entity || getParent() == entity; }
    @Override public boolean isAlive() { return !isRemoved() && getParent() != null && getParent().isAlive(); }
    @Override public boolean isPickable() { return isAlive() && getParent().headExposed(); }
    @Override public boolean isAttackable() { return isPickable(); }
    @Override public boolean canBeHitByProjectile() { return isPickable(); }
    @Override public boolean ignoreExplosion(Explosion explosion) { return true; }
    @Override public void thunderHit(ServerLevel world, LightningBolt lightning) {}

    @Override public boolean hurt(DamageSource source, float damage) {
        return isPickable() && !isInvulnerableTo(source) && getParent().hitHead(this, source, damage);
    }

    @Override public EntityDimensions getDimensions(Pose pose) { return size != null ? size : super.getDimensions(pose); }
    @Override public boolean shouldBeSaved() { return false; }
    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {}
    @Override protected void readAdditionalSaveData(CompoundTag tag) {}
    @Override protected void addAdditionalSaveData(CompoundTag tag) {}
}
