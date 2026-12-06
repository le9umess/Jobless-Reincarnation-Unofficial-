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
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.Level;

/** Permanent personal evidence and today's possible suggestions are independent. */
record DiaryFacts(Set<Fact> earned, Set<When> conditions) {
    enum Fact implements StringRepresentable {
        BIRTH(StoryAdvancements.ROOT), GREYRAT_HOME(StoryAdvancements.GREYRAT_HOME),
        FIRST_SPELL(StoryAdvancements.FIRST_SPELL), FIRST_SWORD_LESSON(StoryAdvancements.FIRST_SWORD_LESSON),
        MEET_SYLPHIETTE(StoryAdvancements.MEET_SYLPHIETTE), SYLPHIETTE_FIRST_LESSON(StoryAdvancements.SYLPHIETTE_FIRST_LESSON),
        PAUL_DUEL(StoryAdvancements.PAUL_DUEL), MIRE_SLOW(StoryAdvancements.MIRE_SLOW), WATER_SHIELD_BLOCK(StoryAdvancements.WATER_SHIELD_BLOCK),
        WATER_COURSE, FIRE_COURSE, ICICLE_COURSE, EXAM_INVITATION, EXAM_MEETING, EXAM_DEMONSTRATION,
        GRADUATION(StoryAdvancements.CUMULONIMBUS);

        final ResourceLocation advancement;
        Fact() { this(null); }
        Fact(ResourceLocation advancement) { this.advancement = advancement; }
        @Override public String getSerializedName() { return name().toLowerCase(Locale.ROOT); }
    }

    enum When {
        ALWAYS, VILLAGE_HOME, COURTYARD_LESSON, TREE_VISIT, PRACTICE, EXAM_READY, INVITED, BOOKED, BEFORE_DAWN,
        AT_GATE, REBOOK, DEPART, DEMONSTRATING, EXAMINING, TEACHER_RETURNING, GIFT_PENDING, GRADUATED
    }

    DiaryFacts {
        earned = Set.copyOf(earned);
        conditions = Set.copyOf(conditions);
    }

    static boolean named(ServerPlayer player) {
        return player.hasData(ModAttachments.NAMING) && player.getData(ModAttachments.NAMING).settled();
    }

    static DiaryFacts read(ServerPlayer player) {
        var facts = EnumSet.noneOf(Fact.class);
        for (var fact : Fact.values()) {
            if (fact.advancement != null && StoryAdvancements.hasCompleted(player, fact.advancement)) facts.add(fact);
        }
        // Entry alone cannot establish that the naming screen has been answered.
        if (!named(player)) facts.remove(Fact.BIRTH);

        // These older receipts describe the very same event as their later advancement.
        if (player.hasData(ModAttachments.SWORD_TRAINING) && player.getData(ModAttachments.SWORD_TRAINING).recognized())
            facts.add(Fact.FIRST_SWORD_LESSON);
        if (player.hasData(ModAttachments.PAUL_DUEL_PROGRESS) && player.getData(ModAttachments.PAUL_DUEL_PROGRESS).won())
            facts.add(Fact.PAUL_DUEL);
        if (!facts.contains(Fact.FIRST_SPELL)) {
            for (var spell : SpellCatalog.values()) if (spell.knows(player)) {
                facts.add(Fact.FIRST_SPELL);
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
        return new DiaryFacts(facts, suggestions(facts, exam, village, teacher));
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
