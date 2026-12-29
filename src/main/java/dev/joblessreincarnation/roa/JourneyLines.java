package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.encounter.JourneyTreant.Wood;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.roa.MigurdLines.Line;
import dev.joblessreincarnation.roa.MigurdLines.Talk;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;

/**
 * Private, player-initiated exchanges only. The director binds valid to this participant,
 * the live party's exact anchor and the offered checkpoint. No stage advances on opening.
 */
public final class JourneyLines {
    private static final String JOURNEY = "dialogue.jobless_reincarnation.journey.";
    private static final String GATE = "dialogue.jobless_reincarnation.rikarisu.gate.";
    private static final String GUIDE = "ruijerd_superdia", ERIS = "eris_boreas";

    private JourneyLines() {}

    /** Suffix for the guide's private narration after real combat. Demonstrations keep their own line. */
    static String afterTreant(boolean one, Wood wood) {
        return switch (wood) {
            case DRY -> one ? "treant.ruijerd_soothe" : "treant.clear_ruijerd";
            case WET -> one ? "treant.ruijerd_soothe_wet" : "treant.clear_ruijerd_wet";
            case NONE -> one ? "treant.ruijerd_soothe_no_wood" : "treant.clear_ruijerd_no_wood";
        };
    }

    public static boolean scout(ServerPlayer p, Mob anchor, BooleanSupplier valid, Runnable player, Runnable eris) {
        return new Talk(p, anchor, valid).show(List.of(
                line(GUIDE, "treant.ruijerd_spot", "treant.ruijerd_wood_tip"),
                line(ERIS, "treant.eris_eager")),
                choice("treant.choice.player_first", player), choice("treant.choice.eris_first", eris));
    }

    public static boolean meal(ServerPlayer p, Mob anchor, BooleanSupplier valid, Runnable next) {
        return new Talk(p, anchor, valid).show(List.of(line(ERIS, "camp.eris_meat")),
                choice("camp.choice.eat_up", next));
    }

    public static boolean spear(ServerPlayer p, Mob anchor, BooleanSupplier valid, Runnable climb) {
        var talk = new Talk(p, anchor, valid);
        return talk.show(List.of(line(GUIDE, "camp.ruijerd_spear_1", "camp.ruijerd_spear_2")),
                choice("camp.choice.rest_for_pass", () -> talk.show(List.of(
                        line(GUIDE, "camp.ruijerd_dawn")), MigurdLines.next(climb))));
    }

    /** The visitor has reached the pass. Keep the nearby companion as anchor, even for the guide's lines. */
    public static boolean pass(ServerPlayer p, Mob anchor, BooleanSupplier valid, Runnable finish) {
        var talk = new Talk(p, anchor, valid);
        return talk.show(List.of(line(ERIS, "pass.eris_awestruck"), line(GUIDE, "pass.ruijerd_rikarisu")),
                choice("pass.choice.plan_entry", () -> talk.show(List.of(
                        line(GUIDE, "pass.ruijerd_wait"), line(ERIS, "pass.eris_hook")), MigurdLines.next(finish))));
    }

    public static boolean guard(ServerPlayer p, Mob anchor, BooleanSupplier valid, boolean snake) {
        return guard(p, anchor, valid, snake, false);
    }

    /** The caller can select the short answer on a repeat visit. Neither guard owns a completion option. */
    public static boolean guard(ServerPlayer p, Mob anchor, BooleanSupplier valid, boolean snake, boolean repeat) {
        String speaker = snake ? "rikarisu_guard_snake" : "rikarisu_guard_boar";
        String key = snake ? (repeat ? "snake_repeat" : "snake_halt") : (repeat ? "boar_repeat" : "boar_warn");
        return new Talk(p, anchor, valid).show(List.of(
                new Line(name(speaker), List.of(Component.translatable(GATE + key)))));
    }

    private static Component name(String speaker) {
        return Component.translatable("entity.jobless_reincarnation." + speaker);
    }

    private static Component text(String key) { return Component.translatable(JOURNEY + key); }

    private static Line line(String speaker, String... keys) {
        return new Line(name(speaker), Arrays.stream(keys).map(JourneyLines::text).toList());
    }

    private static Option choice(String key, Runnable select) { return new Option(text(key), select); }
}
