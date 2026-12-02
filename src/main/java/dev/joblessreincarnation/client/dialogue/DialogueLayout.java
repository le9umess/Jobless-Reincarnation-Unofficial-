package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.client.JournalText;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Wrap translated text once at its final width, so partially revealed words never jump between lines. */
final class DialogueLayout {
    static final int BASE_HEIGHT = 57, MARGIN = 12, LINE = 12, BODY_TOP = 13;
    final List<Page> pages = new ArrayList<>();
    final List<Choice> choices = new ArrayList<>();
    final int rowWidth;
    final DialogueMenu menu;

    DialogueLayout(Font font, int panelWidth, NpcDialoguePayload payload) {
        int inner = panelWidth - MARGIN * 2;
        rowWidth = inner - (payload.choices().size() > DialogueMenu.VISIBLE ? 6 : 0);
        for (Component choice : payload.choices()) choices.add(choice(font, choice, rowWidth - 32));
        menu = new DialogueMenu(choices.stream().mapToInt(Choice::height).toArray());
        for (int i = 0; i < payload.pages().size(); i++) {
            boolean question = !choices.isEmpty() && i == payload.pages().size() - 1;
            paginate(font, i, payload.pages().get(i), inner, question);
        }
        if (pages.isEmpty()) pages.add(new Page(-1, List.of(), 0));
    }

    private void paginate(Font font, int source, Component component, int inner, boolean question) {
        var lines = wrap(font, component, inner);
        int first = 0;
        while (first < lines.size()) {
            int remaining = lines.size() - first;
            int count = Math.min(3, remaining);
            // Keep the last one or two lines of a long question beside the answers.
            if (question && remaining > 2) count = Math.min(count, remaining - 2);
            // A full-width third line can start the following page instead of colliding with the arrow.
            if (count == 3 && font.width(lines.get(first + 2)) > inner - 12) count = 2;
            List<Line> body = new ArrayList<>(count);
            int length = 0;
            for (int i = first; i < first + count; i++) {
                var line = new Line(lines.get(i), length(lines.get(i)));
                body.add(line);
                length += line.glyphs;
            }
            pages.add(new Page(source, List.copyOf(body), length));
            first += count;
        }
    }

    static List<FormattedCharSequence> wrap(Font font, Component text, int width) {
        var lines = JournalText.split(font.getSplitter(), text, Math.max(1, width));
        return lines.isEmpty() ? List.of(FormattedCharSequence.EMPTY) : lines;
    }

    private static Choice choice(Font font, Component text, int width) {
        var lines = wrap(font, text, width);
        if (lines.size() <= 2) return new Choice(lines, 1);

        // Exceptionally verbose resource-pack translations still fit the two-row card without losing their ending.
        int low = width, high = Math.max(width, font.width(text) + 1);
        while (low < high) {
            int middle = low + (high - low) / 2;
            if (wrap(font, text, middle).size() > 2) low = middle + 1;
            else high = middle;
        }
        lines = wrap(font, text, high);
        float scale = Math.min((float) width / high, 2f / lines.size());
        return new Choice(lines, scale);
    }

    static int length(FormattedCharSequence text) {
        int[] count = {0};
        text.accept((index, style, codePoint) -> {
            count[0]++;
            return true;
        });
        return count[0];
    }

    record Page(int source, List<Line> lines, int glyphs) {}

    record Line(FormattedCharSequence text, int glyphs) {
        FormattedCharSequence first(int count) {
            if (count >= glyphs) return text;
            if (count <= 0) return FormattedCharSequence.EMPTY;
            return sink -> {
                int[] left = {count};
                return text.accept((index, style, codePoint) -> left[0]-- > 0 && sink.accept(index, style, codePoint));
            };
        }
    }

    record Choice(List<FormattedCharSequence> lines, float scale) {
        int height() { return lines.size() == 1 ? 18 : 29; }
    }
}
