package dev.joblessreincarnation.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import org.jetbrains.annotations.Nullable;

/** Sights at the examination ground. The caster's progress and choice of spell stay private. */
public record StudentField(Shelter shelter, Cloud cloud, @Nullable Hotspot hotspot, @Nullable Outcome outcome) {
    public enum ShelterForm { NONE, RISING, UP, COLLAPSING }
    public enum CloudForm { NONE, CHANTING, FEEDING, GRACE, SUPERCELL, CLEARING, DISSIPATING }
    public enum Result { ENDURANCE, CLEVER }

    /** The anchor is a solid terrain block. The dome starts at the top of that block. */
    public record Shelter(BlockPos ground, ShelterForm form, long since) {
        public Shelter { ground = ground.immutable(); }
    }

    /** formedAt is -1 before formation. Resuming a cloud preserves both attempt and formedAt. */
    public record Cloud(int attempt, CloudForm form, long chantStart, long phaseStart, long formedAt) {
        public static final Cloud NONE = new Cloud(0, CloudForm.NONE, 0, 0, -1);

        public Cloud {
            if (attempt < 0 || formedAt < -1)
                throw new IllegalArgumentException("Invalid student cloud");
        }
    }

    /** The indicated block was struck on its upper face. */
    public record Hotspot(BlockPos ground, long expiresAt) {
        public Hotspot { ground = ground.immutable(); }
    }

    public record Outcome(Result method, long passedAt) {}

    static void write(FriendlyByteBuf b, StudentField value) {
        var shelter = value.shelter;
        b.writeBlockPos(shelter.ground);
        b.writeEnum(shelter.form);
        b.writeVarLong(shelter.since);
        var cloud = value.cloud;
        b.writeVarInt(cloud.attempt);
        b.writeEnum(cloud.form);
        b.writeVarLong(cloud.chantStart);
        b.writeVarLong(cloud.phaseStart);
        b.writeVarLong(cloud.formedAt);
        b.writeNullable(value.hotspot, (buf, h) -> {
            buf.writeBlockPos(h.ground);
            buf.writeVarLong(h.expiresAt);
        });
        b.writeNullable(value.outcome, (buf, o) -> {
            buf.writeEnum(o.method);
            buf.writeVarLong(o.passedAt);
        });
    }

    static StudentField read(FriendlyByteBuf b) {
        var shelter = new Shelter(b.readBlockPos(), b.readEnum(ShelterForm.class), b.readVarLong());
        var cloud = new Cloud(b.readVarInt(), b.readEnum(CloudForm.class), b.readVarLong(), b.readVarLong(), b.readVarLong());
        return new StudentField(shelter, cloud,
                b.readNullable(buf -> new Hotspot(buf.readBlockPos(), buf.readVarLong())),
                b.readNullable(buf -> new Outcome(buf.readEnum(Result.class), buf.readVarLong())));
    }
}
