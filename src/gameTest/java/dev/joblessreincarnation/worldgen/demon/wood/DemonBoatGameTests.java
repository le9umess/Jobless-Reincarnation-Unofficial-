package dev.joblessreincarnation.worldgen.demon.wood;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonBoatGameTests {
    private DemonBoatGameTests() {}

    @GameTest(template = "empty", batch = "demonWood")
    public static void stonebarkBoatPlacesMountsSavesAndDropsItsOwnItem(GameTestHelper h) {
        checkBoat(h, DemonWood.STONEBARK);
    }

    @GameTest(template = "empty", batch = "demonWood")
    public static void windbentBoatPlacesMountsSavesAndDropsItsOwnItem(GameTestHelper h) {
        checkBoat(h, DemonWood.WINDBENT);
    }

    @GameTest(template = "empty", batch = "demonWood")
    public static void bothDemonBoatsAreLaunchedByVanillaDispensers(GameTestHelper h) {
        BlockPos stonebark = new BlockPos(2, 1, 2);
        BlockPos windbent = new BlockPos(2, 1, 8);
        loadDispenser(h, stonebark, DemonWood.STONEBARK);
        loadDispenser(h, windbent, DemonWood.WINDBENT);
        h.runAfterDelay(6, () -> {
            checkDispenser(h, stonebark, DemonWood.STONEBARK);
            checkDispenser(h, windbent, DemonWood.WINDBENT);
            h.succeed();
        });
    }

    private static void checkBoat(GameTestHelper h, DemonWood.Family wood) {
        BlockPos water = new BlockPos(4, 1, 4);
        fillBasin(h, water);
        BlockPos absolute = h.absolutePos(water);
        Vec3 centre = Vec3.atBottomCenterOf(absolute);
        var level = h.getLevel();
        try (var player = new DemonWoodTestPlayer(level)) {
            player.moveTo(centre.x, centre.y + 2.2, centre.z, 0.0F, 90.0F);
            var item = new ItemStack(wood.boat().get());
            player.setItemInHand(InteractionHand.MAIN_HAND, item);
            var action = item.use(level, player, InteractionHand.MAIN_HAND);
            h.assertTrue(action.getResult().consumesAction() && item.isEmpty(), "The regular boat item places and consumes one boat");

            Boat boat = onlyBoat(h, water);
            Boat.Type kind = wood.boatType().get();
            String savedName = JoblessReincarnation.MOD_ID + ":" + wood.name();
            h.assertTrue(boat.getVariant() == kind && Boat.Type.byId(kind.ordinal()) == kind
                    && Boat.Type.byName(savedName) == kind, "Variant identity survives the normal name and network ID lookup");
            h.assertTrue(boat.getVariant().getPlanks() == DemonBlocks.get(wood.name() + "_planks")
                    && boat.getVariant().getSticks() == Items.STICK, "Fall breakage uses the matching planks and ordinary sticks");
            h.assertTrue(boat.getPickResult().is(wood.boat().get()), "Picking this boat returns its own item");
            h.assertTrue(boat.interact(player, InteractionHand.MAIN_HAND).consumesAction() && player.getVehicle() == boat,
                    "Normal interaction boards the boat");
            player.stopRiding();

            CompoundTag tag = new CompoundTag();
            h.assertTrue(boat.save(tag) && tag.getString("id").equals("minecraft:boat") && tag.getString("Type").equals(savedName),
                    "Vanilla boat NBT stores the namespaced wood variant");
            boat.discard();
            Entity loaded = EntityType.loadEntityRecursive(tag, level, Function.identity());
            if (!(loaded instanceof Boat restored)) {
                h.fail("Saved boat should reload through the vanilla entity factory");
                return;
            }
            h.assertTrue(restored.getVariant() == kind && restored.getPickResult().is(wood.boat().get()),
                    "Reloaded boat retains its variant");
            h.assertTrue(level.addFreshEntity(restored), "Reloaded boat enters the level once");
            h.assertTrue(restored.hurt(player.damageSources().playerAttack(player), 5.0F) && restored.isRemoved(),
                    "A normal survival hit dismantles the boat");
            h.assertItemEntityCountIs(wood.boat().get(), water, 2.0, 1);
            h.assertItemEntityNotPresent(Items.OAK_BOAT, water, 2.0);
            h.assertTrue(Boat.Type.byName("oak") == Boat.Type.OAK, "Vanilla oak still resolves to oak");
        }
        h.succeed();
    }

    private static void fillBasin(GameTestHelper h, BlockPos water) {
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                BlockPos pos = water.offset(x, 0, z);
                h.setBlock(pos.below(), Blocks.STONE);
                boolean edge = Math.abs(x) == 2 || Math.abs(z) == 2;
                h.setBlock(pos, edge ? Blocks.STONE : Blocks.WATER);
            }
        }
    }

    private static void loadDispenser(GameTestHelper h, BlockPos pos, DemonWood.Family wood) {
        fillBasin(h, pos.east(2));
        h.setBlock(pos, Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.EAST));
        var dispenser = (DispenserBlockEntity) h.getBlockEntity(pos);
        dispenser.setItem(0, new ItemStack(wood.boat().get()));
        h.setBlock(pos.west(), Blocks.REDSTONE_BLOCK);
    }

    private static void checkDispenser(GameTestHelper h, BlockPos pos, DemonWood.Family wood) {
        Boat boat = onlyBoat(h, pos.east());
        h.assertTrue(boat.getVariant() == wood.boatType().get(), "The dispenser launches the matching wood variant");
        h.assertTrue(((DispenserBlockEntity) h.getBlockEntity(pos)).getItem(0).isEmpty(), "The dispenser consumes one boat");
        h.assertItemEntityNotPresent(wood.boat().get(), pos.east(), 2.0);
    }

    private static Boat onlyBoat(GameTestHelper h, BlockPos pos) {
        var boats = h.getLevel().getEntities(EntityType.BOAT, new AABB(h.absolutePos(pos)).inflate(2.0), Entity::isAlive);
        if (boats.size() != 1) {
            throw new AssertionError("Expected exactly one boat near " + pos + ", got " + boats.size());
        }
        return boats.getFirst();
    }
}
