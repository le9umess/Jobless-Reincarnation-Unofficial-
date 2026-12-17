package dev.joblessreincarnation.worldgen.roa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import dev.joblessreincarnation.JoblessReincarnation;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ProtoChunk;

/** Version-one city and approach. A reload supplies a new pack manager and starts a fresh cache. */
final class RoaCityLayout {
    private static final Map<ResourceManager, Map<Integer, Optional<RoaCityLayout>>> CACHE = new WeakHashMap<>();
    private static final Set<String> WEST_GATE_TILES = Set.of("city/r2_c0", "city/r3_c0", "city/r1_c3");
    private static final Set<String> OUTER = Set.of(
            "xc0_zm1", "xc0_zp0", "xc1_zm1", "xc1_zp0", "xc1_zp1", "xc2_zm1", "xc2_zp0",
            "xc3_zm1", "xc3_zp0", "xm1_zc0", "xm1_zc1", "xm1_zc2", "xm1_zm1", "xm1_zp0",
            "xm2_zc1", "xm2_zc2", "xm3_zc1", "xm3_zc2", "xp0_zc0", "xp0_zc1", "xp0_zc2",
            "xp0_zm1", "xp0_zp0");
    private final List<RoaCityTile> tiles;

    private RoaCityLayout(List<RoaCityTile> tiles) {
        this.tiles = List.copyOf(tiles);
    }

    static synchronized Optional<RoaCityLayout> get(ResourceManager resources, RoaEnvironment environment) {
        // Never substitute an older slice if a new resource is broken. Other worlds on
        // the same resource manager must remain free to load their own layout.
        return CACHE.computeIfAbsent(resources, unused -> new HashMap<>())
                .computeIfAbsent(environment.cityTemplateRevision(), revision -> {
                    try {
                        return Optional.of(read(resources, environment.westGateUpgrade()));
                    } catch (IOException | RuntimeException invalid) {
                        JoblessReincarnation.LOGGER.error("Skipping Roa placement for unreadable city revision {}", revision, invalid);
                        return Optional.empty();
                    }
                });
    }

    private static RoaCityLayout read(ResourceManager resources, boolean westGate) throws IOException {
        JsonArray entries;
        try (var reader = resources.openAsReader(resource("roa/v1/layout.json"))) {
            var json = JsonParser.parseReader(reader).getAsJsonObject();
            if (integer(json.get("version")) != 1) throw new IOException("Unknown Roa layout version");
            entries = json.getAsJsonArray("tiles");
        }
        int expected = RoaBuildStage.OUTER_AND_ROAD ? 16 + OUTER.size() : 16;
        if (entries.size() != expected) throw new IOException("Incomplete Roa v1 tile list");

        Set<String> ids = new HashSet<>();
        List<RoaCityTile> tiles = new ArrayList<>();
        for (var entry : entries) {
            var row = entry.getAsJsonObject();
            var id = row.get("id").getAsString();
            var offset = vector(row.getAsJsonArray("offset"));
            var size = vector(row.getAsJsonArray("size"));
            if (!ids.add(id) || !validBounds(id, offset, size)) throw new IOException("Invalid Roa tile " + id);
            String directory = westGate && WEST_GATE_TILES.contains(id) ? "west_060" : "v1";
            var path = resource("structure/roa/" + directory + "/" + id + ".nbt");
            try (var input = resources.open(path)) {
                tiles.add(RoaCityTile.read(input, offset, size, id.startsWith("city/")));
            } catch (IOException | RuntimeException invalid) {
                throw new IOException("Invalid Roa template " + path, invalid);
            }
        }
        return new RoaCityLayout(tiles);
    }

    private static boolean validBounds(String id, BlockPos offset, BlockPos size) {
        int x = offset.getX(), z = offset.getZ();
        if (offset.getY() != 0 || size.getY() <= 0 || size.getY() > 48) return false;
        if (id.startsWith("city/")) {
            return x >= 0 && x < 176 && x % 44 == 0 && z >= 0 && z < 144 && z % 36 == 0
                    && size.equals(new BlockPos(44, 48, 36)) && id.equals("city/r" + z / 36 + "_c" + x / 44);
        }
        if (!RoaBuildStage.OUTER_AND_ROAD || !id.startsWith("outer/") || !OUTER.contains(id.substring(6))) return false;
        String xBand = band(x, 176), zBand = band(z, 144);
        return id.equals("outer/x" + xBand + "_z" + zBand)
                && size.getX() == (x == 144 ? 32 : 48) && size.getZ() == 48;
    }

    private static String band(int offset, int citySize) {
        int delta = offset >= citySize ? offset - citySize : offset;
        if (delta % 48 != 0) return "";
        if (delta < 0) return "m" + -(delta / 48);
        return (offset >= citySize ? "p" : "c") + delta / 48;
    }

    private static int integer(JsonElement element) {
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected an integer in the Roa layout");
        }
        return element.getAsBigDecimal().intValueExact();
    }

    private static BlockPos vector(JsonArray values) {
        if (values.size() != 3) throw new IllegalArgumentException("Expected three Roa coordinates");
        return new BlockPos(integer(values.get(0)), integer(values.get(1)), integer(values.get(2)));
    }

    private static ResourceLocation resource(String path) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path);
    }

    static boolean intersectsFootprint(int x, int z) {
        if (!RoaBuildStage.OUTER_AND_ROAD) return intersects(x, z, 0, 0, 176, 144);
        // Contiguous ring, extended west approach, and the single outer slice farther south.
        return intersects(x, z, -48, -48, 224, 192) || intersects(x, z, -144, 48, -48, 144)
                || intersects(x, z, 48, 192, 96, 240);
    }

    private static boolean intersects(int x, int z, int xMin, int zMin, int xEnd, int zEnd) {
        return x + 15 >= xMin && x < xEnd && z + 15 >= zMin && z < zEnd;
    }

    boolean place(WorldGenLevel world, ProtoChunk chunk, BlockPos origin, int x, int z) {
        boolean written = false;
        for (var tile : tiles) {
            if (tile.place(world, chunk, origin, x, z)) written = true;
        }
        return written;
    }
}
