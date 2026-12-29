package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.Nullable;

/** The lines and choices for a single personal checkpoint, with no world or actor side effects. */
public final class FirstFireScript {
    private static final String DIALOGUE = "dialogue.jobless_reincarnation.camp_ruijerd.";
    private static final String SPEAKER = "speaker.jobless_reincarnation.camp_ruijerd.";
    private static final String MESSAGE = "message.jobless_reincarnation.camp_ruijerd.";
    private static final String DIARY = "diary.jobless_reincarnation.camp_ruijerd.";
    private static final Choice CONTINUE = confirm(Action.CONTINUE);
    private static final Choice LATER = choice("later", Action.LATER);

    public enum Speaker { PERSONAL, RUIJERD, ERIS }
    public enum Argument { PLAYER, DIRECTION, WAYPOINT }

    public enum Action {
        CONTINUE(null),
        LATER(null),
        DEPART(null),
        ASK_FIRST(Step.ASK_FIRST),
        WAKE_FIRST(Step.WAKE_FIRST),
        NAME_AFTER_WAKE(Step.NAME_AFTER_WAKE),
        CALM_AFTER_ASK(Step.CALM_AFTER_ASK),
        FRIENDS(Step.FRIENDS),
        READY(Step.READY);

        private final @Nullable Step next;

        Action(@Nullable Step next) {
            this.next = next;
        }

        /** DEPART starts an attempt. Only the travel controller can record actual departure. */
        public @Nullable Step next() {
            return next;
        }
    }

    public record Text(String key, List<Argument> arguments) {
        public Text {
            Objects.requireNonNull(key);
            arguments = List.copyOf(arguments);
        }
    }

    public record Choice(Text label, Action action) {
        public Choice {
            Objects.requireNonNull(label);
            Objects.requireNonNull(action);
        }
    }

    public record Turn(Speaker speaker, List<Text> pages, List<Choice> choices) {
        public Turn {
            Objects.requireNonNull(speaker);
            pages = List.copyOf(pages);
            choices = List.copyOf(choices);
            if (pages.isEmpty() || pages.size() > 32 || choices.size() > 4
                    || speaker == Speaker.PERSONAL && pages.size() != 1) {
                throw new IllegalArgumentException("Turn does not fit the dialogue screen");
            }
        }

        /** Personal turns can use the owner's display name. NPC identity stays bound to the live speaker. */
        public @Nullable String speakerKey(boolean ruijerdKnown) {
            return switch (speaker) {
                case PERSONAL -> null;
                case RUIJERD -> SPEAKER + (ruijerdKnown ? "ruijerd" : "stranger");
                case ERIS -> SPEAKER + "eris";
            };
        }

        /** Apply after the owner has read and accepted this turn. */
        public boolean introducesRuijerd() {
            return speaker == Speaker.RUIJERD && pages.stream().map(Text::key).anyMatch(key ->
                    key.equals(DIALOGUE + "r_strange_and_name")
                            || key.equals(DIALOGUE + "r_funny_name")
                            || key.equals(DIALOGUE + "late_intro_ruijerd"));
        }
    }

    private FirstFireScript() {}

    /** Reconstructs knowledge from the last confirmed checkpoint on reconnect. */
    public static boolean knowsRuijerd(Step step) {
        return switch (step) {
            case NEW, ASK_FIRST, WAKE_FIRST -> false;
            case NAME_AFTER_WAKE, CALM_AFTER_ASK, FRIENDS, READY, TRAVELLING, WARNED, CLEARED, VILLAGE -> true;
        };
    }

    /**
     * Snapshot the owner's witnessed camp context and the shared Eris pose when opening a checkpoint.
     * Keep that list for the live conversation. A new conversation queries the current pose again.
     * Road turns are narration at milestones the caller has already verified.
     */
    public static List<Turn> turns(Step step, boolean studiedWithRoxy, boolean witnessed, boolean erisAwake) {
        return switch (step) {
            case NEW -> opening(witnessed, erisAwake);
            case ASK_FIRST -> askFirst(studiedWithRoxy, witnessed, erisAwake);
            case WAKE_FIRST, CALM_AFTER_ASK -> erisMeeting(step, witnessed, erisAwake);
            case NAME_AFTER_WAKE -> askAfterWake(studiedWithRoxy, witnessed);
            case FRIENDS -> List.of(turn(Speaker.RUIJERD, line("r_campfire_idle"), confirm(Action.READY), LATER));
            case READY -> List.of(turn(Speaker.RUIJERD, line("r_campfire_idle"),
                    choice("depart_village", Action.DEPART), LATER));
            case TRAVELLING -> List.of(turn(Speaker.ERIS, line("eris_adventure")),
                    turn(Speaker.RUIJERD, line("r_move_out")));
            case WARNED -> List.of(turn(Speaker.RUIJERD, line("r_halt_danger", Argument.DIRECTION)));
            case CLEARED -> List.of(turn(Speaker.RUIJERD, line("r_cleared_come")),
                    turn(Speaker.ERIS, line("eris_ask_gem")),
                    turn(Speaker.RUIJERD, List.of(line("r_gem_see"), line("r_kids_dont_worry"))));
            case VILLAGE -> List.of(turn(Speaker.RUIJERD, line("r_arrived_village")));
        };
    }

    /** Accessible alternative to the spoken warning, using the same direction. */
    public static Text dangerClue() {
        return new Text(MESSAGE + "clue_direction", List.of(Argument.DIRECTION));
    }

    /** Filled with the next verified landmark when the diary asks for the route. */
    public static Text roadHint() {
        return new Text(DIARY + "road_hint", List.of(Argument.WAYPOINT));
    }

    private static List<Turn> opening(boolean witnessed, boolean erisAwake) {
        Text page = line(witnessed && !erisAwake ? "entry.opening_sleeping" : "entry.opening");
        Choice ask = witnessed
                ? choice(erisAwake ? "check_fire_entry" : "talk_ruijerd", Action.ASK_FIRST)
                : confirm(Action.ASK_FIRST);
        if (erisAwake) {
            return List.of(turn(Speaker.PERSONAL, page, ask, LATER));
        }
        return List.of(turn(Speaker.PERSONAL, page, ask, choice("wake_eris", Action.WAKE_FIRST), LATER));
    }

    private static List<Turn> askFirst(boolean studiedWithRoxy, boolean witnessed, boolean erisAwake) {
        if (erisAwake) {
            return List.of(turn(Speaker.RUIJERD, line("late_intro_ruijerd"), confirm(Action.CALM_AFTER_ASK), LATER));
        }

        var result = new ArrayList<Turn>();
        if (witnessed) {
            result.add(turn(Speaker.RUIJERD, line("r_greet_1"), choice("ask_thanks", Action.CONTINUE), LATER));
        }
        addSuperdExchange(result, studiedWithRoxy, witnessed);
        Choice askWhere = witnessed ? choice("ask_where", Action.CONTINUE) : CONTINUE;
        result.add(turn(Speaker.RUIJERD, line("r_strange_and_name"), askWhere, LATER));
        addVillageOffer(result, witnessed, line("r_to_settlement"), Action.CALM_AFTER_ASK);
        return List.copyOf(result);
    }

    private static List<Turn> askAfterWake(boolean studiedWithRoxy, boolean witnessed) {
        var result = new ArrayList<Turn>();
        addSuperdExchange(result, studiedWithRoxy, witnessed);
        if (witnessed) {
            result.add(turn(Speaker.RUIJERD, List.of(line("r_location"), line("r_promise_home")),
                    choice("just_village", Action.CONTINUE), LATER));
            result.add(turn(Speaker.RUIJERD, List.of(line("r_warrior_vow"), line("r_escort_pride")),
                    confirm(Action.FRIENDS), LATER));
        } else {
            result.add(turn(Speaker.RUIJERD, line("r_location"), confirm(Action.FRIENDS), LATER));
        }
        return List.copyOf(result);
    }

    private static void addSuperdExchange(List<Turn> result, boolean studiedWithRoxy, boolean witnessed) {
        Choice rumor = choice("heard_rumor", Action.CONTINUE);
        Text question = line("r_blind_check");
        if (studiedWithRoxy) {
            result.add(turn(Speaker.RUIJERD, question, choice("heard_roxy", Action.CONTINUE), rumor, LATER));
        } else {
            result.add(turn(Speaker.RUIJERD, question, rumor, LATER));
        }
        Choice reply = witnessed ? choice("rude_to_fear", Action.CONTINUE) : CONTINUE;
        result.add(turn(Speaker.RUIJERD, line("r_not_afraid"), reply, LATER));
    }

    private static void addVillageOffer(List<Turn> result, boolean witnessed, Text closing, Action next) {
        if (witnessed) {
            result.add(turn(Speaker.RUIJERD, List.of(line("r_location"), line("r_promise_home")),
                    choice("just_village", Action.CONTINUE), LATER));
            result.add(turn(Speaker.RUIJERD, List.of(line("r_warrior_vow"), line("r_escort_pride"), closing),
                    confirm(next), LATER));
        } else {
            result.add(turn(Speaker.RUIJERD, List.of(line("r_location"), closing), confirm(next), LATER));
        }
    }

    private static List<Turn> erisMeeting(Step step, boolean witnessed, boolean erisAwake) {
        boolean wakeFirst = step == Step.WAKE_FIRST;
        Action next = wakeFirst ? Action.NAME_AFTER_WAKE : Action.FRIENDS;
        if (erisAwake || !witnessed) {
            // Give the shared actors room to settle before this conversation starts.
            Turn eris = turn(Speaker.ERIS, line("late_intro_eris"), confirm(next), LATER);
            if (wakeFirst) {
                return List.of(turn(Speaker.RUIJERD, line("late_intro_ruijerd"), CONTINUE, LATER), eris);
            }
            return List.of(eris);
        }

        var result = new ArrayList<Turn>();
        if (wakeFirst) {
            result.add(turn(Speaker.PERSONAL, line("wake_eris_first.bridge"), CONTINUE, LATER));
        }
        result.add(turn(Speaker.ERIS, List.of(line("eris_wake_relief"), line("eris_panic")), CONTINUE, LATER));
        result.add(turn(Speaker.RUIJERD, line("r_normal_reaction"), choice("comfort_eris", Action.CONTINUE), LATER));
        result.add(turn(Speaker.ERIS, line("eris_eat_kids"), CONTINUE, LATER));
        result.add(turn(Speaker.RUIJERD, line("r_no_eat_kids"), CONTINUE, LATER));
        result.add(turn(Speaker.ERIS, line("eris_stutter_intro"), CONTINUE, LATER));
        result.add(turn(Speaker.RUIJERD, line("r_funny_name"), choice("make_friends", Action.CONTINUE), LATER));
        result.add(turn(Speaker.RUIJERD, line("r_yoroshiku"), CONTINUE, LATER));
        result.add(turn(Speaker.ERIS, List.of(line("eris_friend_tsundere"), line("eris_not_scared", Argument.PLAYER)),
                wakeFirst ? CONTINUE : confirm(next), LATER));
        if (wakeFirst) {
            result.add(turn(Speaker.PERSONAL, line("wake_eris_first.turn_to_ruijerd"),
                    choice("talk_ruijerd_after_eris", next), LATER));
        }
        return List.copyOf(result);
    }

    private static Text line(String suffix, Argument... arguments) {
        return new Text(DIALOGUE + suffix, List.of(arguments));
    }

    private static Choice confirm(Action action) {
        return choice("continue_solo", action);
    }

    private static Choice choice(String suffix, Action action) {
        return new Choice(line("choice." + suffix), action);
    }

    private static Turn turn(Speaker speaker, Text page, Choice... choices) {
        return turn(speaker, List.of(page), choices);
    }

    private static Turn turn(Speaker speaker, List<Text> pages, Choice... choices) {
        return new Turn(speaker, pages, List.of(choices));
    }
}
