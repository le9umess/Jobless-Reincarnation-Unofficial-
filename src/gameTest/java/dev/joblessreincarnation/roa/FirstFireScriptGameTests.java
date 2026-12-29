package dev.joblessreincarnation.roa;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.roa.FirstFireScript.Action;
import dev.joblessreincarnation.roa.FirstFireScript.Argument;
import dev.joblessreincarnation.roa.FirstFireScript.Choice;
import dev.joblessreincarnation.roa.FirstFireScript.Speaker;
import dev.joblessreincarnation.roa.FirstFireScript.Text;
import dev.joblessreincarnation.roa.FirstFireScript.Turn;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FirstFireScriptGameTests {
    private static final String D = "dialogue.jobless_reincarnation.camp_ruijerd.";
    private static final String S = "speaker.jobless_reincarnation.camp_ruijerd.";
    private static final Pattern ARGUMENT = Pattern.compile("%([1-9][0-9]*)\\$s");

    @GameTest(template = "empty")
    public static void firstFireOnlyExposesLegalDialogueChoices(GameTestHelper h) {
        checkChoiceMatrix();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void firstFireTwoOrdersMeetWithoutReplayingTheSharedWake(GameTestHelper h) {
        checkStoryBranches();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void firstFireRoadLinesFollowTheRealMilestones(GameTestHelper h) {
        checkRoad();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void firstFireKeysAndArgumentsExistInBothLanguages(GameTestHelper h) throws IOException {
        checkTranslations();
        h.succeed();
    }

    static void checkChoiceMatrix() {
        for (int flags = 0; flags < 8; flags++) {
            boolean studied = (flags & 1) != 0;
            boolean witnessed = (flags & 2) != 0;
            boolean awake = (flags & 4) != 0;
            for (Step step : Step.values()) {
                var turns = FirstFireScript.turns(step, studied, witnessed, awake);
                require(!turns.isEmpty(), "Missing turns for " + step);
                var advancing = new HashSet<Action>();
                for (int index = 0; index < turns.size(); index++) {
                    Turn turn = turns.get(index);
                    require(!turn.pages().isEmpty() && turn.pages().size() <= NpcDialoguePayload.MAX_PAGES
                            && turn.choices().size() <= NpcDialoguePayload.MAX_CHOICES, "Payload limit at " + step);
                    require(turn.speaker() != Speaker.PERSONAL || turn.pages().size() == 1,
                            "Personal sessions accept one page");
                    var actions = new HashSet<Action>();
                    var labels = new HashSet<String>();
                    for (Choice choice : turn.choices()) {
                        Action action = choice.action();
                        actions.add(action);
                        require(labels.add(choice.label().key()), "Duplicate choice label at " + step);
                        Step next = action.next();
                        if (next != null || action == Action.DEPART) {
                            require(index == turns.size() - 1, "A middle turn changed checkpoint at " + step);
                            require(next == null || step.canAdvanceTo(next), "Skipped checkpoint " + step + " -> " + next);
                            require(advancing.add(action), "Duplicate checkpoint confirmation at " + step);
                        }
                    }
                    if (!turn.choices().isEmpty()) {
                        require(actions.contains(Action.LATER), "No polite exit at " + step);
                    }
                }
                require(advancing.equals(expectedConfirmations(step, awake)), "Unexpected choices at " + step);

                Set<String> keys = keys(turns);
                require(studied || !keys.contains(D + "choice.heard_roxy"), "Claimed Roxy as an untaught player");
                if (!witnessed) {
                    require(!keys.contains(D + "r_greet_1") && !keys.contains(D + "choice.ask_where")
                            && !keys.contains(D + "choice.ask_thanks") && !keys.contains(D + "r_promise_home")
                            && !keys.contains(D + "entry.opening_sleeping") && !keys.contains(D + "eris_panic"),
                            "Used the first-arrival story for a non-witness at " + step);
                }
                if (awake) {
                    require(!keys.contains(D + "eris_wake_relief") && !keys.contains(D + "entry.opening_sleeping")
                            && !keys.contains(D + "wake_eris_first.bridge"), "Replayed a waking scene at " + step);
                }
            }
        }
        require(Action.CONTINUE.next() == null && Action.LATER.next() == null && Action.DEPART.next() == null,
                "Reading, postponing, and starting movement cannot confirm a checkpoint");
    }

    private static Set<Action> expectedConfirmations(Step step, boolean awake) {
        return switch (step) {
            case NEW -> awake ? Set.of(Action.ASK_FIRST) : Set.of(Action.ASK_FIRST, Action.WAKE_FIRST);
            case ASK_FIRST -> Set.of(Action.CALM_AFTER_ASK);
            case WAKE_FIRST -> Set.of(Action.NAME_AFTER_WAKE);
            case CALM_AFTER_ASK, NAME_AFTER_WAKE -> Set.of(Action.FRIENDS);
            case FRIENDS -> Set.of(Action.READY);
            case READY -> Set.of(Action.DEPART);
            case TRAVELLING, WARNED, CLEARED, VILLAGE -> Set.of();
        };
    }

    static void checkStoryBranches() {
        var asks = FirstFireScript.turns(Step.ASK_FIRST, true, true, false);
        var wake = FirstFireScript.turns(Step.WAKE_FIRST, false, true, false);
        var afterWake = FirstFireScript.turns(Step.NAME_AFTER_WAKE, false, true, true);
        var afterAsk = FirstFireScript.turns(Step.CALM_AFTER_ASK, true, true, false);
        String handoff = D + "wake_eris_first.turn_to_ruijerd";
        require(!keys(afterWake).contains(handoff), "Fresh waking narration replayed on reopening NAME_AFTER_WAKE");
        require(wake.getLast().speaker() == Speaker.PERSONAL
                && wake.getLast().pages().getFirst().key().equals(handoff),
                "Fresh wake-first handoff must precede the durable NAME_AFTER_WAKE confirmation");
        require(keys(asks).containsAll(Set.of(D + "r_greet_1", D + "choice.heard_roxy", D + "choice.ask_where")),
                "Ask-first branch with actual Roxy study");
        var taught = asks.stream().filter(turn -> turn.choices().stream()
                .anyMatch(choice -> choice.label().key().equals(D + "choice.heard_roxy"))).findFirst().orElseThrow();
        require(taught.choices().stream().anyMatch(choice -> choice.label().key().equals(D + "choice.heard_rumor")
                && choice.action() == Action.CONTINUE), "Even a taught player can give the neutral answer");
        require(keys(wake).contains(D + "wake_eris_first.bridge") && keys(wake).contains(D + "eris_wake_relief")
                && keys(afterWake).contains(D + "choice.heard_rumor") && keys(afterWake).contains(D + "r_location"),
                "Wake-first branch calms Eris before asking Ruijerd");
        require(keys(wake).contains(D + "r_yoroshiku") && keys(afterAsk).contains(D + "r_yoroshiku"),
                "Both orders include the first mutual greeting");
        require(lastAdvancing(asks) == Step.CALM_AFTER_ASK && lastAdvancing(afterAsk) == Step.FRIENDS
                && lastAdvancing(wake) == Step.NAME_AFTER_WAKE && lastAdvancing(afterWake) == Step.FRIENDS,
                "Both confirmed branches lead to the same FRIENDS checkpoint");
        require(afterAsk.stream().flatMap(turn -> turn.pages().stream()).anyMatch(t ->
                t.key().equals(D + "eris_not_scared") && t.arguments().equals(List.of(Argument.PLAYER))),
                "Eris names the actual speaker's conversation partner through the player slot");

        var lateAsk = FirstFireScript.turns(Step.ASK_FIRST, false, false, true);
        var lateCalm = FirstFireScript.turns(Step.CALM_AFTER_ASK, false, false, true);
        require(keys(lateAsk).contains(D + "late_intro_ruijerd") && keys(lateCalm).contains(D + "late_intro_eris")
                && lastAdvancing(lateAsk) == Step.CALM_AFTER_ASK && lastAdvancing(lateCalm) == Step.FRIENDS,
                "A late player can make their own confirmations while the shared companions stay awake");
        var rejoin = FirstFireScript.turns(Step.WAKE_FIRST, false, true, true);
        require(!keys(rejoin).contains(D + "eris_panic") && !keys(rejoin).contains(handoff)
                && lastAdvancing(rejoin) == Step.NAME_AFTER_WAKE,
                "An already accepted wake-first order resumes without redoing the panic");

        require(!FirstFireScript.knowsRuijerd(Step.NEW) && !FirstFireScript.knowsRuijerd(Step.ASK_FIRST)
                && !FirstFireScript.knowsRuijerd(Step.WAKE_FIRST)
                && FirstFireScript.knowsRuijerd(Step.CALM_AFTER_ASK)
                && FirstFireScript.knowsRuijerd(Step.NAME_AFTER_WAKE), "Restore names from a confirmed checkpoint");
        Turn name = asks.stream().filter(Turn::introducesRuijerd).findFirst().orElseThrow();
        require((S + "stranger").equals(name.speakerKey(false)) && (S + "ruijerd").equals(name.speakerKey(true))
                && lateAsk.getFirst().introducesRuijerd(), "Display the stranger label until the owner hears his name");
    }

    private static Step lastAdvancing(List<Turn> turns) {
        return turns.getLast().choices().stream().map(Choice::action).map(Action::next)
                .filter(next -> next != null).findFirst().orElseThrow();
    }

    static void checkRoad() {
        require(!keys(FirstFireScript.turns(Step.READY, true, true, true)).contains(D + "r_move_out"),
                "Waiting at the fire never claims a departure");
        for (Step step : List.of(Step.TRAVELLING, Step.WARNED, Step.CLEARED, Step.VILLAGE)) {
            var turns = FirstFireScript.turns(step, true, true, true);
            require(turns.stream().allMatch(t -> t.choices().isEmpty()), "Road narration has an advancing button");
            Set<String> keys = keys(turns);
            require(keys.contains(D + "r_halt_danger") == (step == Step.WARNED), "Warning outside the halt");
            require(keys.contains(D + "r_cleared_come") == (step == Step.CLEARED), "Clearance before proof");
            require(keys.contains(D + "r_arrived_village") == (step == Step.VILLAGE), "Arrival before reaching the village");
        }
        Text warn = FirstFireScript.turns(Step.WARNED, false, false, true).getFirst().pages().getFirst();
        require(warn.arguments().equals(List.of(Argument.DIRECTION))
                && FirstFireScript.dangerClue().arguments().equals(warn.arguments())
                && FirstFireScript.roadHint().arguments().equals(List.of(Argument.WAYPOINT)),
                "Speech, accessible warning, and diary preserve their real direction or landmark");
    }

    static int checkTranslations() throws IOException {
        Set<Text> all = new HashSet<>();
        for (Step step : Step.values()) {
            for (int flags = 0; flags < 8; flags++) {
                for (Turn turn : FirstFireScript.turns(step, (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0)) {
                    all.addAll(turn.pages());
                    turn.choices().forEach(choice -> all.add(choice.label()));
                    if (turn.speaker() != Speaker.PERSONAL) {
                        all.add(new Text(turn.speakerKey(false), List.of()));
                        all.add(new Text(turn.speakerKey(true), List.of()));
                    }
                }
            }
        }
        all.add(new Text(FirstFire.MSG + "road_wait_player", List.of()));
        all.add(FirstFireScript.dangerClue());
        all.add(FirstFireScript.roadHint());
        for (String code : List.of("zh_cn", "en_us")) {
            JsonObject lang = readLanguage(code);
            for (Text line : all) {
                var value = lang.get(line.key());
                require(value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                        && !value.getAsString().isBlank(), "Missing " + code + " " + line.key());
                var indexes = new HashSet<Integer>();
                var matches = ARGUMENT.matcher(value.getAsString());
                while (matches.find()) {
                    int index = Integer.parseInt(matches.group(1));
                    require(index <= line.arguments().size(), "Unbound " + code + " placeholder in " + line.key());
                    indexes.add(index);
                }
                require(indexes.size() == line.arguments().size()
                        && !ARGUMENT.matcher(value.getAsString()).replaceAll("").contains("%"),
                        "Mismatched " + code + " arguments in " + line.key());
            }
        }
        return all.size();
    }

    private static JsonObject readLanguage(String code) throws IOException {
        String resource = "/assets/jobless_reincarnation/lang/" + code + ".json";
        try (var stream = FirstFireScript.class.getResourceAsStream(resource)) {
            require(stream != null, "Missing language file " + resource);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static Set<String> keys(List<Turn> turns) {
        Set<String> keys = new HashSet<>();
        for (Turn turn : turns) {
            turn.pages().forEach(line -> keys.add(line.key()));
            turn.choices().forEach(choice -> keys.add(choice.label().key()));
        }
        return keys;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
