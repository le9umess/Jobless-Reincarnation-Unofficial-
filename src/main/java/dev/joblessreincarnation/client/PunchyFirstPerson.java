package dev.joblessreincarnation.client;

import dev.joblessreincarnation.client.aura.PracticeSwordRenderer;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.registry.ModContent;
import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import yesman.epicfight.api.animation.types.AttackAnimation;
import yesman.epicfight.api.client.event.EpicFightClientEventHooks;
import yesman.epicfight.client.events.engine.RenderEngine;
import yesman.epicfight.config.ClientConfig;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;

/** Coordinate first-person rendering and the local swing with the public Punchy hand owners. */
public final class PunchyFirstPerson {
    private static final PracticeSwordHands HANDS = new PracticeSwordHands();
    private static boolean registered;
    private static boolean installed;
    private static boolean practiceFrame;

    public static void install() {
        if (registered) return;
        registered = true;
        EpicFightClientEventHooks.Registry.PATCHED_ITEM.registerEvent(event ->
                event.addItemRenderer(ModContent.PRACTICE_WOODEN_SWORD.getId(), PracticeSwordRenderer::new));
        if (!ModList.get().isLoaded("punchy")) return;
        installed = true;
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, PunchyFirstPerson::tick);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, PunchyFirstPerson::beforeFrame);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, PunchyFirstPerson::afterFrame);
        NeoForge.EVENT_BUS.addListener(PunchyFirstPerson::logout);
        NeoForge.EVENT_BUS.addListener(PunchyFirstPerson::keepMainHandPriority);
    }

    // All three EF hooks read the same answer. Never query EF, handOwner or the camera from a hook.
    public static boolean drawsFirstPersonArms() {
        return installed && !practiceFrame;
    }

    public static boolean practiceModelActive() { return practiceFrame; }

    public static boolean drawPracticeArm(LocalPlayer player) {
        return installed && !practiceFrame && HANDS.vanillaArm(player, player.getInventory().selected,
                player.getMainHandItem().getItem(), player.getOffhandItem().getItem(), player.getMainArm());
    }

    private static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        practiceFrame = false;
        HANDS.clear();
    }

    private static boolean firstPerson(Minecraft client, LocalPlayer player) {
        return client.getCameraEntity() == player && client.options.getCameraType().isFirstPerson()
                && !client.gameRenderer.getMainCamera().isDetached() && player.isAlive() && !player.isSpectator();
    }

    private static void beforeFrame(RenderFrameEvent.Pre event) {
        var client = Minecraft.getInstance();
        var player = client.player;
        practiceFrame = false;
        if (!HANDS.animated()) return;
        if (player == null || client.level == null) {
            HANDS.clear();
            return;
        }
        if (!HANDS.matches(player, player.getInventory().selected, player.getMainHandItem().getItem(),
                player.getOffhandItem().getItem(), player.getMainArm())) {
            HANDS.clear();
            return;
        }
        var patch = EpicFightCapabilities.getCachedLocalPlayerPatch();
        practiceFrame = patch != null && patch.isEpicFightMode() && firstPerson(client, player)
                && acceptsModel(player);
    }

    private static void afterFrame(RenderFrameEvent.Post event) {
        practiceFrame = false;
    }

    private static boolean acceptsModel(LocalPlayer player) {
        if (!ClientConfig.enableAnimatedFirstPersonModel) return false;
        var engine = RenderEngine.getInstance();
        if (engine.getFirstPersonRenderer() == null) return false;
        var main = engine.getItemRenderer(player.getMainHandItem());
        var off = engine.getItemRenderer(player.getOffhandItem());
        return main instanceof PracticeSwordRenderer sword && sword.permitsAnimation()
                && (off == null || !off.forceVanillaFirstPerson());
    }

    private static void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        var player = client.player;
        practiceFrame = false;
        var patch = player == null || client.level == null ? null : EpicFightCapabilities.getCachedLocalPlayerPatch();
        if (patch == null || !player.isAlive() || !patch.isEpicFightMode()) {
            HANDS.clear();
            return;
        }

        var main = player.getMainHandItem();
        var off = player.getOffhandItem();
        boolean practice = main.is(ModContent.PRACTICE_WOODEN_SWORD.get());
        boolean first = practice && firstPerson(client, player);
        // Do not switch models halfway through a vanilla swing that started during re-equipping.
        boolean enabled = first && off.isEmpty() && acceptsModel(player) && (HANDS.animated() || !player.swinging);
        HANDS.update(player, player.getInventory().selected, main.getItem(), off.getItem(), player.getMainArm(),
                practice, off.isEmpty(), first, enabled, first ? PublicApi.OWNERS : null);

        // Keep the original local press and per-clip fallback for items outside the EF handover.
        boolean pressed = client.screen == null && client.options.keyAttack.isDown();
        var state = patch.getEntityState();
        Object attack = null;
        if (!HANDS.animated() && state.inaction()) {
            var animator = patch.getClientAnimator();
            var track = animator == null ? null : animator.getPlayerFor(null);
            var clip = track == null ? null : track.getRealAnimation();
            if (clip != null && clip.get() instanceof AttackAnimation) attack = clip;
        }
        if (HANDS.swing(player.tickCount, pressed, !state.inaction() && state.canBasicAttack(),
                player.isUsingItem(), attack)) player.swing(InteractionHand.MAIN_HAND, false);
    }

    private static final class PublicApi {
        static final PracticeSwordHands.Owners OWNERS = find();

        private static PracticeSwordHands.Owners find() {
            try {
                Method query = Class.forName("punchy.api.PunchyApi", false, PunchyFirstPerson.class.getClassLoader())
                        .getMethod("handOwner", boolean.class);
                return mainHand -> String.valueOf(query.invoke(null, mainHand));
            } catch (ReflectiveOperationException | SecurityException | LinkageError unavailable) {
                return null;
            }
        }
    }

    /** A learned tome fails on the client (see TomeFeedback.suppressClientUse); the press must not pass on to the off hand. */
    private static void keepMainHandPriority(InputEvent.InteractionKeyMappingTriggered event) {
        var player = Minecraft.getInstance().player;
        if (player == null || !event.isUseItem() || event.getHand() != InteractionHand.OFF_HAND) return;
        var held = player.getMainHandItem().getItem();
        for (var spell : SpellCatalog.values()) {
            if (spell.tomeItem() == held && spell.knows(player)) {
                event.setCanceled(true);
                event.setSwingHand(false);
                return;
            }
        }
    }

    private PunchyFirstPerson() {}
}
