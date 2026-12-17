package dev.joblessreincarnation.roa.market;

import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import dev.joblessreincarnation.worldgen.roa.RoaResidents;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.WrittenBookContent;

/** Per-player conversation on the existing, authenticated city residents. No global shop selection or stock. */
public final class RoaMarket {
    // The adult outside the bookshop frontage, not the lectern, a loot barrel or a nearby child.
    static final String BOOKSELLER = "city/r1_c3/square_03";
    static final String GATEKEEPER = "city/r2_c2/mansion_01";
    private static final String DIALOGUE = "dialogue.jobless_reincarnation.roa.";
    private static final String SHOP = DIALOGUE + "shop.";
    private static final String BOOK = "book.jobless_reincarnation.roa.";

    private RoaMarket() {}

    /** Also usable by the arrival sequence before the player has walked into conversational range. */
    public static boolean ownsSlot(ServerPlayer player, TownsfolkEntity resident) {
        return player.level() == resident.level() && RoaCoins.available(player) && RoaResidents.ownsSlot(resident);
    }

    private static boolean canTalk(ServerPlayer player, TownsfolkEntity resident) {
        return ownsSlot(player, resident) && NpcDialogues.validSpeaker(player, resident);
    }

    static String dialogueKey(String slot, boolean tutor) {
        return DIALOGUE + slot.substring(slot.lastIndexOf('/') + 1) + (tutor && GATEKEEPER.equals(slot) ? ".tutor" : "");
    }

    public static boolean talk(ServerPlayer player, TownsfolkEntity resident, boolean tutor) {
        if (!canTalk(player, resident)) return false;
        Component greeting = Component.translatable(dialogueKey(resident.slot(), tutor));
        if (BOOKSELLER.equals(resident.slot())) {
            sections(player, resident, List.of(greeting, Component.translatable(SHOP + "offer")));
        } else {
            NpcDialogues.say(player, resident, greeting);
        }
        return true;
    }

    private static void sections(ServerPlayer player, TownsfolkEntity seller, List<Component> lines) {
        var choices = new ArrayList<Option>();
        choices.add(new Option(Component.translatable(SHOP + "books"), () -> catalog(player, seller, true)));
        choices.add(new Option(Component.translatable(SHOP + "supplies"), () -> catalog(player, seller, false)));
        if (dev.joblessreincarnation.roa.RoaStudy.read(player).wroteLedger())
            choices.add(new Option(Component.translatable("dialogue.jobless_reincarnation.roa_event.read_ledger"),
                    () -> read(player, seller, "eris_ledger")));
        choices.add(new Option(Component.translatable("dialogue.jobless_reincarnation.roa_event.languages"),
                () -> read(player, seller, "languages")));
        NpcDialogues.show(player, seller, lines, choices.toArray(Option[]::new));
    }

    private static void read(ServerPlayer player, TownsfolkEntity seller, String id) {
        if (!BOOKSELLER.equals(seller.slot()) || !canTalk(player, seller)) return;
        var prefix = BOOK + id + ".";
        NpcDialogues.show(player, seller, List.of(Component.translatable(prefix + "title"),
                Component.translatable(prefix + "1"), Component.translatable(prefix + "2")),
                new Option(Component.translatable(SHOP + "back"),
                        () -> sections(player, seller, List.of(Component.translatable(SHOP + "offer")))));
    }

    private static void catalog(ServerPlayer player, TownsfolkEntity seller, boolean books) {
        var options = new ArrayList<Option>();
        for (Product product : Product.values()) {
            if (product.book() != books) continue;
            Component label = product.nameComponent().copy().append(" · ")
                    .append(Component.translatable("item.jobless_reincarnation.asura_copper_coin"))
                    .append(" ×" + product.copper);
            options.add(new Option(label, () -> confirm(player, seller, product)));
        }
        options.add(new Option(Component.translatable(SHOP + "back"),
                () -> sections(player, seller, List.of(Component.translatable(SHOP + "offer")))));
        NpcDialogues.say(player, seller, Component.translatable(SHOP + (books ? "books" : "supplies")),
                options.toArray(Option[]::new));
    }

    private static void confirm(ServerPlayer player, TownsfolkEntity seller, Product product) {
        // NpcDialogues consumes each session revision once. Back is the default, even if the user holds Enter.
        NpcDialogues.say(player, seller, Component.translatable(SHOP + "confirm", product.nameComponent(), product.copper),
                new Option(Component.translatable(SHOP + "back"), () -> catalog(player, seller, product.book())),
                new Option(Component.translatable(SHOP + "yes"), () -> buy(player, seller, product)));
    }

    private static void buy(ServerPlayer player, TownsfolkEntity seller, Product product) {
        if (!BOOKSELLER.equals(seller.slot()) || !canTalk(player, seller)) return;
        switch (RoaCoins.purchase(player, product.copper, product.stack())) {
            case PAID -> sections(player, seller, List.of(Component.translatable(SHOP + "bought", product.nameComponent())));
            case POOR -> sections(player, seller, List.of(Component.translatable(SHOP + "poor")));
            case FULL -> sections(player, seller, List.of(Component.translatable(SHOP + "full")));
            case INVALID -> { /* The session has closed. */ }
        }
    }

    // Open-shelf titles from the Roa catalog. The locked seven-gold Plant Dictionary is for display only.
    enum Product {
        ARITHMETIC("arithmetic", "Fittoa Merchant Arithmetic", 20),
        PRIMER("primer", "Human Tongue Primer", 10),
        TRAVEL("travel", "Regional Travel Notes", 30),
        PAPER("paper_bundle", "", 2),
        INK("ink_sac", "", 2);

        final String id, title;
        final int copper;

        Product(String id, String title, int copper) {
            this.id = id;
            this.title = title;
            this.copper = copper;
        }

        boolean book() { return !title.isEmpty(); }

        Component nameComponent() {
            return Component.translatable(book() ? BOOK + id + ".title" : SHOP + "item." + id);
        }

        ItemStack stack() {
            if (this == PAPER) return new ItemStack(Items.PAPER, 4);
            if (this == INK) return new ItemStack(Items.INK_SAC);
            String key = BOOK + id + ".";
            ItemStack result = new ItemStack(Items.WRITTEN_BOOK);
            result.set(DataComponents.ITEM_NAME, nameComponent());
            result.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(
                    Filterable.passThrough(title), "Roa Bookshop", 0,
                    List.of(Filterable.passThrough(Component.translatable(key + "1")),
                            Filterable.passThrough(Component.translatable(key + "2")),
                            Filterable.passThrough(Component.translatable(key + "3"))), true));
            return result;
        }
    }
}
