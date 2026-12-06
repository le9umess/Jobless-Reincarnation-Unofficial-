package dev.joblessreincarnation.client.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.SpellKeys;
import dev.joblessreincarnation.registry.ModContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * "A new diary page", once, in the column vanilla advancement toasts use, so the two queue instead of overlapping.
 * A small brass HUD plate with the diary's own icon; it names the key the journal is actually bound to.
 */
final class DiaryToast implements Toast {
    private static final ResourceLocation PLATE = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "hud/plate");
    private static final int HEIGHT = 28, MINIMUM_WIDTH = 124, TEXT_X = 28;
    private static final long SHOWN_MILLIS = 5000;
    private final Component title = Component.translatable("toast.jobless_reincarnation.diary.title");
    private final Component hint = Component.translatable("toast.jobless_reincarnation.diary.hint",
            SpellKeys.JOURNAL.getTranslatedKeyMessage());
    private final ItemStack icon = ModContent.DIARY.get().getDefaultInstance();

    /** Only one waits or shows at a time, however many pages arrive together. */
    static void show(Minecraft client) {
        if (client.getToasts().getToast(DiaryToast.class, NO_TOKEN) == null) client.getToasts().addToast(new DiaryToast());
    }

    @Override
    public Visibility render(GuiGraphics graphics, ToastComponent toasts, long visibleMillis) {
        graphics.blitSprite(PLATE, 0, 0, width(), height());
        graphics.renderFakeItem(icon, 7, 6);
        var font = toasts.getMinecraft().font;
        graphics.drawString(font, title, TEXT_X, 5, 0xD2A459, true);
        graphics.drawString(font, hint, TEXT_X, 15, 0xC9C0A9, true);
        return visibleMillis >= SHOWN_MILLIS * toasts.getNotificationDisplayTimeMultiplier() ? Visibility.HIDE : Visibility.SHOW;
    }

    @Override
    public int width() {
        var font = Minecraft.getInstance().font;
        return Math.max(MINIMUM_WIDTH, TEXT_X + Math.max(font.width(title), font.width(hint)) + 8);
    }

    @Override
    public int height() { return HEIGHT; }
}
