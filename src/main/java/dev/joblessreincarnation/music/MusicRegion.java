package dev.joblessreincarnation.music;

/** Private hint, not a world identifier. The byte values are part of the network contract. */
public enum MusicRegion {
    NONE(0), BUENA(1), ROA(2), DEMON(3);

    private static final int BATTLE = 0x04;
    private final byte id;

    MusicRegion(int id) {
        this.id = (byte) id;
    }

    public byte id() {
        return id;
    }

    /** Protocol 50, same private byte. Preserve the underlying region during combat. */
    public byte hint(boolean battle) {
        return (byte) (battle ? id | BATTLE : id);
    }

    public static MusicRegion area(byte hint) {
        return decode((byte) (hint & 3));
    }

    public static boolean battle(byte hint) {
        // Reserved high bits and negative bytes must not enable a cue.
        return hint >= BATTLE && hint < 2 * BATTLE;
    }

    public static MusicRegion decode(byte id) {
        return switch (id) {
            case 1 -> BUENA;
            case 2 -> ROA;
            case 3 -> DEMON;
            default -> NONE;
        };
    }
}
