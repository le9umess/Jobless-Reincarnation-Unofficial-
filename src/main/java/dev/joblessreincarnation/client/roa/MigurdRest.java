package dev.joblessreincarnation.client.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.omen.RoaYearsClient;
import dev.joblessreincarnation.client.turn.TurningPointClient;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import java.util.LinkedHashSet;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import org.jetbrains.annotations.Nullable;

/** Private overnight cut. The meal has already been committed by the server. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class MigurdRest {
    private static final Notices notices = new Notices();
    private static @Nullable View view;

    private MigurdRest() {}

    /** Called only after the private dialogue client has bound its current owner and dimension. */
    public static boolean receive(NpcDialoguePayload message, boolean closingAnswer) {
        var game = Minecraft.getInstance();
        return notices.route(message, page -> {
            LocalPlayer player = game.player;
            if (player == null) return;
            if (view == null && eligible(game, player) && (game.screen == null || closingAnswer)) {
                var fade = new Fade(Util.getMillis(), game.screen != null);
                view = new View(player, game.level, game.screen, fade, new Cut(fade, page));
            } else {
                player.displayClientMessage(page, false);
            }
        });
    }

    public static void clear() {
        view = null;
        notices.seen.clear();
    }

    private record View(LocalPlayer player, ClientLevel level, @Nullable Screen closing, Fade fade, Cut cut) {}

    private static boolean active(Minecraft game, View current) {
        return game.level == current.level && eligible(game, current.player)
                && (game.screen == null || game.screen == current.closing);
    }

    private static void deliver(Minecraft game, View current, Component line) {
        if (game.player == current.player) current.player.displayClientMessage(line, false);
    }

    private static boolean eligible(Minecraft game, LocalPlayer player) {
        return game.level != null && game.player == player && player.level() == game.level
                && player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.isSleeping()
                && game.getConnection() == player.connection && player.connection.getConnection().isConnected()
                && game.getOverlay() == null && !game.options.hideGui && !game.options.hideLightningFlash().get()
                && !RoaYearsClient.active() && !TurningPointClient.busy();
    }

    /** Catch aborts such as F1 hideGui when vanilla skips RenderGuiEvent.Pre. */
    @SubscribeEvent
    private static void onClientTick(ClientTickEvent.Post event) {
        var current = view;
        if (current == null) return;
        var game = Minecraft.getInstance();
        if (active(game, current)) return;
        current.cut.flush(line -> deliver(game, current, line));
        view = null;
    }

    /** Draw behind vanilla HUD and chat. Never set a screen, cancel a layer or intercept a key. */
    @SubscribeEvent
    private static void beforeHud(RenderGuiEvent.Pre event) {
        var current = view;
        if (current == null) return;
        var game = Minecraft.getInstance();
        int alpha = current.cut.step(Util.getMillis(), game.screen != null, active(game, current),
                line -> deliver(game, current, line));
        if (alpha < 0) view = null;
        if (alpha <= 0) return;
        var graphics = event.getGuiGraphics();
        graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(), alpha << 24);
    }

    // Pure helpers can also be exercised on a GameTest server without a Minecraft instance.
    static final class Notices {
        private static final Component SLEEP = Component.translatable("message.jobless_reincarnation.migurd.sleep_narration");
        private static final Component CAMP_SLEEP = Component.translatable("message.jobless_reincarnation.journey.camp_sleep_narration");
        private static final UUID NO_ENTITY = new UUID(0, 0);
        private final LinkedHashSet<UUID> seen = new LinkedHashSet<>();

        boolean route(NpcDialoguePayload message, Consumer<Component> chat) {
            if (message.mode() != NpcDialoguePayload.Mode.NARRATION || message.npcId() != -1
                    || message.revision() != 0 || !NO_ENTITY.equals(message.npcUuid())
                    || !Level.OVERWORLD.location().equals(message.dimension()) || !message.choices().isEmpty()
                    || message.pages().size() != 1 || !Component.empty().equals(message.speaker())) return false;
            var page = message.pages().getFirst();
            if (!SLEEP.equals(page) && !CAMP_SLEEP.equals(page)) return false;
            if (seen.add(message.sessionId())) {
                if (seen.size() > 16) seen.removeFirst();
                chat.accept(page);
            }
            return true;
        }
    }

    static final class Cut {
        private final Fade fade;
        private @Nullable Component pending;

        Cut(Fade fade, Component pending) {
            this.fade = fade;
            this.pending = pending;
        }

        int step(long now, boolean answerVisible, boolean active, Consumer<Component> chat) {
            if (!active) {
                flush(chat);
                return -1;
            }
            int alpha = fade.alpha(now, answerVisible);
            if (alpha == 255 || alpha < 0 || fade.reachedBlack()) flush(chat);
            return alpha;
        }

        void flush(Consumer<Component> chat) {
            if (pending == null) return;
            Component line = pending;
            pending = null;
            chat.accept(line);
        }
    }

    static final class Fade {
        private long start;
        private boolean waiting;
        private boolean black;

        Fade(long now, boolean waiting) {
            start = now;
            this.waiting = waiting;
        }

        boolean reachedBlack() { return black; }

        // NpcDialogues.answer sends the notice before the matching CLOSE. Never dismiss that screen ourselves.
        // Negative is terminal. Wall time bounds the cut even if the game is paused or the server stalls.
        int alpha(long now, boolean answerVisible) {
            long age = now - start;
            if (age < 0) return -1;
            if (waiting) {
                if (age >= 1200) return -1;
                if (answerVisible) return 0;
                waiting = false;
                start = now;
                age = 0;
            }
            if (answerVisible || age >= 1600) return -1;
            if (age >= 400) black = true;
            float t = Math.min(1f, Math.min(age / 400f, (1600 - age) / 500f));
            return Math.round(255 * t * t * (3 - 2 * t));
        }
    }
}
