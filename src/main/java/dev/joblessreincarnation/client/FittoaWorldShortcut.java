package dev.joblessreincarnation.client;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.buena.VillageAbsence;
import java.util.concurrent.CompletionException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.jetbrains.annotations.Nullable;

/** Open vanilla's creation form with defaults for this one explicit shortcut. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class FittoaWorldShortcut {
    private static final String PREFIX = "screen.jobless_reincarnation.no_village.";
    static final Component LABEL = Component.translatable(PREFIX + "new_fittoa_button");
    private static final Component EXPLANATION = Component.translatable(PREFIX + "new_fittoa_tooltip");
    private static final ResourceKey<WorldPreset> PRESET = ResourceKey.create(Registries.WORLD_PRESET, VillageAbsence.FITTOA);

    // openFresh loads the fresh world's registries and opens its form synchronously on the client thread.
    // Scope this request to that call, even when another mod vetoes or replaces its screen.
    private record Draft(long seed, Screen back) {}
    private static @Nullable Draft opening;

    static boolean available() {
        Minecraft client = Minecraft.getInstance();
        return client.isSingleplayer() && client.level != null && client.player != null
                && client.player.isAlive() && !client.player.isSpectator() && VillageAbsence.offersPreset(client.player);
    }

    static Button button(Screen journal, int x, int y, int width) {
        return Button.builder(LABEL, ignored -> confirm(journal)).bounds(x, y, width, 20)
                .tooltip(Tooltip.create(EXPLANATION)).build();
    }

    private static void confirm(Screen journal) {
        Minecraft client = Minecraft.getInstance();
        if (client.screen != journal || !available()) return;
        var server = client.getSingleplayerServer();
        var owner = client.player;
        client.setScreen(new ConfirmScreen(proceed -> {
            if (client.player != owner || client.getSingleplayerServer() != server || client.level == null) return;
            if (!proceed || !available()) {
                client.setScreen(journal);
                return;
            }
            long seed = server.getWorldData().worldGenOptions().seed();
            client.level.disconnect();
            client.disconnect(new GenericMessageScreen(Component.translatable("menu.savingLevel")));
            var worlds = new SelectWorldScreen(new TitleScreen());
            opening = new Draft(seed, worlds);
            try {
                CreateWorldScreen.openFresh(client, worlds);
            } catch (CompletionException failure) {
                JoblessReincarnation.LOGGER.error("Cannot prepare the Fittoa world creation screen", failure);
                client.setScreen(unavailable(client, worlds));
            } finally {
                opening = null;
            }
        }, LABEL, EXPLANATION, LABEL, CommonComponents.GUI_CANCEL));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void prepare(ScreenEvent.Opening event) {
        Draft draft = opening;
        if (draft == null || !(event.getNewScreen() instanceof CreateWorldScreen screen)) return;
        // Set the seed before Game/World tab widgets are initialized so the editable text matches the seed in WorldOptions.
        var state = screen.getUiState();
        var preset = state.getNormalPresetList().stream()
                .filter(entry -> entry.preset() != null && entry.preset().is(PRESET)).findFirst();
        if (preset.isEmpty()) {
            event.setNewScreen(unavailable(Minecraft.getInstance(), draft.back()));
            return;
        }
        state.setWorldType(preset.get());
        state.setSeed(Long.toString(draft.seed()));
    }

    private static Screen unavailable(Minecraft client, Screen worlds) {
        return new AlertScreen(() -> client.setScreen(worlds), LABEL, Component.translatable(PREFIX + "unavailable"));
    }

    private FittoaWorldShortcut() {}
}
