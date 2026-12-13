package dev.joblessreincarnation.roa.market;

import dev.joblessreincarnation.registry.ModContent;
import java.util.Comparator;
import java.util.stream.IntStream;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Shared by the bookshop and the coach. Prices are server-owned and denominated in copper. */
public final class RoaCoins {
    public enum Result { PAID, POOR, FULL, INVALID }

    private RoaCoins() {}

    public static Result pay(ServerPlayer payer, int copper) {
        return purchase(payer, copper, ItemStack.EMPTY);
    }

    /** PAID means affordable now. Nothing is reserved; pay rechecks the live inventory. */
    public static Result quote(ServerPlayer payer, int copper) {
        if (!available(payer) || payer.containerMenu != payer.inventoryMenu) return Result.INVALID;
        return exchange(payer.getInventory(), copper, ItemStack.EMPTY, false);
    }

    static boolean available(ServerPlayer player) {
        return player.serverLevel().getServer().isSameThread() && player.connection != null
                && !player.hasDisconnected() && !player.isFakePlayer() && !player.isSpectator()
                && player.isAlive() && !player.isRemoved()
                && player.serverLevel().getEntity(player.getUUID()) == player;
    }

    static Result purchase(ServerPlayer player, int copper, ItemStack goods) {
        if (!available(player) || player.containerMenu != player.inventoryMenu) return Result.INVALID;
        Result result = exchange(player.getInventory(), copper, goods, true);
        if (result == Result.PAID) player.inventoryMenu.broadcastChanges();
        return result;
    }

    /**
     * Stage on copies of the 36 ordinary slots. Never drop change or use Inventory.add, which
     * can report success for a full creative inventory. Off-hand, armour and cursor stay untouched.
     */
    static Result exchange(Inventory inventory, int price, ItemStack goods, boolean commit) {
        if (price <= 0 || !goods.isEmpty() && goods.getCount() > inventory.getMaxStackSize(goods)) return Result.INVALID;
        Result first = tryPayment(inventory, price, goods, commit, false);
        // A full pack may have a stack of 40 copper AND a stack of exactly two large copper.
        // For a 20-copper title only the second tender makes a free slot for the book.
        return first == Result.FULL ? tryPayment(inventory, price, goods, commit, true) : first;
    }

    private static Result tryPayment(Inventory inventory, int price, ItemStack goods, boolean commit, boolean largeFirst) {
        var staged = new SimpleContainer(inventory.items.stream().map(ItemStack::copy).toArray(ItemStack[]::new));
        Item copper = ModContent.ASURA_COPPER_COIN.get();
        Item large = ModContent.ASURA_LARGE_COPPER_COIN.get();
        Item silver = ModContent.ASURA_SILVER_COIN.get();
        // Only the final coin may overpay, by at most 99 copper.
        int due = largeFirst ? debit(staged, large, 10, price) : debit(staged, copper, 1, price);
        due = largeFirst ? debit(staged, copper, 1, due) : debit(staged, large, 10, due);
        due = debit(staged, silver, 100, due);
        if (due > 0) return Result.POOR;
        int change = -due;
        if (!staged.addItem(new ItemStack(large, change / 10)).isEmpty()
                || !staged.addItem(new ItemStack(copper, change % 10)).isEmpty()
                || !staged.addItem(goods).isEmpty()) return Result.FULL;

        if (!commit) return Result.PAID;
        for (int i = 0; i < staged.getContainerSize(); i++) {
            ItemStack after = staged.getItem(i);
            if (!ItemStack.matches(inventory.getItem(i), after)) inventory.setItem(i, after.isEmpty() ? ItemStack.EMPTY : after);
        }
        inventory.setChanged();
        return Result.PAID;
    }

    /** Consume the smallest matching stacks first so that payment can make room for the purchase. */
    private static int debit(SimpleContainer staged, Item coin, int value, int due) {
        if (due <= 0) return due;
        var plain = coin.getDefaultInstance();
        int[] slots = IntStream.range(0, staged.getContainerSize())
                .filter(i -> ItemStack.isSameItemSameComponents(staged.getItem(i), plain))
                .boxed().sorted(Comparator.comparingInt(i -> staged.getItem(i).getCount()))
                .mapToInt(Integer::intValue).toArray();
        for (int i : slots) {
            ItemStack stack = staged.getItem(i);
            int count = Math.min(stack.getCount(), Math.ceilDiv(due, value));
            stack.shrink(count);
            due -= count * value;
            if (due <= 0) break;
        }
        return due;
    }
}
