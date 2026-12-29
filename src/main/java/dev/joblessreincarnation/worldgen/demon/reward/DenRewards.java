package dev.joblessreincarnation.worldgen.demon.reward;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import org.jetbrains.annotations.Nullable;

/** Server-thread handoff from the completed round and the original den's personal claim interaction. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class DenRewards {
    public enum Claim { RECEIVED, FULL, EMPTY, UNAVAILABLE }

    /** The exact issued stacks, including their counts. No caller receives a mutable alias of the bag. */
    public record Grant(Claim result, List<ItemStack> contents) {
        public Grant {
            contents = copyStacks(contents);
        }

        @Override public List<ItemStack> contents() {
            return copyStacks(contents);
        }

        private static List<ItemStack> copyStacks(List<ItemStack> stacks) {
            return stacks.stream().map(ItemStack::copy).toList();
        }

        private static Grant none(Claim result) { return new Grant(result, List.of()); }
    }

    private DenRewards() {}

    /** World facts, not an item, player recipe book, or receipt, authorize the four designs. */
    public static boolean knows(ServerPlayer player) {
        if (player == null) return false;
        var server = player.serverLevel().getServer();
        if (!server.isSameThread() || player.isFakePlayer() || !player.isAlive() || player.isRemoved()
                || player.isSpectator() || player.hasDisconnected() || player.connection == null
                || player.connection.player != player || !player.connection.isAcceptingMessages()
                || server.getPlayerList().getPlayer(player.getUUID()) != player) return false;
        var level = server.overworld();
        var world = level == null ? null : DemonWorlds.identity(level).orElse(null);
        if (world == null) return false;
        var data = level.getDataStorage().get(DenWins.FACTORY, DenWins.NAME);
        return data != null && data.knows(world, player.getUUID());
    }

    // PlayerDataStorage fires this after swapping the saved player file. Do not require a live
    // connection here: disconnects and death saves must confirm the same private inventory receipt.
    @SubscribeEvent
    public static void saved(PlayerEvent.SaveToFile event) {
        if (!(event.getEntity() instanceof ServerPlayer owner) || owner.isFakePlayer()) return;
        var server = owner.serverLevel().getServer();
        if (!server.isSameThread() || !owner.getStringUUID().equals(event.getPlayerUUID())) return;
        var persisted = owner.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        if (!persisted.contains(DenReceipts.KEY, Tag.TAG_COMPOUND)) return;
        var level = server.overworld();
        var world = level == null ? null : DemonWorlds.identity(level).orElse(null);
        if (world == null) return;
        var data = level.getDataStorage().get(DenWins.FACTORY, DenWins.NAME);
        if (data != null) data.acknowledge(world, owner.getUUID(), persisted);
    }

    /** A chart lookup by the verified original address. This never loads the distant chest or creates data. */
    public static boolean won(ServerLevel level, UUID owner, BlockPos chest) {
        if (level == null || owner == null || chest == null || !level.getServer().isSameThread()
                || level != level.getServer().overworld()) return false;
        var world = DemonWorlds.identity(level).orElse(null);
        if (world == null) return false;
        var data = level.getDataStorage().get(DenWins.FACTORY, DenWins.NAME);
        return data != null && data.won(world, owner, chest);
    }

    private static @Nullable DenWins at(ServerLevel level, DenGround den) {
        if (level == null || den == null || !den.authentic(level)) return null;
        return DenWins.forChallenge(level.getDataStorage(), level.getServer().getWorldPath(LevelResource.ROOT).resolve("data"));
    }

    /** Passive UI only, following DenGround.at. Never initialize a ledger on a gaze. */
    public static boolean canPrompt(ServerLevel level, DenGround den) {
        if (!level.getServer().isSameThread() || level!=level.getServer().overworld()) return false;
        var data = level.getDataStorage().get(DenWins.FACTORY, DenWins.NAME);
        return data == null || data.cooldown(den, level.getGameTime()) == 0;
    }

    /** Remaining real play minutes, rounded up. Never treat an invalid ledger as an available site. */
    public static int cooldown(ServerLevel level, DenGround den) {
        var data = at(level, den);
        return data == null ? -1 : data.cooldown(den, level.getGameTime());
    }

    /** Only after the server confirmed the final death. Do not re-filter fallen participants by entity state. */
    public static @Nullable Set<UUID> win(ServerLevel level, DenGround den, UUID round, List<UUID> winners) {
        var data = at(level, den);
        return data == null ? null : data.win(den, round, winners, level.getGameTime());
    }

    public static Claim claim(ServerPlayer player, DenGround den) {
        return collect(player, den).result();
    }

    public static Grant collect(ServerPlayer player, DenGround den) {
        if (player == null) return Grant.none(Claim.UNAVAILABLE);
        var level = player.serverLevel();
        var data = at(level, den);
        if (data == null || !player.canInteractWithBlock(den.chest(), 0) || !level.mayInteract(player, den.chest()))
            return Grant.none(Claim.UNAVAILABLE);
        return collect(player, den, data);
    }

    static Claim deliver(ServerPlayer player, DenGround den, DenWins data) {
        return collect(player, den, data).result();
    }

    /** One revalidated den and one registered owner. Stage only the main inventory, including hotbar. */
    static Grant collect(ServerPlayer player, DenGround den, DenWins data) {
        var level = player.serverLevel();
        var id = player.getUUID();
        if (!level.getServer().isSameThread() || !player.isAlive() || player.isRemoved() || player.isFakePlayer()
                || player.isSpectator() || player.isChangingDimension() || player.hasDisconnected()
                || player.connection == null || player.connection.player != player || !player.connection.isAcceptingMessages()
                || level.getServer().getPlayerList().getPlayer(id) != player || level.getEntity(id) != player
                || player.containerMenu != player.inventoryMenu || !player.inventoryMenu.getCarried().isEmpty()
                || DemonWorlds.identity(level).filter(den.world()::equals).isEmpty()
                || data.cooldown(den, level.getGameTime()) < 0) return Grant.none(Claim.UNAVAILABLE);

        var root = player.getPersistentData();
        if (root.contains(Player.PERSISTED_NBT_TAG) && !root.contains(Player.PERSISTED_NBT_TAG, Tag.TAG_COMPOUND))
            return Grant.none(Claim.UNAVAILABLE);
        var keep = root.getCompound(Player.PERSISTED_NBT_TAG);
        var offer = data.next(id, den, keep);
        if (offer == null) return Grant.none(Claim.UNAVAILABLE);
        if (offer.receipt() == null) return Grant.none(Claim.EMPTY);

        var inventory = player.getInventory();
        var stage = new SimpleContainer(inventory.items.stream().map(ItemStack::copy).toArray(ItemStack[]::new));
        var materials = new ArrayList<ItemStack>(3);
        materials.add(new ItemStack(DemonSupplies.get("ochre_iron_ingot"), offer.first() ? 3 : 2));
        if (offer.first()) materials.add(new ItemStack(DemonSupplies.get("ochre_fitting"), 2));
        materials.add(new ItemStack(DemonSupplies.get("coyote_pelt"), offer.first() ? 2 : 4));
        for (var stack : materials) {
            if (!stage.addItem(stack.copy()).isEmpty()) return Grant.none(Claim.FULL);
        }

        // Keep the cursor and inventory in the same player snapshot; never mark a world award paid ahead of the bag.
        keep.put(DenReceipts.KEY, offer.receipt());
        root.put(Player.PERSISTED_NBT_TAG, keep);
        for (int i = 0; i < stage.getContainerSize(); ++i) {
            var result = stage.getItem(i);
            if (!ItemStack.matches(inventory.getItem(i), result)) inventory.setItem(i, result);
        }
        inventory.setChanged();
        player.inventoryMenu.broadcastChanges();
        return new Grant(Claim.RECEIVED, materials);
    }
}
