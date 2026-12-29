package dev.joblessreincarnation.magic;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.block.CampHearthEntity;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SpellFlamesGameTests {
    private static final String BATCH = "spellFlames01";
    private static final BlockPos CELL = new BlockPos(5, 2, 5);

    @GameTest(template = "empty",batch = BATCH)
    public static void waterStillRingsTheBell(GameTestHelper h) throws Exception {
        withPlayer(h, p -> {
            h.setBlock(CELL.below(),Blocks.STONE);
            h.setBlock(CELL,Blocks.BELL.defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH)
                    .setValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.FLOOR));
            var bell = (net.minecraft.world.level.block.entity.BellBlockEntity)
                    h.getLevel().getBlockEntity(h.absolutePos(CELL));
            h.assertTrue(bell!=null && !bell.shaking, "Expected a quiet bell");
            var bolt = water(h,p,new Vec3(5.5,2.45,3.1),new Vec3(0,0,3),0);
            bolt.tick();
            h.assertTrue(bolt.isRemoved() && bell.shaking && bell.clickDirection == Direction.NORTH,
                    "A horizontal water impact must ring the dry bell");
        });
    }
    private static final List<Block> LIGHTS = List.of(Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE, Blocks.CANDLE,
            Blocks.RED_CANDLE, Blocks.CANDLE_CAKE, Blocks.BLUE_CANDLE_CAKE);

    private static Block hearth() { return DemonBlocks.get("camp_stone_hearth"); }
    private static BlockState flame(Block block, boolean lit) {
        return block.defaultBlockState().setValue(BlockStateProperties.LIT, lit);
    }

    private static void place(GameTestHelper h, BlockPos cell, BlockState state) {
        h.setBlock(cell.below(), state.is(Blocks.SOUL_FIRE) ? Blocks.SOUL_SOIL : Blocks.NETHERRACK);
        h.setBlock(cell, state);
        h.assertTrue(h.getBlockState(cell).is(state.getBlock()), "Fixture lost " + state);
    }

    private static void withPlayer(GameTestHelper h, Consumer<ServerPlayer> action) throws Exception {
        try (var party = new StoneTreantParty(h)) {
            action.accept(party.add(h.absolutePos(new BlockPos(1, 2, 1)).getBottomCenter()));
        }
        h.succeed();
    }

    private static FireBallProjectile shoot(GameTestHelper h, ServerPlayer player, Vec3 from, Vec3 velocity) {
        var shot = new FireBallProjectile(h.getLevel(), player);
        shot.setPos(h.absoluteVec(from));
        shot.setDeltaMovement(velocity);
        h.assertTrue(h.getLevel().addFreshEntity(shot), "Index the fire spell");
        shot.tick();
        h.assertTrue(shot.isRemoved(), "Fire did not resolve in the collision lane");
        return shot;
    }

    private static void fire(GameTestHelper h, ServerPlayer player) {
        shoot(h, player, new Vec3(5.5, 2.20, 3.2), new Vec3(0, 0, 3));
    }

    private static WaterBolt water(GameTestHelper h, ServerPlayer player, Vec3 from, Vec3 velocity, int stage) {
        var bolt = new WaterBolt(h.getLevel(), player);
        bolt.setPos(h.absoluteVec(from));
        bolt.setDeltaMovement(velocity);
        bolt.setFormStage(stage);
        h.assertTrue(h.getLevel().addFreshEntity(bolt), "Index the water spell");
        return bolt;
    }

    private static void drench(GameTestHelper h, ServerPlayer player, int stage) {
        var bolt = water(h, player, new Vec3(5.5, 2.20, 3.2), new Vec3(0, 0, 3), stage);
        bolt.tick();
        h.assertTrue(bolt.isRemoved(), "Expected a real impact");
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void bothSpellsAffectOnlyTheLitPropertyOfVanillaLights(GameTestHelper h) throws Exception {
        withPlayer(h, p -> {
            var mana = p.getData(ModAttachments.MANA).mana();
            var xp = p.totalExperience;
            int practice = SpellCatalog.FIRE_BALL.practiceCount(p) + SpellCatalog.WATER_BOLT.practiceCount(p);
            int hits = p.getData(ModAttachments.TRAINING).targetHits();
            for (Block block : LIGHTS) {
                var dark = flame(block, false);
                place(h, CELL, dark);
                fire(h, p);
                h.assertValueEqual(h.getBlockState(CELL), flame(block, true), "Direct ignition " + block);
                drench(h, p, 0);
                h.assertValueEqual(h.getBlockState(CELL), dark, "Direct dousing " + block);
            }
            h.assertTrue(mana == p.getData(ModAttachments.MANA).mana() && xp == p.totalExperience
                    && practice == SpellCatalog.FIRE_BALL.practiceCount(p) + SpellCatalog.WATER_BOLT.practiceCount(p)
                    && hits == p.getData(ModAttachments.TRAINING).targetHits(), "Block effects granted practice, XP or mana");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void fireBallDoesNotStartGroundFireOnAnEmptyTopFace(GameTestHelper h) throws Exception {
        withPlayer(h, player -> {
            for (var floor : List.of(Blocks.STONE, Blocks.OAK_PLANKS, Blocks.NETHERRACK)) {
                h.setBlock(CELL.below(), floor);
                h.assertTrue(h.getBlockState(CELL).isAir(), "Expected clear ground above " + floor);
                shoot(h, player, new Vec3(5.5, 3.7, 5.5), new Vec3(0, -2.5, 0));
                h.assertTrue(h.getBlockState(CELL).isAir() && h.getBlockState(CELL.below()).is(floor),
                        "Fire ball changed the floor or lit the empty cell above " + floor);
            }
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void fireLightsOnlyTheExposedFaceAndCannotLightWetFixtures(GameTestHelper h) throws Exception {
        withPlayer(h, p -> {
            var dark = flame(Blocks.CANDLE, false);
            place(h, CELL.east(), dark);
            place(h, CELL, dark);
            // Offset from the candle collision, straight into the top face of its support.
            shoot(h, p, new Vec3(5.09, 3.7, 5.09), new Vec3(0, -2.5, 0));
            h.assertTrue(h.getBlockState(CELL).getValue(BlockStateProperties.LIT)
                    && h.getBlockState(CELL.east()) == dark, "Face radius became a general area");
            for (var block : List.of(Blocks.CANDLE, Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE, hearth())) {
                var wet = flame(block, false).setValue(BlockStateProperties.WATERLOGGED, true);
                place(h, CELL, wet);
                fire(h, p);
                h.assertTrue(h.getBlockState(CELL) == wet, "Wet ignition " + block);
            }
            h.setBlock(CELL, Blocks.AIR);
            place(h, CELL.south(), dark);
            for (var wall : List.of(Blocks.TNT, Blocks.OAK_PLANKS, Blocks.OBSIDIAN, Blocks.STONE, Blocks.TARGET)) {
                place(h, CELL, wall.defaultBlockState());
                fire(h, p);
                h.assertTrue(h.getBlockState(CELL) == wall.defaultBlockState() && h.getBlockState(CELL.south()) == dark
                        && h.getBlockState(CELL.north()).isAir(), "Modified obstacle or lit through " + wall);
            }
            h.assertEntityNotPresent(EntityType.TNT);
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void waterCrossesGroundFireAndStillDamagesTheFirstVictim(GameTestHelper h) throws Exception {
        withPlayer(h, p -> {
            place(h, CELL.north(), Blocks.FIRE.defaultBlockState());
            place(h, CELL, Blocks.SOUL_FIRE.defaultBlockState());
            place(h, CELL.south(3), Blocks.FIRE.defaultBlockState());
            var victim = EntityType.PIG.create(h.getLevel());
            victim.setNoAi(true);
            victim.setPos(h.absoluteVec(new Vec3(5.5, 2, 6.8)));
            h.assertTrue(h.getLevel().addFreshEntity(victim), "Index real victim");
            try {
                var bolt = water(h, p, new Vec3(5.5, 2.45, 3.5), new Vec3(0, 0, 1.4), 0);
                var hp = victim.getHealth();
                bolt.tick();
                h.assertTrue(!bolt.isRemoved() && !bolt.isOnFire() && h.getBlockState(CELL.north()).isAir()
                        && h.getBlockState(CELL).is(Blocks.SOUL_FIRE), "Water stopped or reached beyond the first segment");
                bolt.setDeltaMovement(0, 0, 3.8);
                bolt.tick();
                h.assertTrue(bolt.isRemoved() && h.getBlockState(CELL).isAir()
                        && h.getBlockState(CELL.south(3)).is(Blocks.FIRE), "Trace did not end at the entity hit");
                h.assertTrue(Math.abs(hp - victim.getHealth() - bolt.getDamage()) < .01,
                        "Crossing fire changed the direct damage or hit count");
            } finally {
                victim.discard();
            }
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void loadedBurningWaterCannotPrimeTntOrLightDryFixtures(GameTestHelper h) throws Exception {
        withPlayer(h, p -> {
            for (Block block : List.of(Blocks.TNT, Blocks.CANDLE, Blocks.CAMPFIRE, hearth())) {
                var state = block == Blocks.TNT ? block.defaultBlockState() : flame(block, false);
                place(h, CELL, state);
                place(h, CELL.north(), Blocks.FIRE.defaultBlockState());
                var bolt = new WaterBolt(h.getLevel(), p);
                bolt.setPos(h.absoluteVec(new Vec3(5.5, 2.2, 3.2)));
                var saved = bolt.saveWithoutId(new CompoundTag());
                saved.putShort("Fire", (short) 200);
                bolt.load(saved);
                bolt.igniteForSeconds(6);
                bolt.setRemainingFireTicks(100);
                h.assertTrue(bolt.fireImmune() && !bolt.isOnFire() && bolt.getRemainingFireTicks() <= 0, "Burning water NBT");
                bolt.setDeltaMovement(0, 0, 3);
                h.assertTrue(h.getLevel().addFreshEntity(bolt), "Reloaded bolt");
                bolt.tick();
                h.assertTrue(bolt.isRemoved() && h.getBlockState(CELL) == state && h.getBlockState(CELL.north()).isAir(),
                        "Water lit or primed " + block);
                h.assertEntityNotPresent(EntityType.TNT);
            }
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void splashRespectsTheHitFaceMasteryAndWalls(GameTestHelper h) throws Exception {
        withPlayer(h, p -> {
            h.assertTrue(AttackSpellRules.splashRadius(SpellCatalog.WATER_BOLT, 2) == 2.25F,
                    "Use the default water mastery radius for this geometry");
            var candle = flame(Blocks.CANDLE, true);
            h.setBlock(CELL, Blocks.STONE);
            var front = CELL.north();
            var baseOnly = front.west();
            var extended = front.east(2);
            var outside = front.east(3);
            var behind = CELL.south();
            for (var pos : List.of(baseOnly, extended, outside, behind)) place(h, pos, candle);
            for (int stage = 0; stage <= 2; stage++) {
                h.setBlock(baseOnly, candle);
                drench(h, p, stage);
                h.assertFalse(h.getBlockState(baseOnly).getValue(BlockStateProperties.LIT), "Missing face cross");
                h.assertTrue(h.getBlockState(extended).getValue(BlockStateProperties.LIT) == (stage != 2),
                        "Mastery radius at stage " + stage);
                h.assertTrue(h.getBlockState(outside) == candle && h.getBlockState(behind) == candle
                        && h.getBlockState(CELL).is(Blocks.STONE), "Out of range or through a wall");
            }
            // A top-face impact reaches all four horizontal cardinal cells, but not the diagonal.
            h.setBlock(CELL, Blocks.AIR);
            h.setBlock(CELL.below(), Blocks.STONE);
            for (Direction side : Direction.Plane.HORIZONTAL) place(h, CELL.relative(side), candle);
            place(h, CELL.south().east(), candle);
            var drop = water(h, p, new Vec3(5.5, 3.8, 5.5), new Vec3(0, -2.5, 0), 0);
            drop.tick();
            h.assertTrue(drop.isRemoved(), "Downward impact");
            for (Direction side : Direction.Plane.HORIZONTAL)
                h.assertFalse(h.getBlockState(CELL.relative(side)).getValue(BlockStateProperties.LIT), "Cross " + side);
            h.assertTrue(h.getBlockState(CELL.south().east()) == candle, "Unmastered diagonal splash");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void dousingStoneHearthDropsExactlyFourAndVanillaRetainsFood(GameTestHelper h) throws Exception {
        withPlayer(h, p -> {
            var pos = h.absolutePos(CELL);
            var level = h.getLevel();
            place(h, CELL, flame(hearth(), true));
            var oven = (CampHearthEntity) level.getBlockEntity(pos);
            for (int i = 0; i < 4; i++) {
                p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BEEF));
                h.useBlock(CELL, p);
                h.assertTrue(oven.food(i).is(Items.BEEF), "Missing raw slot " + i);
            }
            drench(h, p, 0);
            h.assertTrue(level.getBlockEntity(pos) == oven && !level.getBlockState(pos).getValue(BlockStateProperties.LIT),
                    "Hearth entity must survive dousing");
            for (int i = 0; i < 4; i++) h.assertTrue(oven.food(i).isEmpty(), "Slot retained " + i);
            drench(h, p, 0);
            var food = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(2), e -> e.getItem().is(Items.BEEF));
            h.assertValueEqual(food.stream().mapToInt(e -> e.getItem().getCount()).sum(), 4, "Raw drops after two impacts");
            food.forEach(ItemEntity::discard);
            fire(h, p);
            h.assertTrue(level.getBlockState(pos).getValue(BlockStateProperties.LIT), "Relight stone hearth");
            place(h, CELL, flame(Blocks.CAMPFIRE, true));
            var camp = (CampfireBlockEntity) level.getBlockEntity(pos);
            h.assertTrue(camp.placeFood(p, new ItemStack(Items.BEEF), 600), "Load a vanilla recipe");
            drench(h, p, 0);
            h.assertTrue(level.getBlockEntity(pos) == camp && camp.getItems().getFirst().is(Items.BEEF)
                    && !level.getBlockState(pos).getValue(BlockStateProperties.LIT), "Vanilla retains unfinished food");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void flameChangesRespectTheTargetPermissionAndOwner(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var protectedCell = h.absolutePos(CELL);
        var denied = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "FlameGate")) {
            @Override public boolean mayInteract(Level world, BlockPos pos) {
                return !pos.equals(protectedCell);
            }
        };
        denied.setPos(h.absoluteVec(new Vec3(1.5, 2, 1.5)));
        var dark = flame(Blocks.CANDLE, false);
        place(h, CELL, dark);
        fire(h, denied);
        h.assertTrue(h.getBlockState(CELL) == dark, "Denied direct ignition");
        shoot(h, denied, new Vec3(5.09, 3.7, 5.09), new Vec3(0, -2.5, 0));
        h.assertTrue(h.getBlockState(CELL) == dark, "Checked the support instead of the candle");
        place(h, CELL, flame(Blocks.CANDLE, true));
        drench(h, denied, 2);
        h.assertTrue(h.getBlockState(CELL).getValue(BlockStateProperties.LIT), "Denied dousing");
        place(h, CELL, Blocks.FIRE.defaultBlockState());
        var bolt = water(h, denied, new Vec3(5.5, 2.25, 4.1), new Vec3(0, 0, 2.2), 0);
        try {
            bolt.tick();
            h.assertTrue(h.getBlockState(CELL).is(Blocks.FIRE) && !bolt.isRemoved(), "Denied flight cell");
        } finally { bolt.discard(); }
        withPlayer(h, p -> {
            place(h, CELL, flame(Blocks.CANDLE, true));
            p.setHealth(0);
            drench(h, p, 0);
            h.assertTrue(h.getBlockState(CELL).getValue(BlockStateProperties.LIT), "Dead owner doused a flame");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void canceledAndQuenchedShotsHaveNoBlockEffect(GameTestHelper h) throws Exception {
        withPlayer(h, p -> {
            var candle = flame(Blocks.CANDLE, false);
            place(h, CELL, candle);
            h.setBlock(CELL.north(), Blocks.WATER);
            fire(h, p);
            h.assertTrue(h.getBlockState(CELL) == candle, "Fire passed through water");
            h.setBlock(CELL.north(), Blocks.AIR);
            Consumer<ProjectileImpactEvent> cancel = e -> {
                if (e.getProjectile().getOwner() == p) e.setCanceled(true);
            };
            NeoForge.EVENT_BUS.addListener(ProjectileImpactEvent.class, cancel);
            try {
                fire(h, p);
                h.assertTrue(h.getBlockState(CELL) == candle, "Cancelled ignition");
                var lit = flame(Blocks.CANDLE, true);
                h.setBlock(CELL, lit);
                var bolt = water(h, p, new Vec3(5.5, 2.2, 3.2), new Vec3(0, 0, 3), 2);
                try {
                    bolt.tick();
                    h.assertTrue(h.getBlockState(CELL) == lit, "Cancelled splash");
                } finally { bolt.discard(); }
            } finally { NeoForge.EVENT_BUS.unregister(cancel); }
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void firstEntityContactEndsTheFireTraceBeforeTheVictimsFeet(GameTestHelper h) throws Exception {
        withPlayer(h, p -> {
            place(h, CELL.north(), Blocks.FIRE.defaultBlockState());
            place(h, CELL.south(), Blocks.SOUL_FIRE.defaultBlockState());
            var body = EntityType.RAVAGER.create(h.getLevel());
            body.setNoAi(true);
            body.setPos(h.absoluteVec(new Vec3(5.5, 2, 6.5)));
            h.assertTrue(h.getLevel().addFreshEntity(body), "Index a broad victim");
            try {
                float hp = body.getHealth();
                var bolt = water(h, p, new Vec3(5.5, 2.5, 3.2), new Vec3(0, 0, 3.8), 0);
                bolt.tick();
                h.assertTrue(bolt.isRemoved() && body.getHealth() < hp && h.getBlockState(CELL.north()).isAir()
                        && h.getBlockState(CELL.south()).is(Blocks.SOUL_FIRE),
                        "First box contact, not the victim origin, must end the trace");
            } finally { body.discard(); }
        });
    }

    private SpellFlamesGameTests() {}
}
