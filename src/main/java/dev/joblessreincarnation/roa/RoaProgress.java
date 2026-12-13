package dev.joblessreincarnation.roa;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;

/** Private milestones, independent of loaded actors. Visiting on foot never consumes Paul's invitation. */
public record RoaProgress(Stage stage, boolean visited, boolean letter, int courses, Optional<Ride> ride,
                          Optional<Line> interrupted, int paidRoutes) {

    public enum Stage { HOME, AWAKE, LETTER_READ, AT_ESTATE, ADMITTED, CHALLENGE, SHOWN, TUTOR }
    public enum Line { ESCORT, TO_ROA, TO_BUENA }
    private static <T extends Enum<T>> Codec<T> enumCodec(Class<T> type) {
        return Codec.STRING.comapFlatMap(name -> {
            try { return DataResult.success(Enum.valueOf(type, name)); }
            catch (IllegalArgumentException error) { return DataResult.error(() -> "Unknown " + type.getSimpleName() + " " + name); }
        }, Enum::name);
    }
    public record Ride(UUID id, Line line) {
        static final Codec<Ride> CODEC = RecordCodecBuilder.create(i -> i.group(
                UUIDUtil.CODEC.fieldOf("trip").forGetter(Ride::id),
                enumCodec(Line.class).fieldOf("line").forGetter(Ride::line)
        ).apply(i, Ride::new));
    }
    public static final RoaProgress EMPTY = new RoaProgress(Stage.HOME, false, false, 0, Optional.empty(), Optional.empty(), 0);
    public static final Codec<RoaProgress> CODEC = RecordCodecBuilder.create(i -> i.group(
            enumCodec(Stage.class).optionalFieldOf("stage", Stage.HOME).forGetter(RoaProgress::stage),
            Codec.BOOL.optionalFieldOf("visited", false).forGetter(RoaProgress::visited),
            Codec.BOOL.optionalFieldOf("letter", false).forGetter(RoaProgress::letter),
            Codec.intRange(0, 65535).optionalFieldOf("courses", 0).forGetter(RoaProgress::courses),
            Ride.CODEC.optionalFieldOf("ride").forGetter(RoaProgress::ride),
            enumCodec(Line.class).optionalFieldOf("interrupted").forGetter(RoaProgress::interrupted),
            Codec.intRange(0, 3).optionalFieldOf("paid_routes", 0).forGetter(RoaProgress::paidRoutes)
    ).apply(i, RoaProgress::new));

    public boolean departed() { return stage != Stage.HOME; }
    public boolean tutor() { return stage == Stage.TUTOR; }
    public boolean lessonStarted() { return tutor() && courses != 0; }
    public boolean escorting() { return stage == Stage.AWAKE || stage == Stage.LETTER_READ; }
    public boolean canTravel() { return visited && !escorting() && ride.isEmpty(); }
    boolean awaitingEscort() { return escorting() && ride.isEmpty() && interrupted.isEmpty(); }
    public boolean needsEscortRetry() {
        return escorting() && ride.isEmpty() && interrupted.orElse(null) == Line.ESCORT;
    }
    public boolean canResumeAtRoa() { return needsEscortRetry() && stage == Stage.LETTER_READ && visited; }

    private static int fareBit(Line line) {
        return switch (line) { case ESCORT -> 0; case TO_ROA -> 1; case TO_BUENA -> 2; };
    }
    public boolean prepaid(Line line) { return (paidRoutes & fareBit(line)) != 0; }

    public RoaProgress visit() {
        return visited ? this : new RoaProgress(stage, true, letter, courses, ride, interrupted, paidRoutes);
    }

    public RoaProgress depart() {
        return stage == Stage.HOME && ride.isEmpty()
                ? new RoaProgress(Stage.AWAKE, visited, false, 0, Optional.empty(), Optional.empty(), paidRoutes) : this;
    }

    public RoaProgress board(Ride ticket) {
        if (ride.isPresent() || (ticket.line == Line.ESCORT ? !escorting() : !canTravel())) return this;
        return new RoaProgress(stage, visited, letter, courses, Optional.of(ticket), Optional.empty(), paidRoutes | fareBit(ticket.line));
    }

    public RoaProgress readLetter(UUID trip) {
        if (stage != Stage.AWAKE || !matches(trip, Line.ESCORT)) return this;
        return new RoaProgress(Stage.LETTER_READ, visited, letter, courses, ride, interrupted, paidRoutes);
    }

    public RoaProgress keepLetter() {
        if (letter || !departed() || stage == Stage.AWAKE) return this;
        return new RoaProgress(stage, visited, true, courses, ride, interrupted, paidRoutes);
    }

    public boolean matches(UUID trip, Line line) {
        return ride.isPresent() && ride.get().id.equals(trip) && ride.get().line == line;
    }

    public RoaProgress interrupt(UUID trip) {
        return ride.isPresent() && ride.get().id.equals(trip)
                ? new RoaProgress(stage, visited, letter, courses, Optional.empty(), Optional.of(ride.get().line), paidRoutes) : this;
    }

    /** No vehicle existed. Persist the same opt-in boundary as a lost escort without inventing a trip. */
    RoaProgress interruptBoarding() {
        return awaitingEscort()
                ? new RoaProgress(stage, visited, letter, courses, ride, Optional.of(Line.ESCORT), paidRoutes) : this;
    }

    public RoaProgress retryEscort() {
        return needsEscortRetry()
                ? new RoaProgress(stage, visited, letter, courses, ride, Optional.empty(), paidRoutes) : this;
    }

    public RoaProgress arrive(UUID trip) {
        if (ride.isEmpty() || !ride.get().id.equals(trip)) return this;
        if (ride.get().line == Line.ESCORT) {
            if (stage != Stage.LETTER_READ) return this;
            return new RoaProgress(Stage.AT_ESTATE, true, letter, 0, Optional.empty(), Optional.empty(), paidRoutes);
        }
        return new RoaProgress(stage, true, letter, courses, Optional.empty(), Optional.empty(), paidRoutes & ~fareBit(ride.get().line));
    }

    public RoaProgress admit() {
        return stage == Stage.AT_ESTATE && ride.isEmpty()
                ? new RoaProgress(Stage.ADMITTED, true, letter, 0, ride, interrupted, paidRoutes) : this;
    }

    public RoaProgress challenge() {
        return stage == Stage.ADMITTED && ride.isEmpty()
                ? new RoaProgress(Stage.CHALLENGE, true, letter, 0, ride, interrupted, paidRoutes) : this;
    }

    public RoaProgress showMagic() {
        return stage == Stage.CHALLENGE && ride.isEmpty()
                ? new RoaProgress(Stage.SHOWN, true, letter, 0, ride, interrupted, paidRoutes) : this;
    }

    public RoaProgress appoint() {
        return stage == Stage.SHOWN && ride.isEmpty()
                ? new RoaProgress(Stage.TUTOR, true, letter, 0, ride, interrupted, paidRoutes) : this;
    }

    public RoaProgress finish(int oneBit) {
        if (!tutor() || ride.isPresent() || Integer.bitCount(oneBit) != 1
                || (oneBit & 31) != oneBit || (courses & oneBit) != 0) return this;
        return new RoaProgress(stage, true, letter, courses | oneBit, ride, interrupted, paidRoutes);
    }
}
