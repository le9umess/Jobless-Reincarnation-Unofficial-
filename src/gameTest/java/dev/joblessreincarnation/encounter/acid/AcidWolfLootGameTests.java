package dev.joblessreincarnation.encounter.acid;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.encounter.StoneTreantSpawns;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The flat site only supplies terrain. Spawn type, world binding, damage, loot and XP use real game paths. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AcidWolfLootGameTests {
    private static final class Pad implements AcidWolfEntity.Site, AutoCloseable {
        final GameTestHelper h;
        final ServerLevel level;
        final BlockPos centre, spawn;
        final Vec3 aim;
        final ServerPlayer player;
        final AABB area;
        final List<BlockPos> floor = new ArrayList<>();
        final List<AcidWolfEntity> actors = new ArrayList<>();

        Pad(GameTestHelper h, ServerPlayer player, BlockPos centre) {
            this.h = h;
            this.level = h.getLevel();
            this.player = player;
            this.centre = centre;
            spawn = centre.north(4);
            aim = centre.south(3).getBottomCenter();
            area = AABB.ofSize(centre.getCenter(), 13, 8, 13);
            h.assertTrue(level.getDifficulty() == Difficulty.NORMAL && StoneTreantSpawns.traveler(player)
                    && level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT)
                    && NpcLoadedChunks.ready(level, area) && level.isPositionEntityTicking(spawn)
                    && items().isEmpty() && orbs().isEmpty(), "Needs an empty loaded survival test volume");
        }

        void install() {
            for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) {
                var at = centre.offset(x, -1, z);
                h.assertTrue(level.isEmptyBlock(at) && level.getBlockEntity(at) == null, "Occupied pad");
                h.assertTrue(level.setBlock(at, Blocks.STONE.defaultBlockState(), 2), "Floor placement");
                floor.add(at);
            }
            var sword = new ItemStack(Items.IRON_SWORD);
            sword.enchant(level.registryAccess().registryOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(Enchantments.LOOTING), 3);
            player.setItemInHand(InteractionHand.MAIN_HAND, sword);
            at(aim);
        }

        void at(Vec3 pos) {
            player.moveTo(pos);
            player.setOnGround(true);
            player.setDeltaMovement(Vec3.ZERO);
        }

        @Override public boolean safe(ServerLevel world, BlockPos pos) {
            return world == level && Math.abs(pos.getX() - centre.getX()) <= 6 && Math.abs(pos.getZ() - centre.getZ()) <= 6;
        }

        @Override public boolean chasing(ServerLevel world, BlockPos pos) { return safe(world, pos); }

        @Override public boolean admissible(ServerLevel world, BlockPos pos, AcidWolfEntity actor) {
            return safe(world, pos) && pos.equals(spawn) && actor.getType() == ModContent.ACID_WOLF.get()
                    && level.getBlockState(pos.below()).is(Blocks.STONE);
        }

        AcidWolfEntity spawn(MobSpawnType type) {
            var wolf = new AcidWolfEntity(ModContent.ACID_WOLF.get(), level, this);
            actors.add(wolf);
            wolf.moveTo(spawn.getBottomCenter(), 0, 0);
            if (type == MobSpawnType.NATURAL) h.assertTrue(wolf.checkSpawnRules(level, type), "Rejected pad");
            EventHooks.finalizeMobSpawn(wolf, level, level.getCurrentDifficultyAt(spawn), type, null);
            h.assertTrue(wolf.getSpawnType() == type && !wolf.isSpawnCancelled() && level.addFreshEntity(wolf),
                    "Spawn type and index");
            wolf.setNoAi(true);
            wolf.tick();
            wolf.move(MoverType.SELF, new Vec3(0, -.08, 0));
            wolf.setDeltaMovement(0, -.08, 0);
            wolf.setNoAi(false);
            h.assertTrue(wolf.isAlive() && wolf.onGround()
                    && wolf.getLootTable().location().equals(ResourceLocation.fromNamespaceAndPath(
                            JoblessReincarnation.MOD_ID, "entities/acid_wolf"))
                    && level.getServer().reloadableRegistries().getLootTable(wolf.getLootTable()) != LootTable.EMPTY,
                    "Registered wolf, floor and live loot table");
            return wolf;
        }

        AcidWolfEntity restore(CompoundTag saved) {
            var copy = Objects.requireNonNull(ModContent.ACID_WOLF.get().create(level));
            actors.add(copy);
            copy.load(saved);
            copy.setNoAi(true);
            h.assertTrue(level.addFreshEntity(copy), "Restore to the actual entity index");
            copy.tick();
            return copy;
        }

        List<ItemEntity> items() { return level.getEntitiesOfClass(ItemEntity.class, area); }
        List<ExperienceOrb> orbs() { return level.getEntitiesOfClass(ExperienceOrb.class, area); }

        void empty(String why) {
            h.assertTrue(items().isEmpty() && orbs().isEmpty(), why);
        }

        void cleanAcid(AcidWolfEntity wolf) {
            h.assertTrue(wolf.poolCount() == 0 && AcidVisuals.patches(wolf).isEmpty() && AcidVisuals.flight(wolf) == null,
                    "Server acid or tracked visuals survived cleanup");
        }

        void reward(int xp) {
            var drops = items();
            h.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst().getItem(),
                    DemonSupplies.get("acid_wolf_fang").getDefaultInstance()), "Exactly one plain fang, even with Looting III");
            int total = 0;
            for (var orb : orbs()) total += orb.getValue() * orb.saveWithoutId(new CompoundTag()).getInt("Count");
            h.assertTrue(total == xp, "XP including merged orbs: " + total);
            h.assertFalse(player.getInventory().contains(DemonSupplies.get("acid_wolf_fang").getDefaultInstance()),
                    "Fang was also granted to inventory");
        }

        void clearDrops() {
            items().forEach(Entity::discard);
            orbs().forEach(Entity::discard);
        }

        @Override public void close() {
            for (var wolf : actors) if (!wolf.isRemoved()) wolf.discard();
            clearDrops();
            for (var at : floor.reversed()) level.setBlock(at, Blocks.AIR.defaultBlockState(), 2);
        }
    }

    @GameTest(template = "empty", batch = "wildVisibility", timeoutTicks = 40)
    public static void acidWolfDeathAndRemovalClearTheirOwnHazards(GameTestHelper h) {
        // This real kill writes a 128-block recovery zone. The sight-line fixture has its own site.
        h.runAfterDelay(2, () -> {
            try {
                run(h);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
            h.succeed();
        });
    }

    private static void run(GameTestHelper h) throws ReflectiveOperationException {
        var w = h.getLevel();
        var chunk = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
        var centre = chunk.getBlockAt(7, w.getMaxBuildHeight() - 42, 7);
        var atlas = new DemonAtlas(w.getSeed());
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(centre.getBottomCenter());
            try (var pad = new Pad(h, player, centre)) {
                pad.install();
                var recorded = new CompoundTag();
                DemonMusicAdmission.check(w, DemonWorlds.Phase.OPEN, atlas, true, () -> {
                    var source = w.damageSources().playerAttack(player);
                    var command = pad.spawn(MobSpawnType.COMMAND);
                    h.assertFalse(command.shouldDropLoot() || command.shouldDropExperience(), "Commands are not wild");
                    h.assertTrue(command.hurt(source, 100) && command.isDeadOrDying(), "Control death");
                    command.discard();
                    pad.empty("Command wolf produced loot or XP");

                    var pending = new AcidWolfEntity(ModContent.ACID_WOLF.get(), w, pad);
                    pad.actors.add(pending);
                    pending.moveTo(pad.spawn.getBottomCenter(), 0, 0);
                    EventHooks.finalizeMobSpawn(pending, w, w.getCurrentDifficultyAt(pad.spawn), MobSpawnType.NATURAL, null);
                    h.assertTrue(!pending.isSpawnCancelled() && w.addFreshEntity(pending), "Natural wolf before its first tick");
                    h.assertFalse(pending.shouldDropLoot() || pending.shouldDropExperience(), "Pending admission is not proof");
                    var savedPending = pending.saveWithoutId(new CompoundTag());
                    pending.discard();
                    var restoredPending = new AcidWolfEntity(ModContent.ACID_WOLF.get(),w,pad);
                    pad.actors.add(restoredPending);
                    restoredPending.load(savedPending);
                    h.assertTrue(w.addFreshEntity(restoredPending) && !restoredPending.shouldDropLoot(),
                            "Do not reward a saved wolf until site verification");
                    restoredPending.setNoAi(true);
                    restoredPending.tick();
                    h.assertTrue(restoredPending.isAlive() && restoredPending.shouldDropLoot()
                            && restoredPending.origin().equals(pad.spawn),"First tick after save must recheck its pad");
                    restoredPending.discard();
                    pad.empty("Pending admission cleanup");

                    var removed = pad.spawn(MobSpawnType.NATURAL);
                    h.assertTrue(removed.shouldDropLoot() && removed.shouldDropExperience(), "Natural admission");
                    long now = w.getGameTime() + 1;
                    for (int t = 0; t <= 24; t++) removed.advance(now + t);
                    h.assertTrue(AcidVisuals.flight(removed) != null, "Need a real active shot before discard");
                    removed.discard();
                    pad.cleanAcid(removed);
                    pad.empty("Discarding an admitted wolf cannot grant its rewards");

                    var wild = pad.spawn(MobSpawnType.NATURAL);
                    for (int t = 0; t <= 24; t++) wild.advance(now + t);
                    pad.at(pad.aim.add(2, 0, 0));
                    for (int t = 25; t <= 31; t++) wild.advance(now + t);
                    h.assertTrue(wild.poolCount() == 1 && AcidVisuals.patches(wild).size() == 1, "Live ground acid");
                    h.assertTrue(wild.hurt(source, 100) && wild.isDeadOrDying(), "Natural lethal contact");
                    pad.cleanAcid(wild);
                    pad.reward(5);
                    pad.at(pad.aim);
                    for (int t = 32; t <= 60; t++) wild.advance(now + t);
                    h.assertTrue(player.getHealth() == 20 && !wild.hurt(source, 100), "No pulse or second death hit");
                    wild.die(source);
                    pad.cleanAcid(wild);
                    pad.reward(5);
                    wild.discard();
                    pad.clearDrops();

                    // Use a separate, still-living wolf so this is a reload, not a replay of a killed actor.
                    var departed = pad.spawn(MobSpawnType.NATURAL);
                    departed.saveWithoutId(recorded);
                    var origin = recorded.getCompound("JrAcidHome");
                    h.assertTrue(origin.hasUUID("world")
                            && DemonWorlds.identity(w).filter(origin.getUUID("world")::equals).isPresent()
                            && origin.getLong("home") == pad.spawn.asLong(), "Missing genuine spawn receipt");
                    departed.discard();
                    pad.empty("Unloading a live source must not drop anything");
                    var same = pad.restore(recorded.copy());
                    h.assertTrue(same.isAlive() && same.getUUID().equals(departed.getUUID())
                            && same.getSpawnType() == MobSpawnType.NATURAL
                            && same.shouldDropLoot() && same.shouldDropExperience(), "Same-world survival entitlement");
                    pad.cleanAcid(same);
                    h.assertTrue(same.hurt(w.damageSources().generic(), 100) && same.isDeadOrDying(), "Environmental kill");
                    pad.reward(0);
                    same.discard();
                    pad.clearDrops();
                });

                // The fixture opens a different world identity. A foreign save may not claim either reward.
                DemonMusicAdmission.check(w, DemonWorlds.Phase.OPEN, atlas, true, () -> {
                    var foreign = pad.restore(recorded.copy());
                    h.assertFalse(foreign.shouldDropLoot() || foreign.shouldDropExperience(), "Foreign world credentials");
                    h.assertTrue(foreign.isRemoved(),"An incompatible wolf cannot affect local spawn spacing");
                    pad.empty("Wrong-world restore produced a fang or XP");
                });
            }
        }
    }

    private AcidWolfLootGameTests() {}
}
