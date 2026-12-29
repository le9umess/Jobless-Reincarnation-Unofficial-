package dev.joblessreincarnation.worldgen.demon.boundary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonBoundaryGameTests {
    @GameTest(template = "empty", batch = "demonBoundary")
    public static void aRiptideSweepCannotSkipAnIslandBetweenLegalEndpoints(GameTestHelper test) {
        var atlas = new DemonAtlas(42);
        var island = atlas.main();
        AABB from = new AABB(-0.3, 63, -0.3, 0.3, 64.8, 0.3).move(island.x() - island.gate() - 4, 0, island.z());
        AABB to = from.move(2 * (island.gate() + 4), 0, 0);
        test.assertFalse(intersects(atlas, from), "The origin is outside the mist");
        test.assertFalse(intersects(atlas, to), "A teleport may use this destination");
        test.assertTrue(sweeps(atlas, from, to), "Continuous travel must cross the island");
        test.succeed();
    }

    @GameTest(template = "empty", batch = "demonBoundary")
    public static void aWindImpulseKeepsItsLegalVerticalAndSidewaysParts(GameTestHelper test) {
        var atlas = new DemonAtlas(42);
        var island = atlas.main();
        AABB from = new AABB(-0.3, 63, -0.3, 0.3, 64.8, 0.3).move(island.x() - island.gate() - 1, 0, island.z());
        Vec3 impulse = new Vec3(2, 0.75, 0.5);
        Vec3 allowed = DemonBoundary.alongBoundary(impulse, delta -> !sweeps(atlas, from, from.move(delta)));
        test.assertValueEqual(allowed, new Vec3(0, 0.75, 0.5), "Keep sideways and vertical motion");
        test.succeed();
    }

    @GameTest(template = "empty", batch = "demonBoundary")
    public static void aTurningMinecartIncludesTheOutsideCornerOfItsRider(GameTestHelper test) {
        var cart = EntityType.MINECART.create(test.getLevel());
        if (cart == null) throw new IllegalStateException("Could not create a minecart");
        cart.setPos(0, 0, 0);
        AABB rider = new AABB(0.5, 0.2, 1.1, 1.1, 2.0, 1.7);
        AABB turning = DemonBoundary.turningEnvelope(cart, rider);
        double reach = Math.hypot(1.1, 1.7);
        test.assertValueEqual(turning.maxX, reach, "The furthest seat corner can rotate into the X axis");
        test.assertValueEqual(turning.minZ, -reach, "A turn may sweep the corner to either side");
        test.succeed();
    }

    private static boolean intersects(DemonAtlas atlas, AABB box) {
        return atlas.intersects(box.minX, box.minZ, box.maxX, box.maxZ);
    }

    private static boolean sweeps(DemonAtlas atlas, AABB from, AABB to) {
        return atlas.swept(from.minX, from.minZ, from.maxX, from.maxZ, to.minX, to.minZ, to.maxX, to.maxZ);
    }
}
