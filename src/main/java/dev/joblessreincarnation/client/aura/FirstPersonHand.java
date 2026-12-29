package dev.joblessreincarnation.client.aura;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Tells the local player's own first-person hand apart from the same player drawn anywhere else. The game asks for it with an
 * event, and Epic Fight draws its first-person model from inside that event into the event's own buffer. The buffer alone says
 * nothing: a shader pack draws the hands into one of its own, and a player shown in a screen goes into the game's shared one.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class FirstPersonHand {
    private static @Nullable MultiBufferSource drawing;
    private static int asked;

    /** Whether the main hand is being drawn right now, into this buffer. */
    static boolean draws(MultiBufferSource buffers) {
        return drawing != null && drawing == buffers;
    }

    /** Whether a shader pack is asking for the hands a second time this frame, as it does while either holds a see-through block. */
    static boolean repeated() {
        return asked > 1 && ShaderPacks.active();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void begin(RenderHandEvent event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        drawing = event.getMultiBufferSource();
        asked++;
    }

    /** Epic Fight cancels the event once it has drawn the hand. */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    static void end(RenderHandEvent event) {
        drawing = null;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void frame(RenderFrameEvent.Pre event) {
        drawing = null;
        asked = 0;
    }

    private FirstPersonHand() {}
}
