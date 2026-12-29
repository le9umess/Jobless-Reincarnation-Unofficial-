package dev.joblessreincarnation.client.turn;

import dev.joblessreincarnation.client.StaffInput;
import dev.joblessreincarnation.client.SpellKeys;
import dev.joblessreincarnation.client.combat.StaffAim;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ToggleKeyMapping;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.common.NeoForge;
import yesman.epicfight.api.client.camera.EpicFightCameraAPI;
import yesman.epicfight.api.client.event.EpicFightClientEventHooks;
import yesman.epicfight.api.event.EpicFightEventHooks;
import yesman.epicfight.client.events.engine.ControlEngine;
import yesman.epicfight.client.input.EpicFightKeyMappings;

/** Local gameplay mappings only. Playback controls, mouse look and pause belong to their existing owners. */
public final class TurningPointInput {
    private static boolean entered;

    /** Called once by the Dist.CLIENT entry point, never by the common mod constructor. */
    public static void install() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(EventPriority.HIGHEST, TurningPointInput::beforeTick);
        bus.addListener(EventPriority.HIGHEST, TurningPointInput::interaction);
        bus.addListener(EventPriority.LOWEST, TurningPointInput::movement);
        bus.addListener(EventPriority.HIGHEST, TurningPointInput::scroll);
        bus.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> exit());
        bus.addListener((ClientPlayerNetworkEvent.Clone e) -> exit());
        EpicFightClientEventHooks.Camera.LOCK_ON_START.registerEvent(e -> {
            if (TurningPointClient.busy()) e.cancel();
        });
        // The integrated server shares this EF hook. Check the client player type first.
        EpicFightEventHooks.Player.CAST_SKILL.registerEvent(e -> {
            if (e.getPlayerPatch().getOriginal() instanceof LocalPlayer local
                    && local == Minecraft.getInstance().player && TurningPointClient.busy()) e.cancel();
        });
    }

    public static void enter() {
        if (entered) return;
        var game = Minecraft.getInstance();
        if (game.player == null) return;
        entered = true;
        StaffInput.sceneBoundary(true);
        StaffAim.reset();
        var camera = EpicFightCameraAPI.getInstance();
        if (camera.isLockingOnTarget()) camera.setLockOn(false);
        if (game.gameMode != null && game.gameMode.isDestroying()) game.gameMode.stopDestroyBlock();
        clearGameplay(game);
    }

    public static void exit() {
        if (!entered) return;
        entered = false;
        StaffAim.reset();
        StaffInput.sceneBoundary(false);
        clearGameplay(Minecraft.getInstance());
    }

    private static void beforeTick(ClientTickEvent.Pre event) {
        if (!TurningPointClient.busy()) { exit(); return; }
        var game = Minecraft.getInstance();
        if (game.player == null) { exit(); return; }
        if (!entered) enter();
        else clearGameplay(game);
    }

    private static void discard(KeyMapping key) {
        while (key.consumeClick()) { }
        // Toggle crouch/sprint ignore a normal key-up. Toggle off just this mapping.
        if (key instanceof ToggleKeyMapping && key.isDown()) key.setDown(true);
        key.setDown(false);
    }

    private static void clearGameplay(Minecraft game) {
        var keys = game.options;
        discard(keys.keyAttack);
        discard(keys.keyUse);
        discard(keys.keyPickItem);
        discard(keys.keyDrop);
        discard(keys.keySwapOffhand);
        discard(keys.keyInventory);
        discard(keys.keyUp);
        discard(keys.keyDown);
        discard(keys.keyLeft);
        discard(keys.keyRight);
        discard(keys.keyJump);
        discard(keys.keySprint);
        discard(keys.keyShift);
        for (var key : keys.keyHotbarSlots) discard(key);
        discard(SpellKeys.JOURNAL);
        discard(SpellKeys.CYCLE);
        discard(SpellKeys.DISMISS);
        discard(EpicFightKeyMappings.ATTACK);
        discard(EpicFightKeyMappings.GUARD);
        discard(EpicFightKeyMappings.DODGE);
        discard(EpicFightKeyMappings.MOVER_SKILL);
        discard(EpicFightKeyMappings.WEAPON_INNATE_SKILL);
        discard(EpicFightKeyMappings.SWITCH_MODE);
        discard(EpicFightKeyMappings.LOCK_ON);
        discard(EpicFightKeyMappings.SKILL_EDIT);
        discard(EpicFightKeyMappings.OPEN_EMOTE_WHEEL);
        var control = ControlEngine.getInstance();
        if (control != null) control.releaseAllServedKeys();
    }

    private static void movement(MovementInputUpdateEvent event) {
        if (!TurningPointClient.busy() || event.getEntity() != Minecraft.getInstance().player) return;
        var input = event.getInput();
        input.leftImpulse = input.forwardImpulse = 0;
        input.up = input.down = input.left = input.right = false;
        input.jumping = input.shiftKeyDown = false;
    }

    private static void interaction(InputEvent.InteractionKeyMappingTriggered event) {
        if (!TurningPointClient.busy()) return;
        event.setSwingHand(false);
        event.setCanceled(true);
    }

    private static void scroll(InputEvent.MouseScrollingEvent event) {
        if (TurningPointClient.busy() && Minecraft.getInstance().screen == null) event.setCanceled(true);
    }

    private TurningPointInput() {}
}
