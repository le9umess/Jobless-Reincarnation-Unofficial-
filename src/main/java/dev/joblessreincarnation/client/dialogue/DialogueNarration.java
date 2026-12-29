package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.client.omen.RoaYearsClient;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/** Displays unsolicited NPC speech and pure narration in the recipient's HUD, one page after another. */
final class DialogueNarration {
    private static final int MAX_PENDING = 8;
    /** A line is dropped once it could not be shown for this long; waiting behind other lines never counts. */
    private static final int HIDDEN_LIMIT = 400;
    /** Every page stays at least two and a half seconds, longer for more text. */
    private static final int PAGE_BASE = 30, MIN_PAGE = 50, MAX_PAGE = 180;

    private record StripPage(List<FormattedCharSequence> lines, boolean plain) {}

    private static final class Notice {
        private final NpcDialoguePayload message;
        @Nullable private final LivingEntity source;
        private final boolean nearby;
        private int hidden;

        Notice(NpcDialoguePayload message, @Nullable LivingEntity source, boolean nearby) {
            this.message = message;
            this.source = source;
            this.nearby = nearby;
        }

        NpcDialoguePayload message() { return message; }
        @Nullable LivingEntity source() { return source; }
        boolean nearby() { return nearby; }
    }

    private final ArrayDeque<Notice> pending = new ArrayDeque<>();
    private final LinkedHashMap<UUID, Long> seen = new LinkedHashMap<>();
    @Nullable private Notice current;
    private List<StripPage> pages = List.of();
    @Nullable private Language language;
    private int page, duration;
    /** Ticks the current page has actually been on screen. */
    private int shown;
    private long lastTick = Long.MIN_VALUE;

    private boolean replaceOlder(NpcDialoguePayload message) {
        Long previous = seen.get(message.sessionId());
        if (previous != null && previous >= message.revision()) return false;
        seen.put(message.sessionId(), message.revision());
        if (seen.size() > 128) seen.pollFirstEntry();
        pending.removeIf(n -> n.message().sessionId().equals(message.sessionId()));
        if (current != null && current.message().sessionId().equals(message.sessionId())) {
            current = null;
            pages = List.of();
            page = shown = duration = 0;
        }
        return true;
    }

    void withdraw(NpcDialoguePayload message) {
        if (message.mode() == NpcDialoguePayload.Mode.CLOSE && message.npcId() == -1) replaceOlder(message);
    }

    void offer(Minecraft mc, NpcDialoguePayload message, long now) {
        if (message.pages().isEmpty() || !replaceOlder(message)) return;
        if (RoaVoteText.supersedesWaiting(message)) finishVote();
        if (pending.size() >= MAX_PENDING) pending.removeFirst();
        var source = NpcDialogueClient.speakerEntity(message);
        boolean nearby = source != null && NarrationRules.nearby(mc.player.distanceToSqr(source));
        pending.addLast(new Notice(message, source, nearby));
    }

    private static boolean validSource(Minecraft mc, Notice notice) {
        var message = notice.message();
        if (message.npcId() < 0) return true;
        var entity = mc.level.getEntity(message.npcId());
        if (entity == null) return notice.source() == null;
        return entity instanceof LivingEntity speaker && speaker.isAlive() && !speaker.isRemoved()
                && speaker.getUUID().equals(message.npcUuid()) && (notice.source() == null || speaker == notice.source())
                && (!notice.nearby() || NarrationRules.nearby(mc.player.distanceToSqr(speaker)));
    }

    // Leave the TALK pending so that normal CLOSE, reach and expiry checks still run before each attempt.
    boolean defersWarning(NpcDialoguePayload talk) {
        return NarrationRules.defersWarning(talk, current == null ? null : current.message(),
                pending.stream().map(Notice::message));
    }

    void tick(Minecraft mc, long now) {
        // A client tick counts only if the world moved: none while a single-player game is paused.
        int step = lastTick != Long.MIN_VALUE && now != lastTick ? 1 : 0;
        lastTick = now;
        // Keep other notices queued while the chapter is visible. Its duration is not hidden time.
        if (RoaYearsClient.active()) return;
        boolean visible = hudVisible(mc);
        if (visible) {
            if (current != null) shown += step;
        } else {
            for (Notice notice : pending) notice.hidden += step;
            if (current != null) current.hidden += step;
        }
        pending.removeIf(n -> n.hidden >= HIDDEN_LIMIT || !validSource(mc, n));
        if (current != null && (current.hidden >= HIDDEN_LIMIT || !validSource(mc, current))) current = null;
        if (current != null && language != Language.getInstance()) layout(mc);
        if (current != null && visible && shown >= duration) {
            if (++page >= pages.size()) current = null;
            else startPage();
        }
        if (current == null && visible && !pending.isEmpty()) {
            current = pending.removeFirst();
            page = 0;
            layout(mc);
        }
    }

    private void layout(Minecraft mc) {
        language = Language.getInstance();
        NpcDialoguePayload payload = current.message();
        List<StripPage> built = new ArrayList<>();
        for (Component sourceLine : payload.pages()) {
            boolean plain = NarrationPages.isNarration(payload, sourceLine);
            for (List<FormattedCharSequence> wrapped : DialogueVisuals.narrationPages(mc.font, sourceLine, plain)) {
                built.add(new StripPage(wrapped, plain));
            }
        }
        pages = List.copyOf(built);
        if (pages.isEmpty()) {
            current = null;
            return;
        }
        page = Math.min(page, pages.size() - 1);
        startPage();
    }

    private void startPage() {
        duration = pageTicks(pages.get(page).lines());
        shown = 0;
    }

    /** A Chinese, Japanese or Korean character adds two ticks, any other one. */
    static int pageTicks(List<FormattedCharSequence> lines) {
        int[] ticks = {PAGE_BASE};
        for (FormattedCharSequence line : lines) {
            line.accept((index, style, codePoint) -> {
                ticks[0] += isWide(codePoint) ? 2 : 1;
                return true;
            });
        }
        return Mth.clamp(ticks[0], MIN_PAGE, MAX_PAGE);
    }

    /** CJK and full-width characters, plus the dash, quotes and ellipsis that Chinese text uses. */
    private static boolean isWide(int codePoint) {
        return codePoint >= 0x2E80 || codePoint == 0x2014 || codePoint >= 0x2018 && codePoint <= 0x201D
                || codePoint == 0x2026;
    }

    private static boolean hudVisible(Minecraft mc) {
        return mc.level != null && mc.player != null && mc.screen == null && mc.getOverlay() == null
                && !mc.options.hideGui && !RoaYearsClient.active();
    }

    void render(GuiGraphics g, DeltaTracker delta) {
        var mc = Minecraft.getInstance();
        if (current == null || !hudVisible(mc) || page < 0 || page >= pages.size()) return;
        StripPage active = pages.get(page);
        float age = shown + delta.getGameTimeDeltaPartialTick(false);
        float opacity = Mth.clamp(Math.min((age + 1) / 5f, (duration - age) / 7f), 0f, 1f);
        DialogueVisuals.renderNarration(g, current.message(), active.lines(), opacity, active.plain());
    }

    /**
     * How far above the bottom of the screen the strip reaches right now, 0 while it is not showing. The chant
     * readout, which gets this through NpcDialogueClient, keeps its lowest line clear of it.
     */
    int chantLift(GuiGraphics g) {
        if (current == null || !hudVisible(Minecraft.getInstance()) || page < 0 || page >= pages.size()) return 0;
        StripPage active = pages.get(page);
        return g.guiHeight() - DialogueVisuals.narrationTop(g, active.lines().size(), active.plain());
    }

    void finishVote() {
        pending.removeIf(n -> RoaVoteText.waiting(n.message()));
        if (current != null && RoaVoteText.waiting(current.message())) {
            current = null;
            pages = List.of();
            page = shown = duration = 0;
        }
    }

    void clear() {
        current = null;
        pages = List.of();
        pending.clear();
        seen.clear();
        language = null;
        shown = 0;
        lastTick = Long.MIN_VALUE;
    }
}
