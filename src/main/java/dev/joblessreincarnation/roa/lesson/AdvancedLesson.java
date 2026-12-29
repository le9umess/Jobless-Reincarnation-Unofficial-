package dev.joblessreincarnation.roa.lesson;

import static dev.joblessreincarnation.roa.lesson.RoaLessons.*;

import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.roa.RoaActor;
import java.util.List;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;

/** Per-lesson decisions and reactions. All callbacks refer to the original reservation. */
final class AdvancedLesson {
    private enum Part { READING_NOTICE, BORROW, STEADY, FLAME, CURTAIN, RETRY, DRILL, RESPONSE }
    private static final int FIRE_TICKS = 120;
    static final int REACTION_TICKS = 300;
    private final Lesson lesson;
    private final String prefix;
    private final boolean flashback;
    private Part part;
    private RoaActor speaker;
    private AdvancedLessonCourt court;
    private CourtSparring spar;
    private long since;
    private boolean first, second, waiting;

    AdvancedLesson(Lesson lesson, boolean flashback) {
        this.lesson = lesson;
        this.flashback = flashback;
        prefix = switch (lesson.course) {
            case READING -> "adv_reading.";
            case ARITHMETIC -> "adv_arithmetic.";
            case MAGIC -> "adv_magic.";
            case FOOTWORK -> "adv_footwork.";
            case SPARRING -> "adv_sparring.";
            default -> throw new IllegalArgumentException("Unknown lesson " + lesson.course);
        };
    }

    String key(String suffix) { return lesson.line(prefix + suffix); }
    String opening() { return key(flashback ? "flashback" : "start"); }

    private void enter(Part next) {
        part = next;
        since = lesson.world.getGameTime();
        lesson.advancedPhase();
    }

    void startStudy(RoaActor actor) {
        speaker = actor;
        ask(switch (lesson.course) {
            case READING -> Part.READING_NOTICE;
            case ARITHMETIC -> Part.BORROW;
            case MAGIC -> Part.STEADY;
            default -> throw new IllegalStateException("Not a classroom course");
        }, true);
    }

    void startCourt() {
        enter(Part.DRILL);
        if (lesson.course == SPARRING) {
            spar = new CourtSparring(lesson, lesson.city(), this);
        } else {
            court = new AdvancedLessonCourt(lesson, this);
            court.begin();
        }
    }

    boolean sparring() { return part == Part.DRILL && spar != null; }

    void contact() {
        if (sparring()) spar.contact();
    }

    void release() {
        if (spar != null) {
            var active = spar;
            spar = null;
            active.release();
        }
    }

    void remind(RoaActor actor) {
        if (!lesson.ready() || NpcDialogues.reading(lesson.player)) return;
        if (part == Part.FLAME && waiting) {
            speaker = actor;
            ask(Part.CURTAIN, false);
        } else if (part == Part.DRILL || part == Part.RESPONSE || part == Part.FLAME) {
            offer(actor, text("continue"), choice("resume", () -> {}), choice("stop", () -> stop(lesson)));
        }
    }

    private void offer(RoaActor actor, Component body, Option... choices) {
        offer(actor, List.of(body), choices);
    }

    private void offer(RoaActor actor, List<Component> pages, Option... choices) {
        if (lesson.camp != null) {
            var prompt = Component.empty();
            for (var page : pages) {
                if (!prompt.getSiblings().isEmpty()) prompt.append("\n");
                prompt.append(page);
            }
            lesson.ask(actor, prompt, choices);
            return;
        }
        Part expected = part;
        NpcDialogues.scene(lesson.player, actor,
                () -> part == expected && current(lesson) && lesson.includes(actor), pages, choices);
    }

    private Option option(String suffix, Runnable select) {
        Part expected = part;
        return choice(key(suffix), () -> {
            if (!current(lesson) || part != expected) return;
            if (!lesson.ready() || lesson.camp == null && !NpcDialogues.validSpeaker(lesson.player, speaker)) {
                stop(lesson);
                return;
            }
            if (part == Part.CURTAIN && lesson.world.getGameTime() - since >= REACTION_TICKS) {
                wrong("step2_wrong", Part.CURTAIN);
                return;
            }
            select.run();
        });
    }

    private void ask(Part next, boolean intro) {
        enter(next);
        waiting = false;
        String question = switch (next) {
            case STEADY -> "step1_question";
            case CURTAIN -> "step2_question";
            default -> "question";
        };
        Component prompt = text(key(question));
        var body = intro ? List.of(text(opening()), prompt) : List.of(prompt);
        var exit = choice("stop", () -> stop(lesson));
        switch (next) {
            case READING_NOTICE -> offer(speaker, body, option("opt_unit", this::respond),
                    option("opt_place", () -> wrong("wrong_place", next)),
                    option("opt_price", () -> wrong("wrong_price", next)), exit);
            case BORROW -> offer(speaker, body, option("opt_borrow", this::respond),
                    option("opt_swap", () -> wrong("wrong_swap", next)), exit);
            case STEADY -> offer(speaker, body, option("step1_opt_steady", this::formFlame),
                    option("step1_opt_rush", () -> wrong("step1_wrong", next)), exit);
            case CURTAIN -> offer(speaker, body, option("step2_opt_stop", this::respond),
                    option("step2_opt_praise", () -> wrong("step2_wrong", next)), exit);
            default -> throw new IllegalStateException("Not a question");
        }
    }

    private void wrong(String hint, Part retry) {
        if (lesson.course == MAGIC) smoke();
        enter(Part.RETRY);
        offer(speaker, text(key(hint)), choice("retry", () -> {
            if (!current(lesson) || part != Part.RETRY) return;
            if (lesson.ready()) ask(retry, false);
            else stop(lesson);
        }), choice("stop", () -> stop(lesson)));
    }

    private void formFlame() {
        enter(Part.FLAME);
        lesson.eris.swing(InteractionHand.MAIN_HAND);
        lesson.tell(lesson.eris, key("eris_fire"));
    }

    private Vec3 palm() {
        Vec3 forward = Vec3.directionFromRotation(0, lesson.eris.yBodyRot);
        return lesson.eris.getEyePosition().add(forward.scale(.46)).add(-forward.z * .20, -.32, forward.x * .20);
    }

    private void smoke() {
        var p = palm();
        lesson.world.sendParticles(lesson.player, ParticleTypes.SMOKE, true, p.x, p.y, p.z, 5, .09, .07, .09, .01);
    }

    // Only the pupil sees these short-lived particles. There is no projectile, spell or fire block.
    private void flame(long age) {
        if (age % 3 == 0 && age < FIRE_TICKS) {
            var point = palm();
            double radius = Math.min(.14, .02 + age * .003);
            double a = age * .38;
            lesson.world.sendParticles(lesson.player, ParticleTypes.FLAME, true,
                    point.x + Math.cos(a) * radius, point.y + Math.sin(a) * radius, point.z, 2, .025, .03, .025, .002);
            if (age >= FIRE_TICKS - 24) {
                double t = (age - FIRE_TICKS + 24) / 24.0;
                lesson.world.sendParticles(lesson.player, ParticleTypes.SMALL_FLAME, true,
                        point.x + .8 * t, point.y + .5 * t, point.z, 1, 0, 0, 0, .005);
            }
        }
        if (age < FIRE_TICKS) return;
        if (lesson.camp == null && !NpcDialogues.validSpeaker(lesson.player, speaker)) {
            RoaActor other = speaker == lesson.eris ? lesson.ghislaine : lesson.eris;
            if (!NpcDialogues.validSpeaker(lesson.player, other)) {
                if (!waiting) lesson.tell(lesson.eris, "talk_here");
                waiting = true;
                return;
            }
            speaker = other;
        }
        ask(Part.CURTAIN, false);
    }

    void respond() {
        if (!current(lesson) || part == Part.RESPONSE) return;
        if (lesson.course == MAGIC) smoke();
        if (part == Part.DRILL) lesson.clearHint();
        enter(Part.RESPONSE);
    }

    void tick(long now) {
        long age = now - since;
        boolean reading = NpcDialogues.reading(lesson.player);
        switch (part) {
            case READING_NOTICE, BORROW, STEADY, CURTAIN, RETRY -> {
                if (!lesson.readingQuestion()) stop(lesson);
                else if (part == Part.CURTAIN && age >= REACTION_TICKS) wrong("step2_wrong", Part.CURTAIN);
            }
            case FLAME -> { if (!reading) flame(age); }
            case DRILL -> {
                // The bout owns its confirmation and cancellation while a dialogue is open.
                if (spar != null) spar.tick(now);
                else if (!reading) court.tick(now);
            }
            case RESPONSE -> { if (!reading) feedback(age); }
        }
    }

    private void feedback(long age) {
        if (lesson.camp != null) {
            if (!first && age >= 1) {
                first = true;
                if (court == null) lesson.eris.swing(InteractionHand.MAIN_HAND);
                String reply = switch (lesson.course) {
                    case MAGIC -> "curtain_safe";
                    case SPARRING -> "close";
                    default -> "eris";
                };
                lesson.tell(lesson.eris, key(reply));
            } else if (first && age >= 76) lesson.finish(null);
            return;
        }
        if (!first && age >= 1) {
            first = true;
            boolean step = lesson.course == FOOTWORK;
            RoaActor actor = step ? lesson.ghislaine : lesson.eris;
            if (court == null && spar == null) actor.swing(InteractionHand.MAIN_HAND);
            String line = switch (lesson.course) {
                case MAGIC -> "curtain_safe";
                case FOOTWORK -> "ghislaine";
                case SPARRING -> "close";
                default -> "eris";
            };
            lesson.tell(actor, key(line));
        } else if (!second && age >= 42) {
            second = true;
            boolean step = lesson.course == FOOTWORK;
            RoaActor actor = step ? lesson.eris : lesson.ghislaine;
            actor.swing(InteractionHand.MAIN_HAND);
            String line = spar != null ? (spar.learnerWon() ? "ghislaine_win" : "ghislaine_loss")
                    : step ? "eris" : "ghislaine";
            lesson.tell(actor, key(line));
        } else if (second && age >= 76) {
            lesson.finish(lesson.ghislaine);
        }
    }
}
