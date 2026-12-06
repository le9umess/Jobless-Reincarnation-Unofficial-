package dev.joblessreincarnation.gametest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.TownsfolkBounds;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import dev.joblessreincarnation.npc.TownsfolkEntity.Role;
import dev.joblessreincarnation.npc.TownsfolkEntity.Variant;
import dev.joblessreincarnation.registry.ModContent;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.npc.Npc;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Ordinary passers-by (jobless_reincarnation:townsfolk) in the 16x6x16 empty arena, with the real registered type and
 * vanilla AI. Rejoining is the ordinary NBT loader and the live entity index, not a server restart; template placement
 * is simulated with the same tag a template carries (vanilla strips the UUID when it places template entities).
 */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TownsfolkGameTests {
    private static final String BATCH = "townsfolk";
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, TownsfolkEntity.ID);

    private static void floor(GameTestHelper helper) {
        for (int x = 1; x <= 14; x++) for (int z = 1; z <= 14; z++) {
            helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            for (int y = 1; y <= 4; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        }
    }

    private static TownsfolkEntity spawn(GameTestHelper helper, Role role, Variant variant, String settlement, String slot, int radius, int x, int z) {
        TownsfolkEntity entity = ModContent.TOWNSFOLK.get().create(helper.getLevel());
        helper.assertTrue(entity != null, "The registered factory creates a passer-by");
        entity.setLook(role, variant);
        entity.setPlacement(settlement, slot, radius);
        Vec3 at = helper.absoluteVec(new Vec3(x + 0.5, 1.0, z + 0.5));
        entity.moveTo(at.x, at.y, at.z, 0.0F, 0.0F);
        helper.assertTrue(helper.getLevel().addFreshEntity(entity), "The passer-by joins the level");
        return entity;
    }

    /** The tag a structure template carries for one slot: no UUID, no position, no home. */
    private static CompoundTag templateTag(String role, String variant, String settlement, String slot) {
        CompoundTag data = new CompoundTag();
        data.putString("role", role);
        data.putString("variant", variant);
        if (settlement != null) data.putString("settlement", settlement);
        if (slot != null) data.putString("slot", slot);
        CompoundTag tag = new CompoundTag();
        tag.putString("id", ID.toString());
        tag.put(TownsfolkEntity.DATA, data);
        return tag;
    }

    private static TownsfolkEntity place(GameTestHelper helper, CompoundTag tag, int x, int z) {
        Entity entity = EntityType.loadEntityRecursive(tag.copy(), helper.getLevel(), value -> value);
        helper.assertTrue(entity instanceof TownsfolkEntity, "The vanilla NBT loader resolves the passer-by type");
        Vec3 at = helper.absoluteVec(new Vec3(x + 0.5, 1.0, z + 0.5));
        entity.moveTo(at.x, at.y, at.z, 0.0F, 0.0F);
        helper.assertTrue(helper.getLevel().addFreshEntity(entity), "The placed passer-by joins the level");
        return (TownsfolkEntity)entity;
    }

    private static List<TownsfolkEntity> inArena(GameTestHelper helper) {
        AABB arena = new AABB(helper.absolutePos(BlockPos.ZERO).getCenter(), helper.absolutePos(new BlockPos(15, 5, 15)).getCenter()).inflate(1.0);
        return helper.getLevel().getEntitiesOfClass(TownsfolkEntity.class, arena, Entity::isAlive);
    }

    private static double horizontalFromHome(TownsfolkEntity entity) {
        BlockPos home = entity.home();
        double dx = entity.getX() - (home.getX() + 0.5), dz = entity.getZ() - (home.getZ() + 0.5);
        return Math.sqrt(dx * dx + dz * dz);
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void passiveProtectedPersistentAndNotAVillager(GameTestHelper helper) {
        floor(helper);
        List<TownsfolkEntity> all = new ArrayList<>();
        try {
            int index = 0;
            for (Role role : Role.values()) for (Variant variant : Variant.values()) {
                TownsfolkEntity entity = spawn(helper, role, variant, "", "", -1, 2 + (index % 4) * 3, 3 + (index / 4) * 6);
                index++;
                all.add(entity);
                helper.assertValueEqual(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()), ID, "One registered type for every role");
                helper.assertValueEqual(entity.getType().getCategory(), MobCategory.CREATURE, "Passers-by are passive creatures");
                Object any = entity;
                helper.assertTrue(!(any instanceof AbstractVillager) && !(any instanceof Merchant) && !(any instanceof AgeableMob)
                        && !(any instanceof Npc) && !(any instanceof Enemy), "Not a villager: no trading, breeding or zombie conversion");
                boolean child = role == Role.CHILD;
                helper.assertTrue(Math.abs(entity.getBbWidth() - (child ? 0.39F : 0.6F)) < 0.001F
                        && Math.abs(entity.getBbHeight() - (child ? 1.17F : 1.8F)) < 0.001F, "Child about 1.17 blocks, adults 1.8: " + role.id());
                helper.assertValueEqual(entity.role(), role, "Role is kept");
                helper.assertValueEqual(entity.variant(), variant, "Look is kept");
                helper.assertValueEqual(entity.homeRadius(), role.defaultRadius(variant), "Role default home radius");
                String key = role == Role.GUARD_TRAVELER ? (variant == Variant.A ? "traveler" : "guard") : role.id();
                helper.assertTrue(entity.getName().getContents() instanceof TranslatableContents name
                        && name.getKey().equals("entity.jobless_reincarnation.townsfolk." + key), "Role-specific name: " + key);
                helper.assertTrue(entity.isPersistenceRequired() && !entity.removeWhenFarAway(1_000_000.0),
                        "A passer-by never despawns");
                helper.assertFalse(entity.canBeLeashed() || entity.canPickUpLoot(), "No lead and no picking up items");
                helper.assertFalse(entity.hurt(helper.getLevel().damageSources().generic(), 1000.0F), "Ordinary damage is rejected");
                helper.assertFalse(entity.hurt(helper.getLevel().damageSources().lava(), 1000.0F), "Environmental damage is rejected");
                helper.assertFalse(entity.canChangeDimensions(helper.getLevel(), helper.getLevel()), "Never travels through a portal");
            }
            Boat boat = EntityType.BOAT.create(helper.getLevel());
            helper.assertTrue(boat != null, "Boat created for the riding check");
            boat.moveTo(helper.absoluteVec(new Vec3(8.5, 1.0, 12.5)));
            helper.getLevel().addFreshEntity(boat);
            helper.assertFalse(all.get(2).startRiding(boat), "A boat cannot carry a passer-by off");
            boat.discard();
            helper.runAfterDelay(5, () -> {
                for (TownsfolkEntity entity : all) {
                    entity.checkDespawn();
                    helper.assertFalse(entity.isRemoved(), "Despawn checks with no player near leave it in place");
                }
                TownsfolkEntity last = all.get(all.size() - 1);
                helper.assertTrue(last.hurt(helper.getLevel().damageSources().genericKill(), Float.MAX_VALUE), "/kill still removes one");
                all.forEach(Entity::discard);
                helper.succeed();
            });
        } catch (RuntimeException failure) {
            all.forEach(Entity::discard);
            throw failure;
        }
    }

    /** 重进不重复: placed once from a template tag, then saved and loaded twice; one entity, same identity and home. */
    @GameTest(template = "empty", batch = BATCH, timeoutTicks = 60)
    public static void templatePlacementRejoinsTwiceWithoutDuplicatesOrDrift(GameTestHelper helper) {
        floor(helper);
        CompoundTag template = templateTag("woman", "b", "buena", "well_02");
        template.getCompound(TownsfolkEntity.DATA).putInt("home_radius", 3);
        template.putBoolean("PersistenceRequired", false);
        TownsfolkEntity placed = place(helper, template, 6, 6);
        BlockPos spot = helper.absolutePos(new BlockPos(6, 1, 6));
        helper.runAfterDelay(3, () -> {
            helper.assertValueEqual(placed.home(), spot, "Home is the placement once it stands");
            helper.assertValueEqual(placed.origin(), spot, "The first placement is recorded");
            helper.assertTrue(placed.role() == Role.WOMAN && placed.variant() == Variant.B && placed.homeRadius() == 3
                    && placed.settlement().equals("buena") && placed.slot().equals("well_02"), "Template identity is read");
            helper.assertTrue(placed.isPersistenceRequired(), "A template without PersistenceRequired is still persistent");
            CompoundTag saved = new CompoundTag();
            helper.assertTrue(placed.save(saved), "The passer-by is saved with its chunk");
            placed.discard();
            helper.runAfterDelay(2, () -> {
                TownsfolkEntity first = (TownsfolkEntity)EntityType.loadEntityRecursive(saved.copy(), helper.getLevel(), value -> value);
                helper.assertTrue(first != null && helper.getLevel().addFreshEntity(first), "First rejoin");
                helper.runAfterDelay(3, () -> {
                    helper.assertValueEqual(first.getUUID(), saved.getUUID("UUID"), "Rejoin keeps the UUID");
                    helper.assertValueEqual(first.home(), spot, "Rejoin keeps the home");
                    helper.assertValueEqual(first.origin(), spot, "Rejoin keeps the first placement");
                    helper.assertValueEqual(inArena(helper).size(), 1, "Exactly one passer-by after the first rejoin");
                    CompoundTag again = new CompoundTag();
                    first.save(again);
                    first.discard();
                    helper.runAfterDelay(2, () -> {
                        TownsfolkEntity second = (TownsfolkEntity)EntityType.loadEntityRecursive(again.copy(), helper.getLevel(), value -> value);
                        helper.assertTrue(second != null && helper.getLevel().addFreshEntity(second), "Second rejoin");
                        helper.runAfterDelay(3, () -> {
                            helper.assertTrue(second.home().equals(spot) && second.origin().equals(spot) && second.slot().equals("well_02")
                                    && second.role() == Role.WOMAN && second.variant() == Variant.B && second.homeRadius() == 3,
                                    "No drift after the second rejoin");
                            helper.assertValueEqual(inArena(helper).size(), 1, "Still exactly one passer-by");
                            // A copy of the saved tag without its UUID, as a template captured from a world would be.
                            CompoundTag copied = again.copy();
                            copied.remove("UUID");
                            TownsfolkEntity copy = place(helper, copied, 11, 11);
                            helper.runAfterDelay(3, () -> {
                                BlockPos there = helper.absolutePos(new BlockPos(11, 1, 11));
                                helper.assertValueEqual(copy.origin(), there, "A copied tag starts from its own placement");
                                helper.assertValueEqual(copy.home(), there, "A copied tag takes a new home");
                                helper.assertValueEqual(inArena(helper).size(), 2, "The copy at another spot is a separate passer-by");
                                second.discard();
                                copy.discard();
                                helper.succeed();
                            });
                        });
                    });
                });
            });
        });
    }

    /** A structure placed twice at one spot keeps one copy per slot; a reused template and slotless ones keep all. */
    @GameTest(template = "empty", batch = BATCH, timeoutTicks = 40)
    public static void doubledPlacementKeepsOneCopyPerSlot(GameTestHelper helper) {
        floor(helper);
        CompoundTag slot = templateTag("man", "a", "buena", "square_01");
        TownsfolkEntity a = place(helper, slot, 4, 4), b = place(helper, slot, 4, 4);
        TownsfolkEntity reused = place(helper, slot, 11, 4);
        CompoundTag none = templateTag("child", "b", "buena", null);
        TownsfolkEntity c = place(helper, none, 4, 11), d = place(helper, none, 4, 11);
        TownsfolkEntity keep = a.getUUID().compareTo(b.getUUID()) < 0 ? a : b, lose = keep == a ? b : a;
        helper.runAfterDelay(5, () -> {
            helper.assertTrue(lose.isRemoved() && !keep.isRemoved(), "Of two copies of one slot at one spot only the lower UUID stays");
            helper.assertFalse(reused.isRemoved(), "The same slot from a template reused at another spot stays");
            helper.assertFalse(c.isRemoved() || d.isRemoved(), "Passers-by without a slot are never treated as copies");
            helper.assertValueEqual(inArena(helper).size(), 4, "Four passers-by remain");
            inArena(helper).forEach(Entity::discard);
            helper.succeed();
        });
    }

    /** 不出家点半径: strolls really happen and never leave the circle. */
    @GameTest(template = "empty", batch = BATCH, timeoutTicks = 640)
    public static void strollsStayInsideTheHomeCircle(GameTestHelper helper) {
        floor(helper);
        TownsfolkEntity entity = spawn(helper, Role.MAN, Variant.A, "test", "stroll", 4, 7, 7);
        double[] farthest = { 0.0 };
        helper.onEachTick(() -> {
            if (entity.isRemoved() || entity.home() == null) return;
            double away = horizontalFromHome(entity);
            helper.assertTrue(away <= entity.homeRadius() + 0.75, "Stays inside the home circle: " + away);
            farthest[0] = Math.max(farthest[0], away);
        });
        helper.runAfterDelay(620, () -> {
            helper.assertTrue(entity.home() != null, "Home was set");
            helper.assertTrue(farthest[0] >= 1.0, "It actually strolled: farthest " + farthest[0]);
            entity.discard();
            helper.succeed();
        });
    }

    @GameTest(template = "empty", batch = BATCH, timeoutTicks = 340)
    public static void radiusZeroOnlyStands(GameTestHelper helper) {
        floor(helper);
        TownsfolkEntity entity = spawn(helper, Role.GUARD_TRAVELER, Variant.B, "test", "post", 0, 7, 7);
        helper.onEachTick(() -> {
            if (entity.isRemoved() || entity.home() == null) return;
            helper.assertTrue(horizontalFromHome(entity) <= 0.5, "A radius 0 post never walks off its block");
        });
        helper.runAfterDelay(320, () -> {
            helper.assertTrue(entity.home() != null, "Home was set");
            entity.discard();
            helper.succeed();
        });
    }

    /** Pushed nine blocks out of a radius 2 circle: it walks back step by step, long before the stuck teleport. */
    @GameTest(template = "empty", batch = BATCH, timeoutTicks = 240)
    public static void pushedAwayWalksBack(GameTestHelper helper) {
        floor(helper);
        TownsfolkEntity entity = spawn(helper, Role.WOMAN, Variant.A, "test", "push", 2, 3, 8);
        // Both clauses are registered here, not inside a delayed task: onEachTick adds one task per tick to the map the
        // test is iterating, which can run the delayed task a second time.
        BlockPos[] home = new BlockPos[1];
        Vec3[] previous = new Vec3[1];
        helper.onEachTick(() -> {
            if (entity.isRemoved() || helper.getTick() < 3) return;
            if (home[0] == null) {
                home[0] = entity.home();
                helper.assertTrue(home[0] != null, "Home was set");
                entity.moveTo(helper.absoluteVec(new Vec3(12.5, 1.0, 8.5)));
                entity.setDeltaMovement(Vec3.ZERO);
            } else {
                helper.assertTrue(entity.position().distanceTo(previous[0]) < 0.8, "It walks back rather than teleporting");
            }
            previous[0] = entity.position();
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(home[0] != null, "Pushed away from home");
            helper.assertTrue(entity.insideHome(entity.position(), 0.5), "Back inside the circle");
            helper.assertValueEqual(entity.home(), home[0], "Walking back keeps the home");
            entity.discard();
        });
    }

    /** Walled in away from home: after STUCK_TELEPORT_TICKS it is put back home. */
    @GameTest(template = "empty", batch = BATCH, timeoutTicks = 520)
    public static void stuckAwayFromHomeIsPutBack(GameTestHelper helper) {
        floor(helper);
        TownsfolkEntity entity = spawn(helper, Role.CHILD, Variant.A, "test", "stuck", 2, 3, 8);
        for (int y = 1; y <= 3; y++) for (int x = 11; x <= 13; x++) for (int z = 7; z <= 9; z++)
            if (x != 12 || z != 8) helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        helper.runAfterDelay(3, () -> {
            BlockPos home = entity.home();
            helper.assertTrue(home != null, "Home was set");
            entity.moveTo(helper.absoluteVec(new Vec3(12.5, 1.0, 8.5)));
            entity.setDeltaMovement(Vec3.ZERO);
            long walledAt = helper.getTick();
            helper.succeedWhen(() -> {
                helper.assertTrue(entity.position().distanceTo(Vec3.atBottomCenterOf(home)) < 0.5, "Put back on its home block");
                helper.assertTrue(helper.getTick() - walledAt >= TownsfolkEntity.STUCK_TELEPORT_TICKS - 5, "Only after the stuck time");
                entity.discard();
            });
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void exclusionZonesCoverTheGateLaneAndTheExamField(GameTestHelper helper) {
        int ox = 1000, oz = 2000;
        helper.assertTrue(TownsfolkBounds.inGateLane(ox, oz, ox + 81, oz + 172) && TownsfolkBounds.inGateLane(ox, oz, ox + 95, oz + 189)
                && TownsfolkBounds.inGateLane(ox, oz, ox + 88, oz + 175), "Gate lane corners and the gate cell are excluded");
        helper.assertFalse(TownsfolkBounds.inGateLane(ox, oz, ox + 80, oz + 180) || TownsfolkBounds.inGateLane(ox, oz, ox + 96, oz + 180)
                || TownsfolkBounds.inGateLane(ox, oz, ox + 88, oz + 171) || TownsfolkBounds.inGateLane(ox, oz, ox + 88, oz + 190)
                || TownsfolkBounds.inGateLane(ox, oz, ox + 88, oz + 88), "Village streets outside the lane stay open");
        BlockPos field = new BlockPos(-300, 64, 500);
        helper.assertTrue(TownsfolkBounds.nearExamField(field, -300 + 24, 500) && TownsfolkBounds.nearExamField(field, -300 + 16, 500 + 16),
                "24 blocks around the exam field are excluded");
        helper.assertFalse(TownsfolkBounds.nearExamField(field, -300 + 25, 500) || TownsfolkBounds.nearExamField(field, -300 + 17, 500 + 17),
                "Beyond 24 blocks is open");
        helper.assertFalse(TownsfolkBounds.Zones.NONE.excluded(field), "No village and no field: nothing excluded");
        helper.assertTrue(new TownsfolkBounds.Zones(null, field).excluded(field.offset(10, 0, -10)), "A remembered field is excluded");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = BATCH, timeoutTicks = 40)
    public static void developmentCommandPlacesAndChecks(GameTestHelper helper) {
        floor(helper);
        CommandSourceStack source = helper.getLevel().getServer().createCommandSourceStack().withLevel(helper.getLevel())
                .withPosition(helper.absoluteVec(new Vec3(8.5, 1.0, 8.5))).withPermission(2).withSuppressedOutput();
        try {
            int placed = helper.getLevel().getServer().getCommands().getDispatcher().execute("jr_townsfolk place guard_traveler a 3", source);
            helper.assertValueEqual(placed, 1, "The development command places one passer-by");
        } catch (CommandSyntaxException failure) {
            throw new IllegalStateException("Development command is registered in development runs", failure);
        }
        List<TownsfolkEntity> found = inArena(helper);
        helper.assertValueEqual(found.size(), 1, "One passer-by placed");
        TownsfolkEntity entity = found.get(0);
        helper.assertTrue(entity.role() == Role.GUARD_TRAVELER && entity.variant() == Variant.A && entity.homeRadius() == 3
                && entity.settlement().equals("dev"), "Placed with the requested role, look and radius");
        helper.runAfterDelay(5, () -> {
            try {
                int problems = helper.getLevel().getServer().getCommands().getDispatcher().execute("jr_townsfolk check 16", source);
                helper.assertValueEqual(problems, 0, "A freshly placed passer-by has no problems");
            } catch (CommandSyntaxException failure) {
                throw new IllegalStateException("check subcommand", failure);
            }
            entity.discard();
            helper.succeed();
        });
    }
}
