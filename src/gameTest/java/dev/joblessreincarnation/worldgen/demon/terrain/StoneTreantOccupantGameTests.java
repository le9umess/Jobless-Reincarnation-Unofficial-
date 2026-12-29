package dev.joblessreincarnation.worldgen.demon.terrain;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StoneTreantOccupantGameTests {
    private static final String BATCH = "stoneTreantOccupants02";

    private static void check(GameTestHelper h, BlockPos feet, @Nullable Entity actor,
                              Entity other, Vec3 at, boolean overlaps, boolean clear) {
        var level = h.getLevel();
        var body = AABB.ofSize(feet.getBottomCenter().add(0, 1.5, 0), 2, 3, 2);
        try {
            other.setPos(at);
            h.assertTrue(level.addFreshEntity(other), "Admit the temporary " + other.getType());
            h.assertTrue(level.getEntity(other.getUUID()) == other && other.getBoundingBox().intersects(body) == overlaps,
                    "Check actual dimensions before testing " + other.getType());
            h.assertTrue(StoneTreantHabitat.clearOccupants(level, feet, actor) == clear,
                    "At " + at + " expected clear=" + clear + " for " + other.getType());
        } finally {
            other.discard();
        }
        h.assertTrue(StoneTreantHabitat.clearOccupants(level, feet, actor), "Removing this occupant opens the site now");
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void occupiedVolumeIncludesTheOuterAndUpperUnfoldingMargins(GameTestHelper h) {
        var level = h.getLevel();
        var feet = h.absolutePos(new BlockPos(8, 1, 8));
        var at = feet.getBottomCenter();
        h.assertTrue(StoneTreantHabitat.clearOccupants(level, feet, null), "Start with an empty volume");

        // A closed shulker occupies one cubic block. Its centre need not be inside the envelope.
        var cube = new Shulker(EntityType.SHULKER, level);
        h.assertTrue(cube.getBbWidth() == 1 && cube.getBbHeight() == 1, "Use a real one-block obstacle");
        check(h, feet, null, cube, at.add(1, 2, 0), true, false);
        check(h, feet, null, new EndCrystal(EntityType.END_CRYSTAL, level), at, true, false);
        // A living body inside the 3.0 reserve but entirely above the nominal 2.65 height.
        check(h, feet, null, new Pig(EntityType.PIG, level), at.add(0, 2.875, 0), true, false);
        check(h, feet, null, new Pig(EntityType.PIG, level), at.add(0, 3, 0), false, true);
        check(h, feet, null, new Minecart(EntityType.MINECART, level), at, true, false);

        // The boat is 1.375 wide. First touch the side exactly, then overlap by 1/16 block.
        check(h, feet, null, new Boat(EntityType.BOAT, level), at.add(0, 0, 1.6875), false, true);
        check(h, feet, null, new Boat(EntityType.BOAT, level), at.add(0, 0, 1.625), true, false);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void selfSpectatorItemsAndProjectilesDoNotPreventUnfolding(GameTestHelper h) {
        var level = h.getLevel();
        var feet = h.absolutePos(new BlockPos(8, 1, 8));
        var at = feet.getBottomCenter();
        var actor = new Pig(EntityType.PIG, level);
        var viewer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "TreantObserver")) {
            @Override public boolean isSpectator() { return true; }
        };
        try {
            actor.setPos(at);
            h.assertTrue(level.addFreshEntity(actor), "Actor entered the real entity index");
            h.assertTrue(!StoneTreantHabitat.clearOccupants(level, feet, null)
                    && StoneTreantHabitat.clearOccupants(level, feet, actor), "Exclude only the supplied actor");
            viewer.setPos(at);
            level.addNewPlayer(viewer);
            var body = AABB.ofSize(at.add(0, 1.5, 0), 2, 3, 2);
            h.assertTrue(viewer.isSpectator() && level.getEntities(actor, body, e -> e == viewer).contains(viewer)
                    && StoneTreantHabitat.clearOccupants(level, feet, actor), "An overlapping spectator is harmless");
            check(h, feet, actor, new ItemEntity(level, at.x, at.y, at.z, new ItemStack(Items.FLINT)), at, true, true);
            check(h, feet, actor, new Snowball(EntityType.SNOWBALL, level), at.add(0, 1, 0), true, true);
            check(h, feet, actor, new Pig(EntityType.PIG, level), at, true, false);
        } finally {
            try {
                if (level.getEntity(viewer.getUUID()) == viewer)
                    level.removePlayerImmediately(viewer, Entity.RemovalReason.DISCARDED);
            } finally {
                actor.discard();
            }
        }
        h.assertTrue(level.getEntity(viewer.getUUID()) == null && level.getEntity(actor.getUUID()) == null
                && StoneTreantHabitat.clearOccupants(level, feet, null), "No leftover viewer or actor in this tick");
        h.succeed();
    }

    private StoneTreantOccupantGameTests() {}
}
