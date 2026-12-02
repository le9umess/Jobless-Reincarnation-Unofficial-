package dev.joblessreincarnation.npc;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;

/** Private course-note snapshot. World day numbers are not practice counters. */
public record GraduationView(Stage stage, long revision, long appointmentDay, long today, boolean approachingDawn, boolean teacherReturning) {
    public GraduationView(Stage stage, long revision, long appointmentDay, long today, boolean approachingDawn) {
        this(stage, revision, appointmentDay, today, approachingDawn, false);
    }
    public GraduationView(Stage stage, long revision, long appointmentDay, long today) {
        this(stage, revision, appointmentDay, today, false);
    }
    public enum Stage { UNAVAILABLE, LOCKED, READY, INVITED, POSTPONED, BOOKED, EN_ROUTE, AT_GATE, LAPSED, TEACHER_LATE, MET,
        AT_HOME, NO_TEACHER, CALENDAR_UNAVAILABLE, WAIT_DAWN, DELAYED, MET_REBOOK, MET_UNAVAILABLE,
        EXCURSION, DEMONSTRATING, RETURNING, RETURNING_BOOKED, DEMONSTRATION_SEEN, RETURNING_REBOOK, READY_TO_DEMO,
        EXAMINING, GIFT_PENDING, PASSED }

    public static final StreamCodec<FriendlyByteBuf, GraduationView> STREAM_CODEC = StreamCodec.of(
            (buf, view) -> {
                buf.writeEnum(view.stage);
                buf.writeVarLong(view.revision);
                buf.writeLong(view.appointmentDay);
                buf.writeLong(view.today);
                buf.writeByte((view.approachingDawn ? 1 : 0) | (view.teacherReturning ? 2 : 0));
            },
            buf -> {
                Stage stage = buf.readEnum(Stage.class);
                long revision = buf.readVarLong(), appointment = buf.readLong(), today = buf.readLong();
                int flags = buf.readUnsignedByte();
                return new GraduationView(stage, revision, appointment, today, (flags & 1) != 0, (flags & 2) != 0);
            });

    public Component dayLabel() {
        final String prefix = "screen.jobless_reincarnation.journal.courses.graduation.day.";
        long delta = appointmentDay - today;
        if (delta == 0) return Component.translatable(prefix + "today");
        if (delta == 1 && approachingDawn) return Component.translatable(prefix + "at_dawn");
        if (delta == 1) return Component.translatable(prefix + "tomorrow");
        if (delta == 2) return Component.translatable(prefix + "day_after");
        // Use the same day number as F3 and /time query day.
        return Component.translatable(prefix + "nth", appointmentDay);
    }
}
