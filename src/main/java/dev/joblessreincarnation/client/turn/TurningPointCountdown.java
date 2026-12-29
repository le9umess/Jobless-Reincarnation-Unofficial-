package dev.joblessreincarnation.client.turn;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.boss.BossBarHud;
import dev.joblessreincarnation.client.music.SceneMusic;
import dev.joblessreincarnation.magic.TrainingStaffItem;
import dev.joblessreincarnation.network.TurningPointCountdownPayload;
import dev.joblessreincarnation.network.TurningPointCountdownPayload.Stage;
import dev.joblessreincarnation.registry.ModContent;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.StringUtil;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jetbrains.annotations.Nullable;

/** A personal, read-only view of the server's gathering clock, including on inventory and death screens. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class TurningPointCountdown {
    private static final String KEY = "message.jobless_reincarnation.tp1.countdown.";
    private static final int COUNTDOWN = 300, WAIT = 600, STALE = 100;
    private static final int BRASS = 0xFFE0A4, URGENT = 0xFFBE83;
    private static @Nullable Connection connection;
    private static @Nullable UUID owner;
    private static Order order = new Order();
    private static @Nullable View view;
    private static @Nullable Panel reserved;
    private static int vanillaBottom;

    // Per connection, keep only ordering and sound watermarks across a respawn, dimension change or reload.
    // A higher revision can re-present an ongoing wait to a newly respawned player.
    private static final class Order {
        private final LinkedHashSet<UUID> closed = new LinkedHashSet<>();
        private @Nullable UUID session;
        private long revision;
        private Stage stage;
        private int remaining;
        private int nextTone = 5, quiet;

        private void retire(UUID id) {
            closed.add(id);
            if (closed.size() > 32) closed.removeFirst();
        }

        boolean accept(UUID id, long rev, Stage step, int ticks) {
            if (closed.contains(id)) return false;
            boolean same = id.equals(session);
            if (same && rev <= revision) return false;
            if (step == Stage.CLEAR) {
                retire(id);
                if (same) session = null;
                return same;
            }
            if (same && (step.ordinal() < stage.ordinal() || step == stage && ticks > remaining)) return false;
            if (!same) {
                if (session != null) retire(session);
                session = id;
                nextTone = 5;
                quiet = 0;
            }
            revision = rev;
            stage = step;
            remaining = ticks;
            return true;
        }

        // Inspect the newest snapshot once per tick. Never replay a backlog of missed seconds.
        boolean tone() {
            if (quiet > 0) quiet--;
            int seconds = Math.ceilDiv(remaining, 20);
            if (session == null || stage != Stage.COUNTDOWN || seconds < 1 || seconds > nextTone) return false;
            nextTone = seconds - 1;
            if (quiet > 0) return false;
            quiet = 8;
            return true;
        }
    }

    private static final class View {
        final ClientLevel level;
        final LocalPlayer player;
        final TurningPointCountdownPayload cue;
        int age;

        View(ClientLevel level, LocalPlayer player, TurningPointCountdownPayload cue) {
            this.level = level;
            this.player = player;
            this.cue = cue;
        }

        boolean valid(Minecraft mc) {
            return mc.player == player && mc.level == level && player.level() == level
                    && connection != null && connection.isConnected() && mc.getConnection() != null
                    && mc.getConnection().getConnection() == connection && !TurningPointClient.busy();
        }
    }

    public static void receive(Connection source, TurningPointCountdownPayload p) {
        Minecraft mc = Minecraft.getInstance();
        if (!source.isConnected() || mc.getConnection() == null || mc.getConnection().getConnection() != source) return;
        if (connection != source || mc.player != null && owner != null && !owner.equals(mc.player.getUUID())) {
            reset();
            connection = source;
        }
        if (mc.player != null) owner = mc.player.getUUID();
        if (!order.accept(p.session(), p.revision(), p.stage(), p.remainingTicks())) return;
        if (p.stage() == Stage.CLEAR || mc.player == null || mc.level == null
                || mc.player.level() != mc.level || TurningPointClient.busy()) {
            dismiss();
            return;
        }
        // Keep the last measured vanilla bar boundary between consecutive one-second updates.
        reserved = null;
        view = new View(mc.level, mc.player, p);
    }

    static boolean preparing(Minecraft mc) {
        return view != null && view.valid(mc) && !view.cue.prefetchOnly()
                && SceneMusic.prepare(view.cue.stage(), view.cue.remainingTicks());
    }

    static boolean preload(Minecraft mc) {
        return view != null && view.valid(mc) && view.cue.prefetchOnly();
    }

    @SubscribeEvent
    private static void tick(ClientTickEvent.Post event) {
        if (connection != null && !connection.isConnected()) reset();
        if (view == null) return;
        Minecraft mc = Minecraft.getInstance();
        // Death and spectator status do not exclude a recipient. Only the server decides readiness.
        // Solo may spend 1200 ticks on the question and 400 surveying the camp. Party ACK is bounded at 100.
        int lease = view.cue.prefetchOnly() ? 1700 : view.cue.stage() == Stage.GATHERING ? 140 : STALE;
        if (!view.valid(mc) || (!mc.isPaused() && ++view.age > lease)) {
            dismiss();
            return;
        }
        if (order.tone() && mc.isWindowActive() && mc.getOverlay() == null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_HARP.value(),
                    view.cue.remainingTicks() <= 20 ? 1.28F : 1.05F, .14F));
        }
    }

    private record Panel(int x, int y, int width, int height, List<FormattedCharSequence> lines) {}

    private static Component label(TurningPointCountdownPayload cue) {
        if (cue.stage() == Stage.GATHERING) return Component.translatable(KEY + "pulling");
        int seconds = Math.ceilDiv(cue.remainingTicks(), 20);
        boolean waiting = cue.stage() == Stage.WAITING;
        var number = Component.literal(Integer.toString(seconds)).withColor(!waiting && seconds <= 5 ? URGENT : BRASS);
        if (waiting) {
            return Component.translatable(KEY + "waiting_count", cue.waiting(), number);
        }
        var name = StringUtil.filterText(cue.caller().getString(24));
        var line = Component.empty();
        if (!name.isBlank()) line.append(Component.literal("[" + name + "]  ").withColor(BRASS));
        return line.append(Component.translatable(KEY + "banner", number));
    }

    private static boolean spellPanel(ItemStack stack) {
        return TrainingStaffItem.isWand(stack) || stack.is(ModContent.WATER_TOME.get()) || stack.is(ModContent.AIR_TOME.get())
                || stack.is(ModContent.EARTH_TOME.get()) || stack.is(ModContent.FIRE_TOME.get())
                || stack.is(ModContent.HEALING_TOME.get()) || stack.is(ModContent.WATER_SHIELD_TOME.get())
                || stack.is(ModContent.MIRE_TOME.get()) || stack.is(ModContent.STONE_CANNON_TOME.get());
    }

    private static Panel layout(GuiGraphics gui, View current, int bossBottom) {
        var font = Minecraft.getInstance().font;
        var player = current.player;
        // ManaHud: the idle ring ends before x=44. Its expanded spell plate can reach y=95.
        boolean expanded = !player.isDeadOrDying() && !player.isSpectator()
                && (spellPanel(player.getMainHandItem()) || spellPanel(player.getUseItem()));
        int top = Math.max(expanded ? 99 : 5, bossBottom + 4);
        int width = Math.clamp(gui.guiWidth() - (top < 44 ? 96 : 20), 56, 440);
        Component text = label(current.cue);
        width = Math.min(width, font.width(text) + 22);
        var lines = font.split(text, width - 20);
        return new Panel((gui.guiWidth() - width) / 2, top, width, 9 + lines.size() * (font.lineHeight + 2), lines);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    private static void beforeHud(RenderGuiEvent.Pre event) {
        int previous = vanillaBottom;
        vanillaBottom = 0;
        reserved = null;
        Minecraft mc = Minecraft.getInstance();
        if (view == null || view.cue.stage() == Stage.GATHERING || !view.valid(mc) || mc.getOverlay() != null || mc.options.hideGui) return;
        // Before BossBarHud.beforeGui consumes reservations. Its compact rows can move below the plate.
        GuiGraphics gui = event.getGuiGraphics();
        Panel next = layout(gui, view, previous);
        int limit = gui.guiHeight() / 2 - 12; // BossBarHud's lower bound for every visible bar.
        if (next.y + next.height + 3 + 9 + 4 + 9 <= limit) {
            BossBarHud.keepClearPreGui(next.x, next.y, next.x + next.width, next.y + next.height);
            reserved = next;
        } else {
            // Do not evict a combat meter on short displays with a full spell panel or stacked
            // bosses. The boss HUD needs room for two nine-pixel rows and a four-pixel gap.
            reserved = layout(gui, view, Math.max(previous, limit));
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    private static void vanillaBoss(CustomizeGuiOverlayEvent.BossEventProgress event) {
        if (view != null && !event.isCanceled()) vanillaBottom = Math.max(vanillaBottom, event.getY() + 6);
    }

    public static void render(GuiGraphics gui, DeltaTracker delta) {
        var mc = Minecraft.getInstance();
        if (mc.screen == null && !mc.options.hideGui) draw(gui, false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    private static void menu(ScreenEvent.Render.Post event) {
        if (event.getScreen() == Minecraft.getInstance().screen) draw(event.getGuiGraphics(), true);
    }

    private static void draw(GuiGraphics gui, boolean menu) {
        var mc = Minecraft.getInstance();
        if (view == null || view.cue.stage() == Stage.GATHERING || !view.valid(mc) || mc.getOverlay() != null) return;
        if (reserved == null && !menu) return;
        Panel plate = reserved != null ? reserved : layout(gui, view, vanillaBottom);
        // If a new vanilla boss row just appeared, reserve under it on the next frame instead of painting over it.
        if (plate.y < vanillaBottom + 3) return;
        int x = plate.x, y = plate.y, right = x + plate.width, bottom = y + plate.height;
        var cue = view.cue;
        int limit = cue.stage() == Stage.WAITING ? WAIT : COUNTDOWN;
        int filled = cue.stage() == Stage.GATHERING ? plate.width
                : Math.clamp(Math.round(plate.width * (float)cue.remainingTicks() / limit), 0, plate.width);
        int accent = cue.stage() == Stage.COUNTDOWN && cue.remainingTicks() <= 100 ? URGENT : BRASS;
        gui.pose().pushPose();
        try {
            if (menu) gui.pose().translate(0, 0, 400);
            gui.fillGradient(x, y, right, bottom, 0xF01D1822, 0xF7100F17);
            gui.fill(x, y, right, y + 1, 0xFF9D8056);
            gui.fill(x, bottom - 2, x + filled, bottom, 0xFF000000 | accent);
            int lineY = y + 4;
            for (var line : plate.lines) {
                gui.drawCenteredString(mc.font, line, gui.guiWidth() / 2, lineY, 0xFFF8EC);
                lineY += mc.font.lineHeight + 2;
            }
        } finally {
            gui.pose().popPose();
        }
    }

    private static void dismiss() {
        view = null;
        reserved = null;
        vanillaBottom = 0;
    }

    private static void reset() {
        dismiss();
        connection = null;
        owner = null;
        order = new Order();
    }

    @SubscribeEvent private static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        if (e.getConnection() == null || connection == e.getConnection()) reset();
    }
    @SubscribeEvent private static void clone(ClientPlayerNetworkEvent.Clone e) {
        if (view != null && view.player == e.getOldPlayer()) dismiss();
    }
    @SubscribeEvent private static void unload(LevelEvent.Unload e) {
        if (e.getLevel().isClientSide() && view != null && e.getLevel() == view.level) dismiss();
    }

    @EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
    static final class Reload {
        @SubscribeEvent private static void register(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) manager -> {
                // A reload invalidates text layout and decoded audio, not the server's one-shot handoff.
                // Keep the original owner, order, expiry and tone watermark. Reflow on the next draw.
                reserved = null;
                vanillaBottom = 0;
            });
        }
    }

    private TurningPointCountdown() {}
}
