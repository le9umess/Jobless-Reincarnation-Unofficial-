package dev.joblessreincarnation.client.omen;

import net.minecraft.client.Minecraft;
import yesman.epicfight.api.client.event.EpicFightClientEventHooks;

/** Use the existing vanilla pose and item layers for the local player's private 028 cue. */
public final class OmenGestureEpicModel {
    private OmenGestureEpicModel() {}

    public static void install() {
        EpicFightClientEventHooks.Render.VALIDATE_PLAYER_MODEL_TO_RENDER.registerEvent(event -> {
            if (!event.getShouldRender()) return;
            var game = Minecraft.getInstance();
            var player = game.player;
            if (player != null && event.getPlayerPatch().getOriginal() == player
                    && !game.options.getCameraType().isFirstPerson()
                    && OmenGestureClient.isActive(player)) {
                // This event controls only the current EF model pass. The vanilla render event stays open.
                event.setShouldRender(false);
            }
        });
    }
}
