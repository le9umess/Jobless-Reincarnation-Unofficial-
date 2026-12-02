package dev.joblessreincarnation.client.graduation;

import com.mojang.datafixers.util.Either;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderTooltipEvent;

/** The graduation amulet's two long description lines, wrapped so its tooltip stays beside the cursor. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class MigurdAmuletTooltip {
    private static final String DESCRIPTION = "tooltip.jobless_reincarnation.migurd_amulet.";

    @SubscribeEvent
    private static void gather(RenderTooltipEvent.GatherComponents event) {
        if (!event.getItemStack().is(ModContent.MIGURD_AMULET.get())) return;
        var client = Minecraft.getInstance();
        var window = client.getWindow();
        // The event does not carry the cursor; the tooltip is drawn where the mouse is.
        int mouseX = (int) (client.mouseHandler.xpos() * window.getGuiScaledWidth() / window.getScreenWidth());
        int width = AmuletTooltipWrap.width(event.getMaxWidth(), event.getScreenWidth(), mouseX);
        var font = client.font;
        var elements = event.getTooltipElements();
        for (int i = 0; i < elements.size(); i++) {
            if (!(elements.get(i).left().orElse(null) instanceof Component line)
                    || !(line.getContents() instanceof TranslatableContents contents)
                    || !contents.getKey().startsWith(DESCRIPTION)) continue;
            var wrapped = AmuletTooltipWrap.wrap(line.getString(), width, font::width,
                    (text, limit) -> font.getSplitter().splitLines(text, limit, Style.EMPTY).stream()
                            .map(FormattedText::getString).toList());
            elements.remove(i);
            for (String part : wrapped)
                elements.add(i++, Either.left(Component.literal(part).withStyle(line.getStyle())));
            i--;
        }
        event.setMaxWidth(width);
    }

    private MigurdAmuletTooltip() {}
}
