package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.io.IOException;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** Private handovers at the village. The dialogue owns the speaker, range and current turn. */
public final class MigurdGifts {
    private MigurdGifts() {}

    public static MigurdProgress blade(ServerPlayer p, MigurdProgress snapshot) throws IOException {
        return handOverBlade(p, snapshot).progress();
    }

    // Refusal (e.g. a cursor stack) is retryable but must not be described as a full bag.
    record Delivery(MigurdProgress progress, boolean full) {}

    static Delivery handOverBlade(ServerPlayer p, MigurdProgress snapshot) throws IOException {
        if (!snapshot.canClaimBlade() || !snapshot.belongsTo(p)) return new Delivery(snapshot, false);
        return attempt(p, snapshot, Gift.BLADE, 0L, () -> snapshot.claimBlade(p));
    }

    public static MigurdProgress meal(ServerPlayer p, MigurdProgress snapshot) throws IOException {
        return serve(p, snapshot).progress();
    }

    static Delivery serve(ServerPlayer p, MigurdProgress snapshot) throws IOException {
        if (!snapshot.belongsTo(p)) return new Delivery(snapshot, false);
        long today = Math.floorDiv(p.serverLevel().getDayTime(), 24_000L);
        return attempt(p, snapshot, Gift.MEAL, today, () -> snapshot.claimMeal(p));
    }

    enum Gift { BLADE, MEAL }

    @FunctionalInterface
    interface Receipt {
        MigurdProgress commit() throws IOException;
    }

    /**
     * One real slot, one synchronous receipt. Keep the live bag unchanged until the original
     * checkpoint wins the compare-and-publish. Both claims recheck the trip and the shore.
     * As in the market, never call add(), route to equipment, use the cursor or drop an item.
     */
    static MigurdProgress deliver(ServerPlayer p, MigurdProgress snapshot, Gift gift,
                                  long today, Receipt receipt) throws IOException {
        return attempt(p, snapshot, gift, today, receipt).progress();
    }

    static Delivery attempt(ServerPlayer p, MigurdProgress snapshot, Gift gift,
                            long today, Receipt receipt) throws IOException {
        if (!p.serverLevel().getServer().isSameThread() || !snapshot.player().equals(p.getUUID())
                || !p.isAlive() || p.isRemoved() || p.isSpectator() || p.isUsingItem()
                || p.containerMenu != p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty()) return new Delivery(snapshot, false);

        if (gift == Gift.BLADE ? !snapshot.canClaimBlade()
                : !snapshot.canMeal(today)) return new Delivery(snapshot, false);

        var stack = new ItemStack(gift == Gift.BLADE
                ? ModContent.ROWIN_CURVED_BLADE.get() : DemonSupplies.get("cooked_tortoise_meat"));
        var bag = p.getInventory();
        if (stack.isEmpty() || stack.getCount() != 1 || bag.getMaxStackSize(stack) < 1)
            return new Delivery(snapshot, false);
        int slot = room(bag, stack);
        if (slot < 0) return new Delivery(snapshot, true);

        // Stage the complete replacement before touching the ledger. Never grow a live stack
        // or mark a dirty slot if saving is refused, stale or interrupted.
        var prior = bag.items.get(slot);
        var after = prior.isEmpty() ? stack : prior.copyWithCount(prior.getCount() + 1);
        var next = receipt.commit();
        if (next == null || snapshot.equals(next)) return new Delivery(snapshot, false);

        // No further disk reads, allocation, search or callback before the reserved slot is filled.
        // On the server thread claimBlade/claimMeal cannot interleave with a menu click or tick.
        bag.items.set(slot, after);
        bag.setChanged();
        p.inventoryMenu.broadcastChanges();
        return new Delivery(next, false);
    }

    static int room(Inventory bag, ItemStack one) {
        int free = -1;
        if (one.isEmpty() || one.getCount() != 1 || bag.getMaxStackSize(one) < 1) return free;
        for (int i = 0; i < bag.items.size(); i++) {
            var old = bag.items.get(i);
            if (old.isEmpty()) {
                if (free < 0) free = i;
            } else if (one.isStackable() && ItemStack.isSameItemSameComponents(old, one)
                    && old.getCount() < bag.getMaxStackSize(old)) {
                return i;
            }
        }
        return free;
    }
}
