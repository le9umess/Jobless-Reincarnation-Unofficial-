package dev.joblessreincarnation.client.turn;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.music.SceneMusic;
import dev.joblessreincarnation.client.omen.TurningPointOmenRenderer;
import dev.joblessreincarnation.network.TurningPointActionPayload;
import dev.joblessreincarnation.network.TurningPointActionPayload.Action;
import dev.joblessreincarnation.network.TurningPointOmenPayload;
import dev.joblessreincarnation.network.TurningPointPayload;
import dev.joblessreincarnation.network.TurningPointPayload.Stage;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.TurningPointScript;
import java.util.LinkedHashSet;
import java.util.UUID;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/** Only the viewing client holds presentation state. Gameplay decisions stay on the logical server. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class TurningPointClient {
    public record Frame(TurningPointPayload cue, float age, boolean dimmed) {}
    private static final ResourceLocation MANA = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "mana");
    private static final ResourceLocation RECALL = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "spell_recall");
    private static @Nullable View live;
    private static boolean reduced;
    // Keep the last accepted revision after a local watchdog expires. Only an authoritative
    // CLEAR or a retired owner closes that session to subsequent, newer server cues.
    private static @Nullable TurningPointPayload latest;
    private static final LinkedHashSet<UUID> retired = new LinkedHashSet<>();

    private static final class View {
        final LocalPlayer player;
        final ClientLevel level;
        final Connection connection;
        final TurningPointClock clock = new TurningPointClock();
        TurningPointPayload cue;
        TurningPointPayload curtain;
        int lastSound = -1;
        private @Nullable Vec3 diarySeat;
        private float diaryYaw, diaryPitch;
        private int diarySlot;

        View(LocalPlayer viewer, ClientLevel world, Connection connection, TurningPointPayload initial) {
            this.player = viewer;
            this.level = world;
            this.connection = connection;
            sync(initial);
        }

        boolean valid(Minecraft mc) {
            return mc.level == level && mc.player == player && player.level() == level && player.isAlive()
                    && !player.isRemoved() && mc.getConnection() != null
                    && mc.getConnection().getConnection() == connection && connection.isConnected();
        }

        void sync(TurningPointPayload next) {
            if (cue != null && cue.stage() != next.stage()) lastSound = -1;
            clock.sync(next.stage(), next.elapsed());
            cue = next;
            // This is only a frame for the existing opaque backdrop. Never use it for actions.
            curtain = next.stage() == Stage.CROSSING ? next : TurningPointPayload.personal(
                    next.session(), next.revision(), Stage.CROSSING, 0, next.gameTime());
        }

        // This check runs in the GUI pass after the terrain has rendered. ViewArea uses a
        // modulo grid: a "compiled" slot before the camera follows a far jump can still be Roa.
        boolean ready(Minecraft mc) {
            if (mc.screen != null || mc.getOverlay() != null || mc.isPaused() || mc.gameMode == null
                    || mc.getCameraEntity() != player || player.isSleeping()) return false;
            var camera = mc.gameRenderer.getMainCamera();
            if (!camera.isInitialized() || camera.getEntity() != player
                    || camera.getPosition().distanceToSqr(player.getEyePosition()) > 12 * 12) return false;
            BlockPos floor = BlockPos.containing(player.getX(), player.getY() - .01, player.getZ());
            var chunks = level.getChunkSource();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    // ClientLevel.hasChunk returns true even for absent terrain. Do not request
                    // a placeholder, require simulation, or insist off-screen sections render.
                    if (chunks.getChunk((floor.getX() >> 4) + dx, (floor.getZ() >> 4) + dz,
                            ChunkStatus.FULL, false) == null) return false;
                }
            }
            return mc.levelRenderer.isSectionCompiled(floor);
        }

        // Only the hand already holding the journal at reveal. Once the player
        // acts we never hide it again. WAKE is interactive, not a longer input lock.
        void frameDiary() {
            if (!player.getMainHandItem().is(ModContent.DIARY.get())) return;
            diarySeat = player.position();
            diaryYaw = player.getYRot();
            diaryPitch = player.getXRot();
            diarySlot = player.getInventory().selected;
        }

        boolean restingDiary(Minecraft mc) {
            if (diarySeat == null) return false;
            if (!clock.revealed() || !valid(mc) || mc.screen != null || mc.getOverlay() != null
                    || mc.getCameraEntity() != player || !mc.options.getCameraType().isFirstPerson()
                    || player.hurtTime > 0 || player.isUsingItem() || player.swinging
                    || player.getInventory().selected != diarySlot || !player.getMainHandItem().is(ModContent.DIARY.get())
                    || mc.options.keyAttack.isDown() || mc.options.keyUse.isDown()
                    || player.position().distanceToSqr(diarySeat) > .0001
                    || Math.abs(Mth.wrapDegrees(player.getYRot() - diaryYaw)) > .1F
                    || Math.abs(player.getXRot() - diaryPitch) > .1F) diarySeat = null;
            return diarySeat != null;
        }

        void sound(int at, int now, SoundEvent event, float volume, float pitch) {
            if (lastSound < at && at <= now && now - at < 5)
                Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, volume));
        }

        void sounds(int age) {
            if (clock.skipped() || age <= lastSound) return;
            if (cue.stage() == Stage.OUTSIDE) {
                sound(16, age, SoundEvents.PLAYER_ATTACK_SWEEP, .55F, 1.25F);
                sound(46, age, SoundEvents.ANVIL_LAND, .36F, 1.6F);
                sound(TurningPointEffects.CORE_ESCALATE_TICK, age, SoundEvents.BEACON_AMBIENT, .4F, .58F);
                sound(TurningPointEffects.RUPTURE_TICK, age, SoundEvents.LIGHTNING_BOLT_THUNDER, .4F, .82F);
                sound(TurningPointEffects.WAVE_START_TICK, age, SoundEvents.PORTAL_TRAVEL, .18F, .75F);
            }
            lastSound = age;
        }
    }

    public static void receive(Connection source, TurningPointPayload packet) {
        var mc = Minecraft.getInstance();
        if (!source.isConnected() || mc.getConnection() == null || mc.getConnection().getConnection() != source) return;
        if (live != null && !live.valid(mc)) clear();
        if (retired.contains(packet.session())) return;
        boolean same = latest != null && latest.session().equals(packet.session());
        if (packet.stage() == Stage.CLEAR) {
            if (!same) retire(packet.session());
            else if (packet.revision() >= latest.revision()) clear();
            return;
        }
        if (mc.level == null || mc.level.dimension() != Level.OVERWORLD || mc.player == null
                || mc.player.level() != mc.level || !mc.player.isAlive() || mc.player.isRemoved()) return;
        if (same) {
            if (packet.revision() <= latest.revision() || packet.stage().ordinal() < latest.stage().ordinal()) return;
        } else if (latest != null) {
            if (packet.gameTime() < latest.gameTime()) return;
            clear();
        }
        latest = packet;
        var previous = live == null ? null : live.cue;
        if (live == null) live = new View(mc.player, mc.level, source, packet);
        else live.sync(packet);
        if (packet.stage() == Stage.OUTSIDE && previous == null) {
            TurningPointOmenRenderer.handlePayload(TurningPointOmenPayload.start(
                    Math.min(TurningPointOmenPayload.MAX_HOLD_TICKS, packet.duration()), packet.focus()));
        } else if (packet.stage() != Stage.OUTSIDE && previous != null && previous.stage() == Stage.OUTSIDE) {
            TurningPointOmenRenderer.clear();
        }
        if (busy()) TurningPointInput.enter();
        else TurningPointInput.exit();
    }

    public static @Nullable Frame frame(float partialTick) {
        var view = live;
        if (view == null || view.clock.hidden() || !view.valid(Minecraft.getInstance())) return null;
        var clock = view.clock;
        TurningPointPayload picture = clock.crossing() || clock.awaitingTerrain() ? view.curtain : view.cue;
        return new Frame(picture, clock.pictureAge(Mth.clamp(partialTick, 0.0F, 1.0F)), reduced);
    }

    /** Never infer sound from frame(): a hidden skip still owns silence until the server moves on. */
    public static SceneMusic music() {
        var mc = Minecraft.getInstance();
        var view = live;
        if (view != null && view.valid(mc)) return view.clock.music();
        var cue = SceneMusic.of(Stage.CLEAR, 0, false, false,
                TurningPointOmenRenderer.active(), TurningPointCountdown.preparing(mc));
        return cue == SceneMusic.NORMAL && TurningPointCountdown.preload(mc) ? SceneMusic.PRELOAD : cue;
    }

    public static boolean busy() {
        var view = live;
        return view != null && view.valid(Minecraft.getInstance()) && view.clock.busy();
    }

    /** No global HUD, options, chat history or inventory state changes. A skip, cut,
     * disconnect or world replacement immediately releases these render-only filters. */
    private static boolean coveringView() {
        var view = live;
        return view != null && view.clock.busy() && !view.clock.hidden() && view.valid(Minecraft.getInstance());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hand(RenderHandEvent event) {
        if (coveringView() || (live != null && event.getHand() == InteractionHand.MAIN_HAND
                && event.getItemStack().is(ModContent.DIARY.get()) && live.restingDiary(Minecraft.getInstance())))
            event.setCanceled(true);
    }

    @SubscribeEvent public static void nametag(RenderNameTagEvent event) {
        if (coveringView() && live.cue.stage() == Stage.OUTSIDE
                && event.getEntity() instanceof net.minecraft.world.entity.player.Player p && p != live.player)
            event.setCanRender(TriState.FALSE);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void layers(RenderGuiLayerEvent.Pre event) {
        if (!coveringView()) return;
        var id = event.getName();
        if (id.equals(VanillaGuiLayers.CROSSHAIR) || id.equals(MANA) || id.equals(RECALL)
                || id.equals(VanillaGuiLayers.CHAT) && live.cue.stage() == Stage.OUTSIDE
                        && Minecraft.getInstance().screen == null) event.setCanceled(true);
    }

    public static void skip() {
        var current = frame(0);
        if (current == null || current.cue.stage() != Stage.DREAM && current.cue.stage() != Stage.OUTSIDE) return;
        live.clock.skip();
        TurningPointOmenRenderer.clear();
        send(current.cue, Action.SKIP);
    }

    public static void advance() {
        var current = frame(0);
        if (current != null && current.cue.stage() == Stage.DREAM && TurningPointScript.canAdvance((int) current.age))
            send(current.cue, Action.NEXT);
    }

    private static void send(TurningPointPayload cue, Action action) {
        PacketDistributor.sendToServer(new TurningPointActionPayload(cue.session(), cue.revision(), action));
    }

    public static void toggleDimmed() {
        if (busy()) reduced = !reduced;
    }

    public static void render(GuiGraphics gui, DeltaTracker delta) {
        var mc = Minecraft.getInstance();
        var view = live;
        if (view == null || !view.valid(mc)) return;
        if (view.clock.awaitingTerrain() && view.ready(mc) && view.clock.reveal()) {
            // A presentation receipt only. Server-side teleport and safe landing checks precede WAKE.
            TurningPointInput.exit();
            view.frameDiary();
            send(view.cue, Action.REVEALED);
        }
        var current = frame(delta.getGameTimeDeltaPartialTick(false));
        if (current == null) return;
        TurningPointEffects.renderBackdrop(gui, current);
        TurningPointHud.render(gui, current);
        if (view.clock.waiting() && !mc.options.hideGui && mc.screen == null && mc.getOverlay() == null) {
            gui.drawCenteredString(mc.font, Component.translatable("message.jobless_reincarnation.tp1.wait"),
                    gui.guiWidth() / 2, gui.guiHeight() * 3 / 4, 0xFFE0A2);
        }
    }

    @SubscribeEvent private static void tick(ClientTickEvent.Post e) {
        var view = live;
        if (view == null) return;
        var mc = Minecraft.getInstance();
        if (!view.valid(mc)) { clear(); return; }
        if (view.clock.expiredAfterTick(mc.isPaused())) {
            boolean timeout = view.clock.awaitingTerrain();
            if (view.clock.revealed()) clear();
            else release();
            if (timeout) send(view.cue, Action.REVEAL_TIMEOUT);
            return;
        }
        if (view.clock.revealed()) view.restingDiary(mc);
        if (!mc.isPaused()) view.sounds(view.clock.age());
    }

    private static void release() {
        if (live != null && live.cue.stage() == Stage.OUTSIDE) TurningPointOmenRenderer.clear();
        live = null;
        TurningPointInput.exit();
    }

    private static void retire(UUID id) {
        retired.add(id);
        if (retired.size() > 16) retired.removeFirst();
    }

    private static void clear() {
        if (latest != null) retire(latest.session());
        latest = null;
        release();
    }

    @SubscribeEvent private static void logout(ClientPlayerNetworkEvent.LoggingOut e) { clear(); retired.clear(); }
    @SubscribeEvent private static void respawn(ClientPlayerNetworkEvent.Clone e) { clear(); }
    @SubscribeEvent private static void unload(LevelEvent.Unload e) {
        if (e.getLevel().isClientSide() && live != null && e.getLevel() == live.level) clear();
    }
    private TurningPointClient() {}
}
