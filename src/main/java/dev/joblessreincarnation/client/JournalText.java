package dev.joblessreincarnation.client;

import com.ibm.icu.text.BreakIterator;
import java.text.Bidi;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.StringSplitter;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.SubStringSource;
import net.minecraft.util.FormattedCharSequence;

/** Chinese paragraphs use Unicode line-break boundaries and Minecraft's actual styled glyph widths. */
public final class JournalText {
    private static final Locale CHINESE = Locale.forLanguageTag("zh-u-lb-strict");

    public static List<FormattedCharSequence> split(StringSplitter font, FormattedText text, int width) {
        List<FormattedText> vanilla = font.splitLines(text, width, Style.EMPTY);
        Language language = Language.getInstance();
        String raw = text.getString();
        if (vanilla.size() < 2 || raw.codePoints().noneMatch(Character::isIdeographic)
                || language.isDefaultRightToLeft() || Bidi.requiresBidi(raw.toCharArray(), 0, raw.length()))
            return language.getVisualOrder(vanilla);

        SubStringSource source = SubStringSource.create(text);
        String value = source.getPlainText();
        double[] widths = new double[value.length() + 1];
        for (int i = 0; i < value.length();) {
            int next = value.offsetByCodePoints(i, 1);
            widths[next] = widths[i] + font.stringWidth(slice(source, i, next));
            i = next;
        }
        BreakIterator breaks = BreakIterator.getLineInstance(CHINESE);
        breaks.setText(value);
        List<FormattedCharSequence> lines = new ArrayList<>(vanilla.size());
        int start = 0;
        while (true) {
            int newline = value.indexOf('\n', start);
            int stop = newline < 0 ? value.length() : newline;
            if (start == stop) lines.add(FormattedCharSequence.EMPTY);
            while (start < stop) {
                int end = start;
                while (end < stop) {
                    int next = value.offsetByCodePoints(end, 1);
                    if (end > start && widths[next] - widths[start] > width) break;
                    end = next;
                }
                boolean softBreak = end < stop;
                if (softBreak) {
                    // A space can be discarded at a soft break, just as in the vanilla splitter.
                    while (end < stop && value.charAt(end) == ' ') end++;
                    int legal = breaks.isBoundary(end) ? end : breaks.preceding(end);
                    if (legal > start) {
                        boolean poorBreak = legal < end || value.codePointCount(legal, stop) <= 2;
                        end = legal;
                        if (poorBreak) end = finishAtClause(value, breaks, widths, width, start, end, stop);
                    }
                }
                int visibleEnd = end;
                if (softBreak) {
                    while (visibleEnd > start && value.charAt(visibleEnd - 1) == ' ') visibleEnd--;
                }
                lines.add(slice(source, start, visibleEnd));
                start = end;
            }
            if (newline < 0) return lines;
            start = newline + 1;
        }
    }

    /** When both parts fit, end at a nearby clause instead of splitting a word or stranding "约。". */
    private static int finishAtClause(String text, BreakIterator breaks, double[] widths, int width,
                                      int start, int end, int stop) {
        int fallback = end;
        for (int cut = end; cut > start && widths[stop] - widths[cut] <= width; cut = breaks.preceding(cut)) {
            if (text.codePointCount(start, cut) < 3) break;
            if (text.codePointCount(cut, stop) < 3) continue;
            if (fallback == end && text.codePointCount(end, stop) < 3) fallback = cut;
            if ("，。！？；：".indexOf(text.codePointBefore(cut)) >= 0) return cut;
        }
        return fallback;
    }

    private static FormattedCharSequence slice(SubStringSource source, int start, int end) {
        return FormattedCharSequence.composite(source.substring(start, end - start, false));
    }

    private JournalText() {}
}
