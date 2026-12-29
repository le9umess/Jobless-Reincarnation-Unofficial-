package dev.joblessreincarnation.roa.lesson;

import static dev.joblessreincarnation.roa.lesson.RoaLessons.*;

import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.roa.CampCompanion;
import dev.joblessreincarnation.roa.RoaProgress;
import dev.joblessreincarnation.roa.RoaStory;
import dev.joblessreincarnation.roa.RoaStudy;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** A personal menu owns no actor. Only a selected, still-missing subject can reserve a seat. */
final class CampStudy {
    static final Component DIARY = Component.translatable("item.jobless_reincarnation.diary");
    private final ServerPlayer player;
    private final RoaProgress history;
    private final RoaStudy study;
    private NpcDialogues.PersonalTurn turn;

    CampStudy(ServerPlayer player) {
        this.player = player;
        history = RoaStory.read(player);
        study = RoaStudy.read(player);
    }

    static int missing(RoaProgress history, RoaStudy study) {
        if (!history.tutor() || history.ride().isPresent() || !study.usable(history)) return 0;
        return RoaStudy.COURSES & ~study.advancedCourses();
    }

    private boolean unchanged() {
        return history.equals(RoaStory.read(player)) && study.equals(RoaStudy.read(player));
    }

    boolean menu() {
        if (!unchanged() || !campEligible(player)) return false;
        int todo = missing(history, study);
        var options = new ArrayList<Option>(3);
        if ((todo & (READING | ARITHMETIC | MAGIC)) != 0) options.add(choice("camp.study", () -> subjects(false)));
        if ((todo & (FOOTWORK | SPARRING)) != 0) options.add(choice("camp.court", () -> subjects(true)));
        options.add(choice("leave", () -> {}));
        var progress = text("progress_header", Integer.bitCount(history.courses() & RoaStudy.COURSES),
                Integer.bitCount(study.advancedCourses()));
        return ask(text("camp.welcome").copy().append("\n").append(progress), options.toArray(Option[]::new));
    }

    private void subjects(boolean yard) {
        if (!unchanged() || !campEligible(player)) return;
        var options = new ArrayList<Option>(4);
        if (yard) {
            add(options, FOOTWORK, "footwork");
            add(options, SPARRING, "sparring");
        } else {
            add(options, READING, "reading");
            add(options, ARITHMETIC, "arithmetic");
            add(options, MAGIC, "magic");
        }
        options.add(choice("choose_back", this::menu));
        ask(text(yard ? "camp.court_intro" : "camp.study_intro"), options.toArray(Option[]::new));
    }

    private void add(List<Option> options, int bit, String key) {
        if ((missing(history, study) & bit) == 0) return;
        boolean higher = (history.courses() & bit) != 0;
        var label = higher ? text("ready_badge", text(key)) : text(key);
        options.add(new Option(label, () -> begin(bit, higher)));
    }

    private void begin(int bit, boolean higher) {
        if (!unchanged() || !campEligible(player) || !allows(bit, higher)) return;
        var centre = CampCompanion.centre(player);
        if (!inside(centre, player)) {
            NpcDialogues.travelNotice(player, DIARY, text("camp.near"));
            return;
        }
        var actor = CampCompanion.reserve(player);
        if (actor == null) {
            NpcDialogues.travelNotice(player, DIARY, text("camp.busy"));
            return;
        }
        var seat = new Seat(this, centre, () -> unchanged() && CampCompanion.held(player, actor),
                CampCompanion.releaseAction(player, actor));
        CampCompanion.whenStanding(player, actor, () -> {
            if (!unchanged() || !campEligible(player) || !inside(centre, player) || !allows(bit, higher)) {
                seat.release().run();
                return;
            }
            startCamp(player, actor, seat, bit, higher, earned -> earned == bit && unchanged() && allows(bit, higher)
                    && CampCompanion.held(player, actor) && VoyageService.atCampReady(player)
                    && (higher ? RoaStory.completeAdvanced(player, earned) : RoaStory.complete(player, earned)));
        });
    }

    private boolean allows(int bit, boolean higher) {
        return Integer.bitCount(bit) == 1 && (missing(history, study) & bit) != 0
                && ((history.courses() & bit) != 0) == higher;
    }

    static boolean inside(BlockPos centre, Entity actor) {
        return inside(centre, actor.position());
    }

    static boolean inside(BlockPos centre, Vec3 pos) {
        return Math.abs(pos.x - centre.getX() - .5) <= 6
                && Math.abs(pos.z - centre.getZ() - .5) <= 6
                && Math.abs(pos.y - centre.getY()) <= 1.5;
    }

    record Seat(CampStudy diary, BlockPos centre, BooleanSupplier held, Runnable release) {}

    boolean ask(Component prompt, Option... options) {
        dismiss();
        turn = NpcDialogues.personal(player, DIARY, prompt, options);
        return turn != null;
    }

    boolean reading() { return turn != null && turn.open(); }

    void dismiss() {
        if (turn != null) turn.dismiss();
        turn = null;
    }
}
