package dev.joblessreincarnation.client.graduation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.ToIntFunction;

/**
 * Where the graduation amulet's description lines break, so its tooltip can stay on the cursor's side. A new line
 * starts after each full stop; Chinese breaks next at commas, and otherwise between characters without leaving
 * punctuation at the start of a line. Wrapped lines are evened out so no stray word or character is left over.
 */
final class AmuletTooltipWrap {
    static final int WIDEST = 200;
    /** Less room than this on the right is too narrow to read; the tooltip then goes to the left as usual. */
    static final int NARROWEST_BESIDE = 120;
    private static final String SENTENCE_END = "。！？";
    private static final String CLAUSE_END = "，；：、";
    private static final String NEVER_FIRST = "。，、；：！？）」』”’》…";
    private static final String NEVER_LAST = "（「『“‘《";

    /**
     * The width to lay the lines out in: 200 at most, or a narrower limit already set, and no wider than the room
     * to the right of the cursor. Vanilla keeps a tooltip on the right while it ends on screen (twelve from the
     * cursor); NeoForge rewraps four sooner if the left side cannot take it either. With too little room on the
     * right, vanilla's flip to the left is left to work, within the room there.
     */
    static int width(int limit, int screenWidth, int mouseX) {
        int cap = limit > 0 ? Math.min(limit, WIDEST) : WIDEST;
        int right = screenWidth - mouseX - 12;
        if (mouseX - 20 < right) right -= 4;
        if (right >= Math.min(cap, NARROWEST_BESIDE)) return Math.min(cap, right);
        return Math.min(cap, Math.max(mouseX - 20, NARROWEST_BESIDE));
    }

    /** measure gives a string's width; words splits Latin text at spaces the way the game does. */
    static List<String> wrap(String text, int width, ToIntFunction<String> measure,
            BiFunction<String, Integer, List<String>> words) {
        var lines = new ArrayList<String>();
        for (String sentence : sentences(text)) {
            if (measure.applyAsInt(sentence) <= width) {
                lines.add(sentence);
            } else if (!chinese(sentence)) {
                lines.addAll(evened(sentence, width, words));
            } else {
                // Whole clauses first; a clause too long on its own breaks between characters.
                String current = "";
                for (String clause : pieces(sentence, CLAUSE_END)) {
                    if (measure.applyAsInt(current + clause) <= width) {
                        current += clause;
                        continue;
                    }
                    if (!current.isEmpty()) lines.add(current);
                    if (measure.applyAsInt(clause) <= width) {
                        current = clause;
                    } else {
                        var broken = evened(clause, width, (s, w) -> characters(s, w, measure));
                        lines.addAll(broken.subList(0, broken.size() - 1));
                        current = broken.getLast();
                    }
                }
                if (!current.isEmpty()) lines.add(current);
            }
        }
        return lines;
    }

    /** The narrowest layout with as few lines as the full width gives. */
    private static List<String> evened(String text, int width, BiFunction<String, Integer, List<String>> split) {
        var full = split.apply(text, width);
        if (full.size() < 2) return full;
        int low = width / 2, high = width;
        while (low < high) {
            int middle = (low + high) / 2;
            if (split.apply(text, middle).size() > full.size()) low = middle + 1;
            else high = middle;
        }
        return split.apply(text, high);
    }

    /** Break between characters, keeping punctuation with its neighbour and a double dash whole. */
    private static List<String> characters(String text, int width, ToIntFunction<String> measure) {
        var units = new ArrayList<String>();
        int[] codes = text.codePoints().toArray();
        String held = "";
        for (int code : codes) {
            String c = new String(Character.toChars(code));
            boolean joinsBefore = NEVER_FIRST.contains(c)
                    || c.equals("—") && !units.isEmpty() && units.getLast().endsWith("—");
            if (joinsBefore && !units.isEmpty() && held.isEmpty()) {
                units.set(units.size() - 1, units.getLast() + c);
            } else if (NEVER_LAST.contains(c)) {
                held += c;
            } else {
                units.add(held + c);
                held = "";
            }
        }
        if (!held.isEmpty()) units.add(held);
        var lines = new ArrayList<String>();
        String line = "";
        for (String unit : units) {
            if (!line.isEmpty() && measure.applyAsInt(line + unit) > width) {
                lines.add(line);
                line = "";
            }
            line += unit;
        }
        if (!line.isEmpty()) lines.add(line);
        return lines;
    }

    /** After each full stop, Chinese or Latin; the space after a Latin one is dropped. */
    private static List<String> sentences(String text) {
        var result = new ArrayList<String>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean latin = (c == '.' || c == '!' || c == '?') && i + 1 < text.length() && text.charAt(i + 1) == ' ';
            if (latin || SENTENCE_END.indexOf(c) >= 0) {
                result.add(text.substring(start, i + 1));
                start = latin ? i + 2 : i + 1;
            }
        }
        if (start < text.length()) result.add(text.substring(start));
        return result;
    }

    /** The text cut after each of these marks, and after a double dash, which is a pause too. */
    private static List<String> pieces(String text, String marks) {
        var result = new ArrayList<String>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            boolean dash = i > 0 && text.charAt(i) == '—' && text.charAt(i - 1) == '—'
                    && (i + 1 == text.length() || text.charAt(i + 1) != '—');
            if (dash || marks.indexOf(text.charAt(i)) >= 0) {
                result.add(text.substring(start, i + 1));
                start = i + 1;
            }
        }
        if (start < text.length()) result.add(text.substring(start));
        return result;
    }

    private static boolean chinese(String text) {
        return text.codePoints().anyMatch(c -> c >= 0x2E80 && c <= 0x9FFF || c >= 0xF900 && c <= 0xFAFF);
    }

    private AmuletTooltipWrap() {}
}
