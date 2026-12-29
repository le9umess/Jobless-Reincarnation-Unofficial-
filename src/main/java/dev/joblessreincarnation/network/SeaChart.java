package dev.joblessreincarnation.network;

import dev.joblessreincarnation.worldgen.demon.keepsake.CoastMark;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;

/** Private, display-only chart. No world identifier, seed, target coordinate, range or hidden scene name. */
public record SeaChart(boolean visible, List<Island> islands, int selected, int bearing) {
    public static final SeaChart EMPTY = new SeaChart(false, List.of(), -1, -1);
    public static final int LIMIT = 4096;
    private static final List<String> DIRECTIONS = List.of(
            "n","nne","ne","ene","e","ese","se","sse","s","ssw","sw","wsw","w","wnw","nw","nnw");
    private static final List<String> SCENES = List.of("bones","hunters","wreck","mine","salt_fall","ruins");
    private static final List<String> TERRAIN = List.of("surface","coast","underground","salt","highland");

    public static String direction(int bearing) { return DIRECTIONS.get(bearing); }

    private static void check(boolean rule) {
        if (!rule) throw new IllegalArgumentException("Invalid diary chart");
    }

    public record Seal(String scene, String terrain, int bearing) {
        public Seal {
            check(TERRAIN.contains(terrain) && (scene.isEmpty() || SCENES.contains(scene)));
            check(bearing == -1 || scene.isEmpty() && bearing >= -2 && bearing <= 14 && (bearing & 1) == 0);
        }
        public boolean seen() { return !scene.isEmpty(); }
    }

    public record Island(int col, int row, int mark, List<Seal> seals, List<String> extras,
                         boolean complete, boolean here, boolean next, int den) {
        public Island(int col, int row, int mark, List<Seal> seals, List<String> extras,
                      boolean complete, boolean here, boolean next) {
            this(col, row, mark, seals, extras, complete, here, next, -1);
        }

        public Island {
            seals = List.copyOf(seals);
            extras = List.copyOf(extras);
            boolean main = col == 0 && row == 0;
            check(Math.abs((long)col) <= 2442 && Math.abs((long)row) <= 2442 && CoastMark.valid(mark)
                    && main == ((mark & (1 << 30)) != 0));
            // Only this reader's current shore can carry a den. No location, reward or eligibility bits.
            check(den == -1 || here && (den == -3 || den == -2 || den >= 0 && den <= 14 && (den & 1) == 0));
            check(seals.isEmpty() || seals.size() == 3);
            check(!next || !main && !complete && !seals.isEmpty());
            var seen = new HashSet<String>();
            for (Seal seal : seals) {
                if (seal.seen()) check(seen.add(seal.scene()));
                check(here || seal.bearing() == -1);
            }
            check(!complete || seen.size() == 3);
            for (String id : extras) check(SCENES.contains(id) && seen.add(id));
            check(here || !seen.isEmpty());
        }
        public boolean visitedOnly() { return extras.isEmpty() && seals.stream().noneMatch(Seal::seen); }
    }

    public SeaChart {
        islands = List.copyOf(islands);
        check(islands.size() <= LIMIT && bearing >= -1 && bearing < 16);
        check(visible || islands.isEmpty() && bearing == -1);
        check(islands.isEmpty() ? selected == -1 : selected >= 0 && selected < islands.size());
        var seen = new HashSet<Long>();
        boolean here = false, next = false;
        for (var island : islands) {
            check(seen.add(((long)island.col() << 32) | (island.row() & 0xffffffffL)));
            if (island.here()) { check(!here); here = true; }
            if (island.next()) { check(!next && bearing == -1); next = true; }
        }
    }

    void write(FriendlyByteBuf out) {
        out.writeBoolean(visible);
        if (!visible) return;
        out.writeVarInt(islands.size());
        out.writeVarInt(selected + 1);
        out.writeByte(bearing);
        for (var island : islands) {
            out.writeShort(island.col());
            out.writeShort(island.row());
            out.writeMedium(island.mark());
            out.writeByte((island.complete() ? 1 : 0) | (island.here() ? 2 : 0)
                    | (island.next() ? 4 : 0) | (island.seals().isEmpty() ? 0 : 8));
            for (var seal : island.seals()) {
                out.writeByte(SCENES.indexOf(seal.scene()) + 1);
                out.writeByte(TERRAIN.indexOf(seal.terrain()));
                out.writeByte(seal.bearing());
            }
            out.writeByte(island.extras.size());
            for (String name : island.extras) out.writeByte(SCENES.indexOf(name));
            out.writeByte(island.den());
        }
    }

    private static String readId(List<String> keys, int value) {
        check(value >= 0 && value < keys.size());
        return keys.get(value);
    }

    static SeaChart read(FriendlyByteBuf in) {
        if (!in.readBoolean()) return EMPTY;
        int size = in.readVarInt();
        check(size >= 0 && size <= LIMIT);
        int selected = in.readVarInt() - 1, bearing = in.readByte();
        var rows = new ArrayList<Island>(size);
        for (int i = 0; i < size; i++) {
            int col = in.readShort(), row = in.readShort(), shore = in.readUnsignedMedium();
            int mark = (col == 0 && row == 0 ? 0x41000000 : 0x01000000) | shore;
            int flags = in.readUnsignedByte();
            check(flags < 16);
            var seals = new ArrayList<Seal>(3);
            if ((flags & 8) != 0) for (int k = 0; k < 3; k++) {
                int scene = in.readUnsignedByte();
                seals.add(new Seal(scene == 0 ? "" : readId(SCENES,scene - 1),
                        readId(TERRAIN,in.readUnsignedByte()),in.readByte()));
            }
            int count = in.readUnsignedByte();
            check(count <= SCENES.size());
            var extras = new ArrayList<String>(count);
            for (int k = 0; k < count; k++) extras.add(readId(SCENES,in.readUnsignedByte()));
            rows.add(new Island(col,row,mark,seals,extras,(flags & 1) != 0,(flags & 2) != 0,(flags & 4) != 0, in.readByte()));
        }
        return new SeaChart(true, rows, selected, bearing);
    }
}
