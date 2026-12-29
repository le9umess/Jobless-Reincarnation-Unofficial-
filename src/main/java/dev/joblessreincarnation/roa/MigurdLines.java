package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Introduction;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Mob;

/**
 * Private village conversations. The physical anchor never changes during an exchange, even when
 * the named speaker changes. The caller supplies a live scene guard and owns all durable actions.
 */
public final class MigurdLines {
    private static final String PREFIX = "dialogue.jobless_reincarnation.migurd.";
    private static final String ROWIN = "rowin_migurdia", ROKUS = "rokus_migurdia", ROKARI = "rokari_migurdia";
    private static final String RUIJERD = "ruijerd_superdia", ERIS = "eris_boreas";

    private MigurdLines() {}

    public static boolean halt(ServerPlayer p, Mob anchor, BooleanSupplier valid, Runnable callChief) {
        return new Talk(p, anchor, valid).show(List.of(
                line(ROWIN, "gate.rowin_halt"),
                line(RUIJERD, "gate.ruijerd_defend")), choice("gate.choice.call_chief", callChief));
    }

    /** The director handles Rowin's silent pause and the chief's arrival before calling ask. */
    public static boolean ask(ServerPlayer p, Mob anchor, BooleanSupplier valid, Consumer<Introduction> admitted) {
        var talk = new Talk(p, anchor, valid);
        if (!talk.nearby()) return false;
        var answers = MigurdIntroductions.available(p);
        return talk.show(List.of(line(ROKUS, "gate.rokus_ask")), answers.stream()
                .map(answer -> choice(label(answer, false), () -> {
                    if (MigurdIntroductions.allowed(p, answer)) introduce(talk, answer, admitted);
                })).toArray(Option[]::new));
    }

    static String label(Introduction answer, boolean later) {
        String prefix = later ? "revisit.choice." : "gate.choice.";
        return switch (answer) {
            case AMULET -> prefix + "show_amulet";
            case TEACHER -> prefix + "name_roxy";
            case GUARANTOR -> {
                if (later) throw new IllegalArgumentException("Cannot recognize a guarantee");
                yield prefix + "ruijerd_vouch";
            }
            case NONE -> throw new IllegalArgumentException("No introduction");
        };
    }

    private static void introduce(Talk talk, Introduction answer, Consumer<Introduction> admitted) {
        var finish = confirm(talk.player, answer, admitted);
        if (answer == Introduction.GUARANTOR) {
            talk.show(List.of(line(RUIJERD, "gate.branch_c.ruijerd_vouch"),
                    line(ROKUS, "gate.branch_c.rokus_allow")), next(finish));
            return;
        }
        var question = answer == Introduction.AMULET
                ? List.of(line(ROKUS, "gate.branch_a.rokus_amulet"), line(ROWIN, "gate.branch_a.rowin_shock"))
                : List.of(line(ROWIN, "gate.branch_b.rowin_shock"));
        talk.show(question, choice("gate.kin.choice.tell_buena", () -> {
            if (MigurdIntroductions.allowed(talk.player, answer)) {
                talk.show(List.of(line(ROWIN, "gate.kin.rowin_relief"),
                        line(ROKUS, "gate.kin.rokus_welcome")), next(finish));
            }
        }));
    }

    private static Runnable confirm(ServerPlayer p, Introduction answer, Consumer<Introduction> action) {
        return () -> {
            if (MigurdIntroductions.allowed(p, answer)) action.accept(answer);
        };
    }

    public static boolean hearth(ServerPlayer p, Mob anchor, BooleanSupplier valid, Runnable sleep, Runnable wander) {
        var talk = new Talk(p, anchor, valid);
        return talk.show(List.of(
                line(ROKUS, "hearth.rokus_plan"),
                line(RUIJERD, "hearth.ruijerd_town_limit"),
                line(ROKUS, "hearth.rokus_purpose"),
                line(RUIJERD, "hearth.ruijerd_past_1", "hearth.ruijerd_past_2", "hearth.ruijerd_past_3")),
                choice("hearth.choice.promise_help", () -> offer(talk, List.of(
                        line(RUIJERD, "hearth.ruijerd_accept"),
                        line(ERIS, "hearth.eris_nod"),
                        line(ROKUS, "hearth.rokus_rest_offer")), sleep, wander)));
    }

    /** For an already acknowledged promise when this session comes back from a walk. */
    public static boolean rest(ServerPlayer p, Mob anchor, BooleanSupplier valid, Runnable sleep, Runnable wander) {
        return offer(new Talk(p, anchor, valid), List.of(line(ROKUS, "hearth.rokus_rest_offer")), sleep, wander);
    }

    private static boolean offer(Talk talk, List<Line> lines, Runnable sleep, Runnable wander) {
        return talk.show(lines, choice("hearth.choice.eat_and_sleep", sleep), choice("hearth.choice.walk_around", wander));
    }

    public static boolean farewell(ServerPlayer p, Mob anchor, BooleanSupplier valid, boolean recognized,
                                   Runnable accept, Runnable later) {
        var lines = recognized ? List.of(
                line(ROWIN, "farewell.kin.rowin_call"), line(ROKARI, "farewell.kin.rokari_greet"),
                line(ROWIN, "farewell.kin.rowin_gift"), line(ROKARI, "farewell.kin.rokari_bye"))
                : List.of(line(ROWIN, "farewell.vouch.rowin_call"), line(ROKARI, "farewell.vouch.rokari_greet"),
                        line(ROWIN, "farewell.vouch.rowin_gift"));
        return new Talk(p, anchor, valid).show(lines,
                choice("farewell.choice.accept_blade", accept), choice("farewell.choice.claim_later", later));
    }

    public static boolean reclaim(ServerPlayer p, Mob anchor, BooleanSupplier valid, Runnable accept) {
        return new Talk(p, anchor, valid).show(List.of(line(ROWIN, "farewell.blade_reclaim_prompt")),
                choice("farewell.choice.reclaim_blade", accept));
    }

    /** Only for a still-unrecognized visitor. Deliberately independent of farewell and gift callbacks. */
    public static boolean revisit(ServerPlayer p, Mob anchor, BooleanSupplier valid,
                                  Consumer<Introduction> recognized, Runnable notNow) {
        var talk = new Talk(p, anchor, valid);
        if (!talk.nearby() || !MigurdIntroductions.allowed(p, Introduction.TEACHER)) return false;
        // Rowin has not asked about the teacher yet. Show only the speaker's name and the player's two options.
        return talk.show(List.of(new Line(name(ROWIN), List.of(Component.empty()))),
                choice("revisit.choice.about_teacher", () -> {
                    var answers = MigurdIntroductions.available(p).stream()
                            .filter(a -> a == Introduction.AMULET || a == Introduction.TEACHER).toList();
                    if (answers.isEmpty()) return;
                    talk.show(List.of(line(ROWIN, "revisit.rowin_ask")), answers.stream()
                            .map(a -> choice(label(a, true), () -> tell(talk, a, recognized))).toArray(Option[]::new));
                }), choice("revisit.choice.not_now", notNow));
    }

    private static void tell(Talk talk, Introduction answer, Consumer<Introduction> recognized) {
        if (!MigurdIntroductions.allowed(talk.player, answer)) return;
        var reply = text(answer == Introduction.AMULET ? "revisit.reply_amulet" : "revisit.reply_name");
        talk.show(List.of(new Line(talk.player.getDisplayName(), List.of(reply)),
                line(ROWIN, "revisit.rowin_response"), line(ROKARI, "revisit.rokari_response")),
                next(confirm(talk.player, answer, recognized)));
    }

    private static Component name(String id) { return Component.translatable("entity.jobless_reincarnation." + id); }
    private static Component text(String key) { return Component.translatable(PREFIX + key); }
    private static Option choice(String key, Runnable action) { return new Option(text(key), action); }
    static Option next(Runnable action) {
        return new Option(Component.translatable("dialogue.jobless_reincarnation.roa_event.next"), action);
    }

    record Line(Component name, List<Component> pages) {}

    private static Line line(String speaker, String... keys) {
        return new Line(name(speaker), Arrays.stream(keys).map(MigurdLines::text).toList());
    }

    static final class Talk {
        private final ServerPlayer player;
        private final ServerGamePacketListenerImpl connection;
        private final ServerLevel level;
        private final Mob anchor;
        private final BooleanSupplier valid;

        Talk(ServerPlayer player, Mob anchor, BooleanSupplier valid) {
            this.player = player;
            this.connection = player.connection;
            this.level = player.serverLevel();
            this.anchor = anchor;
            this.valid = valid;
        }

        private boolean owner() {
            return level.getServer().isSameThread() && connection != null && player.connection == connection
                    && connection.player == player && !player.hasDisconnected() && !player.isFakePlayer()
                    && player.level() == level && anchor.level() == level;
        }

        private boolean nearby() {
            return owner() && NpcDialogues.validSpeaker(player, anchor);
        }

        boolean show(List<Line> lines, Option... finalOptions) {
            if (!level.getServer().isSameThread()) return false;
            var line = lines.getFirst();
            Option[] buttons = lines.size() == 1 ? finalOptions
                    : new Option[]{next(() -> show(lines.subList(1, lines.size()), finalOptions))};
            var turn = new Turn();
            var guarded = Arrays.stream(buttons)
                    .map(option -> new Option(option.label(), () -> turn.choose(option.select()))).toArray(Option[]::new);
            return NpcDialogues.namedScene(player, anchor, line.name, turn, line.pages, guarded);
        }

        private final class Turn implements BooleanSupplier {
            private boolean spent;

            @Override public boolean getAsBoolean() {
                // namedScene and every live read/answer also check validSpeaker against this exact anchor.
                return !spent && owner() && valid.getAsBoolean();
            }

            void choose(Runnable action) {
                if (!level.getServer().isSameThread() || !NpcDialogues.readingScene(player, this)) return;
                // namedScene refuses to replace a live reader. Retire only this player's exact turn
                // before opening the next one synchronously, without a delayed callback or a global map.
                spent = true;
                action.run();
            }
        }
    }
}
