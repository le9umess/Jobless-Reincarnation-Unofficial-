package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.JourneyTreant.Wood;
import dev.joblessreincarnation.magic.WaterBolt;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** One isolated batch, single server tick, real deaths and real Forge drop/join callbacks. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyWoodGameTests {
    private JourneyWoodGameTests() {}

    private enum Case {
        MELEE(Wood.DRY), WATER(Wood.WET), REPLACE(Wood.WET), STICK(Wood.NONE),
        CANCEL(Wood.NONE), REJECT_JOIN(Wood.NONE), OFF_AT_DEATH(Wood.NONE), OFF_AT_COMMIT(Wood.NONE);

        final Wood expected;
        Case(Wood expected) { this.expected = expected; }
    }

    @GameTest(template = "empty", batch = "journeyActualWood")
    public static void onlyThisCorpsesAdmittedWoodDeterminesTheLine(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var chunk = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
        var feet = new BlockPos(chunk.getMinBlockX() + 7, level.getMaxBuildHeight() - 24, chunk.getMinBlockZ() + 7);
        var area = new AABB(feet).inflate(4);
        var floor = new ArrayList<BlockPos>();
        var rule = level.getGameRules().getRule(GameRules.RULE_DOMOBLOOT);
        boolean original = rule.get();
        h.assertTrue(NpcLoadedChunks.ready(level, area) && level.getEntities((Entity)null, area).isEmpty(),
                "Expected vacant loaded fixture");
        try (var group = new StoneTreantParty(h)) {
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                var pos = feet.offset(x, -1, z);
                h.assertTrue(level.getBlockState(pos).isAir() && level.getBlockEntity(pos) == null, "Occupied pad");
                floor.add(pos);
                h.assertTrue(level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS), "Pad support");
            }
            var player = group.add(feet.getBottomCenter().add(0, 0, 2.6));
            for (var which : Case.values()) {
                rule.set(which != Case.OFF_AT_DEATH, null);
                try {
                    check(h, feet, area, player, which);
                } finally {
                    rule.set(original, null);
                    level.getEntitiesOfClass(ItemEntity.class, area).forEach(Entity::discard);
                    level.getEntitiesOfClass(ExperienceOrb.class, area).forEach(Entity::discard);
                }
            }
        } finally {
            for (var pos : floor) level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        h.succeed();
    }

    private static void check(GameTestHelper h, BlockPos feet, AABB area, ServerPlayer player, Case which) {
        var w = h.getLevel();
        var tree = JourneyDirectorTree.add(w, feet, p -> p == player);
        var dry = DemonSupplies.get("treant_dry_wood");
        var wet = DemonSupplies.get("treant_wet_wood");
        var p = feet.getBottomCenter();
        var delivered = new ArrayList<Wood>();
        var pending = new ArrayList<ItemEntity>();
        var calls = new ArrayList<LivingDropsEvent>();
        var rejected = new ArrayList<ItemEntity>();
        // Same position and type as a normal payout, but never a member of the death roll.
        var stray = new ItemEntity(w, p.x, p.y, p.z, new ItemStack(dry));
        var bolt = new WaterBolt(w, player);
        Consumer<LivingDropsEvent> drops = event -> {
            if (event.getEntity() != tree) return;
            calls.add(event);
            h.assertFalse(JourneyTreant.releaseLoot(tree, delivered::add), "Nested settlement was accepted");
            if (which == Case.CANCEL) event.setCanceled(true);
            if (which == Case.REPLACE || which == Case.STICK) {
                event.getDrops().clear();
                var replacement = new ItemStack(which == Case.REPLACE ? wet : Items.STICK);
                event.getDrops().add(new ItemEntity(w, p.x, p.y, p.z, replacement));
            }
            pending.addAll(event.getDrops());
        };
        Consumer<EntityJoinLevelEvent> join = event -> {
            if (which != Case.REJECT_JOIN || !(event.getEntity() instanceof ItemEntity item)
                    || pending.stream().noneMatch(d -> d == item)) return;
            rejected.add(item);
            event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(LivingDropsEvent.class, drops);
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, join);
        try {
            h.assertTrue(w.addFreshEntity(stray), "Nearby wood");
            boolean water = which == Case.WATER;
            if (water) {
                bolt.moveTo(p.add(0, 0, 1.3));
                h.assertTrue(w.addFreshEntity(bolt), "Expected a real water source");
            }
            var source = water ? w.damageSources().thrown(bolt, player) : w.damageSources().playerAttack(player);
            h.assertTrue(tree.hurt(source, 100) && tree.isDeadOrDying() && JourneyTreant.hits(tree) == 1,
                    "No lethal contact: " + which);
            if (water) bolt.discard();
            h.assertTrue(calls.isEmpty() && delivered.isEmpty(), "Premature release");
            w.getGameRules().getRule(GameRules.RULE_DOMOBLOOT).set(which != Case.OFF_AT_COMMIT, null);
            h.assertTrue(JourneyTreant.releaseLoot(tree, delivered::add)
                    && !JourneyTreant.releaseLoot(tree, delivered::add)
                    && delivered.equals(List.of(which.expected)), "Wrong actual yield for " + which + ": " + delivered);
            boolean suppressed = which == Case.OFF_AT_COMMIT || which == Case.OFF_AT_DEATH;
            h.assertTrue(calls.size() == (suppressed ? 0 : 1)
                    && (which != Case.REJECT_JOIN || rejected.size() == 1), "Drop/join callback count: " + which);
            var items = w.getEntitiesOfClass(ItemEntity.class, area).stream().filter(i -> i != stray).toList();
            h.assertTrue(w.getEntity(stray.getUUID()) == stray && stray.getItem().getCount() == 1, "Foreign wood changed");
            if (which == Case.STICK) {
                h.assertTrue(items.size() == 1 && items.getFirst().getItem().is(Items.STICK), "Lost replacement item");
            } else if (which.expected == Wood.NONE) {
                h.assertTrue(items.isEmpty(), "Cancelled or suppressed drop survived: " + which);
            } else {
                h.assertTrue(items.size() == 1 && pending.size() == 1 && items.getFirst() == pending.getFirst(),
                        "Duplicated or substituted item entity: " + which);
                var item = items.getFirst().getItem();
                h.assertTrue(item.is(which.expected == Wood.WET ? wet : dry)
                        && item.getCount() >= 1 && item.getCount() <= 2, "Wrong loose stack: " + which);
            }
        } finally {
            NeoForge.EVENT_BUS.unregister(join);
            NeoForge.EVENT_BUS.unregister(drops);
            if (!bolt.isRemoved() && bolt.isAddedToLevel()) bolt.discard();
            tree.discard();
        }
    }
}
