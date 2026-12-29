package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.npc.FireTutorGuidance;
import dev.joblessreincarnation.npc.GraduationExam;
import dev.joblessreincarnation.npc.GraduationExamData;
import dev.joblessreincarnation.npc.GraduationExcursion;
import dev.joblessreincarnation.npc.GraduationJourney;
import dev.joblessreincarnation.npc.GraduationView;
import dev.joblessreincarnation.npc.IcicleLesson;
import dev.joblessreincarnation.npc.TutorGuidance;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.LegacyOmenNotice;
import dev.joblessreincarnation.roa.RoaEra;
import dev.joblessreincarnation.roa.RoaProgress;
import dev.joblessreincarnation.roa.RoaStory;
import dev.joblessreincarnation.roa.RoaStudy;
import dev.joblessreincarnation.roa.VoyageEstate;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import dev.joblessreincarnation.roa.coach.RoaCoachEntity;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.FirstArrival;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** Permanent personal evidence and today's possible suggestions are independent. */
record DiaryFacts(Set<Fact> earned, Set<When> conditions) {
    enum Fact implements StringRepresentable {
        BIRTH(StoryAdvancements.ROOT), GREYRAT_HOME(StoryAdvancements.GREYRAT_HOME),
        FIRST_SPELL(StoryAdvancements.FIRST_SPELL), FIRST_SWORD_LESSON(StoryAdvancements.FIRST_SWORD_LESSON),
        MEET_SYLPHIETTE(StoryAdvancements.MEET_SYLPHIETTE), SYLPHIETTE_FIRST_LESSON(StoryAdvancements.SYLPHIETTE_FIRST_LESSON),
        PAUL_DUEL(StoryAdvancements.PAUL_DUEL), MIRE_SLOW(StoryAdvancements.MIRE_SLOW), WATER_SHIELD_BLOCK(StoryAdvancements.WATER_SHIELD_BLOCK),
        WATER_COURSE, FIRE_COURSE, ICICLE_COURSE, EXAM_INVITATION, EXAM_MEETING, EXAM_DEMONSTRATION,
        GRADUATION(StoryAdvancements.CUMULONIMBUS),
        ROA_DEPARTURE, ROA_ARRIVAL, ROA_TUTOR, ROA_FIRST_LESSON, ROA_SUNDAY,
        ROA_BANQUET, ROA_ALIGNED, ROA_BIRTHDAY10, ROA_TURNING_POINT, TP1_ARRIVAL,
        CAMP_RUIJERD, MIGURD_VILLAGE,
        SURVEY_BONES, SURVEY_SALT_FALL, SURVEY_HUNTERS, SURVEY_WRECK, SURVEY_MINE, SURVEY_RUINS,
        CREATURE_SPIRAL_CARABID, CREATURE_PAX_COYOTE, CREATURE_GREAT_TORTOISE, CREATURE_ACID_WOLF;

        boolean wild() { return this == CREATURE_SPIRAL_CARABID || this == CREATURE_PAX_COYOTE
                || this == CREATURE_GREAT_TORTOISE || this == CREATURE_ACID_WOLF; }

        boolean survey() { return this == SURVEY_BONES || this == SURVEY_SALT_FALL || this == SURVEY_HUNTERS
                || this == SURVEY_WRECK || this == SURVEY_MINE || this == SURVEY_RUINS; }

        final ResourceLocation advancement;
        Fact() { this(null); }
        Fact(ResourceLocation advancement) { this.advancement = advancement; }
        @Override public String getSerializedName() { return name().toLowerCase(Locale.ROOT); }
    }

    enum When {
        ALWAYS, VILLAGE_HOME, COURTYARD_LESSON, TREE_VISIT, PRACTICE, EXAM_READY, INVITED, BOOKED, BEFORE_DAWN,
        AT_GATE, REBOOK, DEPART, DEMONSTRATING, EXAMINING, TEACHER_RETURNING, GIFT_PENDING, GRADUATED,
        ROA_PAUL, ROA_PREPARE, ROA_LETTER, ROA_RETRY, ROA_RETRY_CITY, ROA_GATE, ROA_MEET, ROA_MAGIC, ROA_ACCEPT, ROA_LESSON,
        ROA_BASIC_1, ROA_BASIC_2, ROA_BASIC_3, ROA_BASIC_4, ROA_SUNDAY, ROA_BANQUET,
        ROA_WANDS, ROA_WANDS_NEED_ERIS, ROA_WANDS_NEED_GHISLAINE, ROA_TIMESKIP, ROA_BDAY10,
        ROA_BDAY10_LATER, ROA_CLAIM_STAFF, ROA_OMEN, ROA_COMPLETE_060, ROA_COMPLETE_070, VOYAGE_RECORD_INVALID, VOYAGE_READY, VOYAGE_STAFF, VOYAGE_LESSON, SHARED_TP1
    }

    DiaryFacts {
        earned = Set.copyOf(earned);
        conditions = Set.copyOf(conditions);
    }

    static boolean named(ServerPlayer player) {
        return player.hasData(ModAttachments.NAMING) && player.getData(ModAttachments.NAMING).settled();
    }

    static boolean showsSharedChapter(ServerPlayer player) {
        var level = player.serverLevel();
        var server = level.getServer();
        if (!server.isSameThread()) return false;
        boolean online = player.connection != null && player.connection.player == player
                && !player.isFakePlayer() && !player.isRemoved() && !player.hasDisconnected()
                && player.connection.isAcceptingMessages()
                && server.getPlayerList().getPlayer(player.getUUID()) == player;
        return showsSharedChapter(DemonWorlds.phase(level), server.isDedicatedServer() || server.isPublished(),
                named(player), online);
    }

    static boolean showsSharedChapter(DemonWorlds.Phase phase, boolean multiplayer, boolean named, boolean online) {
        return phase == DemonWorlds.Phase.OPEN && multiplayer && named && online;
    }

    static DiaryFacts read(ServerPlayer player) {
        return read(player, null);
    }

    static DiaryFacts read(ServerPlayer player, @Nullable FirstArrival firstArrival) {
        return read(player, firstArrival, null);
    }

    static DiaryFacts read(ServerPlayer player, @Nullable FirstArrival firstArrival,
                           @Nullable FirstFireProgress firstFire) {
        var facts = EnumSet.noneOf(Fact.class);
        for (var fact : Fact.values()) {
            if (fact.advancement != null && StoryAdvancements.hasCompleted(player, fact.advancement)) facts.add(fact);
        }
        // Entry alone cannot establish that the naming screen has been answered.
        if (!named(player)) facts.remove(Fact.BIRTH);

        // These older receipts describe the very same event as their later advancement.
        if (player.hasData(ModAttachments.SWORD_TRAINING) && player.getData(ModAttachments.SWORD_TRAINING).recognized())
            facts.add(Fact.FIRST_SWORD_LESSON);
        boolean won = player.hasData(ModAttachments.PAUL_DUEL_PROGRESS) && player.getData(ModAttachments.PAUL_DUEL_PROGRESS).won();
        if (won) facts.add(Fact.PAUL_DUEL);
        var progress = RoaStory.read(player);
        boolean preparing = won && !progress.departed();
        boolean knowsSpell = false;
        if (preparing || !facts.contains(Fact.FIRST_SPELL)) {
            for (var spell : SpellCatalog.values()) if (spell.knows(player)) {
                facts.add(Fact.FIRST_SPELL);
                knowsSpell = true;
                break;
            }
        }
        if (TutorGuidance.snapshot(player).claimed()) facts.add(Fact.WATER_COURSE);
        if (FireTutorGuidance.snapshot(player).stage() == FireTutorGuidance.Stage.COMPLETE) facts.add(Fact.FIRE_COURSE);
        if (IcicleLesson.progress(player).complete()) facts.add(Fact.ICICLE_COURSE);

        var world = player.serverLevel().getServer().overworld();
        var calendar = GraduationExamData.existing(world);
        if (calendar != null && calendar.readable()) {
            var id = player.getUUID();
            var stage = calendar.entry(id).stage(); // The first real meeting survives a later booking.
            if (stage != GraduationExamData.Stage.UNSEEN) facts.add(Fact.EXAM_INVITATION);
            if (stage == GraduationExamData.Stage.MET) facts.add(Fact.EXAM_MEETING);
            if (calendar.demonstrationSeen(id)) facts.add(Fact.EXAM_DEMONSTRATION);
            if (calendar.passed(id)) facts.add(Fact.GRADUATION);
        }

        addRoaFacts(facts, progress);

        var plan = player.level().dimension() == Level.OVERWORLD ? GraduationJourney.villagePlan(world) : null;
        boolean village = plan != null && world.getWorldBorder().isWithinBounds(plan.centre());
        var villageData = village ? BuenaVillageData.get(world) : null;
        boolean teacher = villageData != null && (calendar == null || calendar.readable() && !calendar.teacherMissing())
                && GraduationJourney.plannedTutorId(plan).equals(villageData.residents().get("roxy_tutor"));
        var exam = GraduationExam.observe(player);
        if (teacher && !exam.teacherReturning() && GraduationExcursion.observeTeacherOccupied(world)) {
            // Only the student actually in the field can be advised to follow or speak to the teacher there.
            teacher = switch (exam.stage()) {
                case EXCURSION, DEMONSTRATING, READY_TO_DEMO, EXAMINING -> true;
                default -> false;
            };
        }
        var study = RoaStudy.read(player);
        boolean hasCity = (won || progress.visited() || progress.departed() || progress.ride().isPresent())
                && RoaStory.world(world) != null;
        if (hasCity) addStudyFacts(facts, progress, study);
        var current = suggestions(facts, exam, village, teacher);
        if (hasCity && player.serverLevel() == world) {
            boolean aboard = player.getVehicle() instanceof RoaCoachEntity coach
                    && progress.ride().filter(r -> r.line() == RoaProgress.Line.ESCORT && coach.matches(player, r.id())).isPresent();
            boolean ready = preparing && knowsSpell && player.getInventory().countItem(ModContent.TRAINING_STAFF.get()) > 0;
            if (!progress.tutor() || RoaEra.consistent(player))
                current = journeyAdvice(current, progress, won, ready, aboard, study, DemonWorlds.phase(world));
        }
        // Global availability is not a personal memory. A new arrival can travel
        // without receiving a fictitious class, birthday or sky-omen page.
        if (DemonWorlds.phase(world) == DemonWorlds.Phase.OPEN && player.serverLevel() == world
                && !current.stream().anyMatch(DiaryFacts::appointment)) {
            boolean aligned = RoaEra.consistent(player);
            current = Set.of(aligned && VoyageEstate.needsStaff(player) ? When.VOYAGE_STAFF
                    : aligned && RoaLessons.missingAtCamp(progress, study) ? When.VOYAGE_LESSON : When.VOYAGE_READY);
        }
        if (showsSharedChapter(player)) {
            var chapter = EnumSet.of(When.SHARED_TP1);
            chapter.addAll(current);
            current = chapter;
        }
        if (firstArrival != null && firstArrival.arrivedFor(player)) facts.add(Fact.TP1_ARRIVAL);
        if (firstFire != null) {
            addFirstFireFacts(facts, firstFire, DemonWorlds.identity(world).orElse(null), player.getUUID());
        }
        for (var kind : IslandDiscovery.memories(player)) {
            facts.add(switch (kind) {
                case BONES -> Fact.SURVEY_BONES;
                case SALT_FALL -> Fact.SURVEY_SALT_FALL;
                case HUNTERS -> Fact.SURVEY_HUNTERS;
                case WRECK -> Fact.SURVEY_WRECK;
                case MINE -> Fact.SURVEY_MINE;
                case RUINS -> Fact.SURVEY_RUINS;
            });
        }
        if (player.hasData(ModAttachments.DIARY) && DemonWorlds.phase(world) == DemonWorlds.Phase.OPEN) {
            DemonWorlds.identity(world).ifPresent(id ->
                    WildNotes.addFacts(facts, player.getData(ModAttachments.DIARY), id, player.getUUID()));
        }
        return new DiaryFacts(facts, current);
    }

    /** The first-fire service supplies a receipt already verified against the current opening batch. */
    static void addFirstFireFacts(Set<Fact> facts, @Nullable FirstFireProgress receipt,
                                  @Nullable UUID world, UUID player) {
        if (receipt == null || !receipt.player().equals(player) || !receipt.world().equals(world)) return;
        var step = receipt.step();
        if (step.compareTo(FirstFireProgress.Step.FRIENDS) >= 0) facts.add(Fact.CAMP_RUIJERD);
        if (step.compareTo(FirstFireProgress.Step.VILLAGE) >= 0) facts.add(Fact.MIGURD_VILLAGE);
    }

    private static boolean appointment(When value) {
        return switch (value) {
            case BOOKED, BEFORE_DAWN, AT_GATE, DEPART, DEMONSTRATING, EXAMINING, TEACHER_RETURNING, GIFT_PENDING -> true;
            default -> false;
        };
    }

    static void addStudyFacts(Set<Fact> facts, RoaProgress progress, RoaStudy study) {
        if (!study.usable(progress)) return;
        if (study.wroteLedger()) facts.add(Fact.ROA_SUNDAY);
        if (study.bothGiven()) facts.add(Fact.ROA_BANQUET);
        if (study.afterJump() && study.missedAt() != null) facts.add(Fact.ROA_ALIGNED);
        if (study.claimed()) facts.add(Fact.ROA_BIRTHDAY10);
        if (LegacyOmenNotice.completed(progress, study)) facts.add(Fact.ROA_TURNING_POINT);
    }

    // Only the current reader's live route may replace ordinary advice. Keep appointments and field lessons visible.
    static Set<When> journeyAdvice(Set<When> current, RoaProgress progress, boolean won, boolean ready, boolean aboard) {
        return journeyAdvice(current, progress, won, ready, aboard, RoaStudy.EMPTY, DemonWorlds.Phase.LEGACY);
    }

    static Set<When> journeyAdvice(Set<When> current, RoaProgress progress, boolean won, boolean ready,
                                   boolean aboard, RoaStudy study, DemonWorlds.Phase phase) {
        if (current.stream().anyMatch(DiaryFacts::appointment)) return current;
        if (progress.needsEscortRetry()) return Set.of(progress.canResumeAtRoa() ? When.ROA_RETRY_CITY : When.ROA_RETRY);
        if (progress.ride().isPresent()) {
            return aboard && progress.stage() == RoaProgress.Stage.AWAKE ? Set.of(When.ROA_LETTER) : Set.of();
        }
        return switch (progress.stage()) {
            case HOME -> won ? Set.of(ready ? When.ROA_PAUL : When.ROA_PREPARE) : current;
            case AWAKE, LETTER_READ -> Set.of();
            case AT_ESTATE -> Set.of(When.ROA_GATE);
            case ADMITTED -> Set.of(When.ROA_MEET);
            case CHALLENGE -> Set.of(When.ROA_MAGIC);
            case SHOWN -> Set.of(When.ROA_ACCEPT);
            case TUTOR -> {
                if (!study.usable(progress)) yield current;
                if (study.checkpoint() == RoaStudy.Checkpoint.LEDGER) yield Set.of(When.ROA_BANQUET);
                if (study.checkpoint() == RoaStudy.Checkpoint.DANCE) {
                    if (study.bothGiven()) yield Set.of(When.ROA_TIMESKIP);
                    if (study.givenEris()) yield Set.of(When.ROA_WANDS_NEED_GHISLAINE);
                    if (study.givenGhislaine()) yield Set.of(When.ROA_WANDS_NEED_ERIS);
                    yield Set.of(When.ROA_WANDS);
                }
                if (study.checkpoint() == RoaStudy.Checkpoint.TWO_YEARS)
                    yield Set.of(study.missedAt() == null ? When.ROA_BDAY10 : When.ROA_BDAY10_LATER);
                if (study.checkpoint() == RoaStudy.Checkpoint.BIRTHDAY)
                    yield Set.of(study.claimed() ? When.ROA_OMEN : When.ROA_CLAIM_STAFF);
                if (study.checkpoint() == RoaStudy.Checkpoint.OMEN) {
                    if (!LegacyOmenNotice.completed(progress, study)) yield current;
                    yield Set.of(switch (phase) {
                        case LEGACY -> When.ROA_COMPLETE_060;
                        case SEALED, OPEN -> When.ROA_COMPLETE_070;
                        case INVALID -> When.VOYAGE_RECORD_INVALID;
                    });
                }
                yield Set.of(switch (Integer.bitCount(progress.courses() & RoaStudy.COURSES)) {
                    case 0 -> When.ROA_LESSON;
                    case 1 -> When.ROA_BASIC_1;
                    case 2 -> When.ROA_BASIC_2;
                    case 3 -> When.ROA_BASIC_3;
                    case 4 -> When.ROA_BASIC_4;
                    default -> When.ROA_SUNDAY;
                });
            }
        };
    }

    // A player may visit Roa independently before speaking to Paul.
    static void addRoaFacts(Set<Fact> facts, RoaProgress progress) {
        if (progress.departed()) facts.add(Fact.ROA_DEPARTURE);
        if (progress.visited()) facts.add(Fact.ROA_ARRIVAL);
        if (progress.tutor()) facts.add(Fact.ROA_TUTOR);
        if (progress.lessonStarted()) facts.add(Fact.ROA_FIRST_LESSON);
    }

    static Set<When> suggestions(Set<Fact> facts, GraduationView exam, boolean village, boolean teacher) {
        var can = EnumSet.of(When.ALWAYS);
        if (facts.contains(Fact.GRADUATION)) can.add(When.GRADUATED);
        if (village && teacher) {
            When arrangement = switch (exam.stage()) {
                case READY -> When.EXAM_READY;
                case INVITED -> When.INVITED;
                case BOOKED, AT_HOME, EN_ROUTE, DELAYED, RETURNING_BOOKED -> When.BOOKED;
                case WAIT_DAWN -> When.BEFORE_DAWN;
                case AT_GATE -> When.AT_GATE;
                case POSTPONED, LAPSED, TEACHER_LATE, MET_REBOOK, DEMONSTRATION_SEEN, RETURNING_REBOOK -> When.REBOOK;
                case MET -> When.DEPART;
                case EXCURSION, READY_TO_DEMO, DEMONSTRATING -> When.DEMONSTRATING;
                case EXAMINING -> When.EXAMINING;
                case GIFT_PENDING -> When.GIFT_PENDING;
                default -> null;
            };
            if (arrangement != null) can.add(arrangement);
            if (exam.teacherReturning() && (facts.contains(Fact.EXAM_INVITATION) || facts.contains(Fact.ICICLE_COURSE)))
                can.add(When.TEACHER_RETURNING);
            if (!exam.teacherReturning() && !facts.contains(Fact.ICICLE_COURSE)) can.add(When.COURTYARD_LESSON);
        }
        if (village && facts.contains(Fact.FIRST_SPELL) && !facts.contains(Fact.MEET_SYLPHIETTE)) can.add(When.TREE_VISIT);
        if (village && !facts.contains(Fact.FIRST_SPELL) && !facts.contains(Fact.GREYRAT_HOME)
                && !facts.contains(Fact.FIRST_SWORD_LESSON)) can.add(When.VILLAGE_HOME);
        if (facts.contains(Fact.FIRST_SPELL) || facts.contains(Fact.FIRST_SWORD_LESSON)) can.add(When.PRACTICE);
        return can;
    }
}
