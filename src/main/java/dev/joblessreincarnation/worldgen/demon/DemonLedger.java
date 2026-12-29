package dev.joblessreincarnation.worldgen.demon;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

/**
 * One durable world decision. Per-traveller intent and arrival receipts are
 * separate: participation in the initial roster never proves physical arrival.
 * This private checkpoint has a single synchronous writer, never a second
 * DimensionDataStorage dirty queue. Backups are suitable for the same world.
 */
final class DemonLedger {
    static final String FILE = "jobless_demon_voyage.dat";
    private static final long MAX_NBT = 8L << 20;
    private DemonLedger() {}

    record Identity(UUID world, long seed, UUID village, int roa, long cityFingerprint,
                    BlockPos city, BlockPos home, long landscape) {
        Identity {
            if (world.version() != 4 || world.variant() != 2 || roa != 1)
                throw new IllegalArgumentException("Unsupported continent identity");
            city = city.immutable();
            home = home.immutable();
        }
    }
    record Departure(UUID id, UUID witness, boolean forced, List<UUID> roster, BlockPos landing) {
        Departure {
            roster = List.copyOf(roster);
            if (id.version() != 4 || id.variant() != 2 || roster.isEmpty() || roster.size() > 65535
                    || !roster.contains(witness) || new HashSet<>(roster).size() != roster.size())
                throw new IllegalArgumentException("Invalid departure roster");
            landing = landing.immutable();
        }
    }

    record Snapshot(Identity identity, DemonAtlas atlas, @Nullable Departure departure) {
        Snapshot {
            if (atlas.seed() != identity.seed || !atlas.hasRoom()) throw new IllegalArgumentException("Atlas mismatch");
            if (departure != null) {
                BlockPos p = departure.landing;
                DemonAtlas.Point camp = atlas.marks().getFirst();
                if (Math.abs((long)p.getX() - camp.x()) > 128 || Math.abs((long)p.getZ() - camp.z()) > 128
                        || p.getY() < -63 || p.getY() > 318) throw new IllegalArgumentException("Camp outside reserve");
            }
        }

        boolean open() { return departure != null; }

        CompoundTag save() {
            var out = new CompoundTag();
            out.putInt("format",1);
            out.putInt("atlas",DemonAtlas.VERSION);
            out.putUUID("world",identity.world);
            out.putLong("seed",identity.seed);
            out.putUUID("village",identity.village);
            out.putInt("roa",identity.roa);
            out.putLong("city_fingerprint",identity.cityFingerprint);
            out.putIntArray("city",coords(identity.city));
            out.putIntArray("home",coords(identity.home));
            out.putLong("landscape",identity.landscape);
            var limits = atlas.limits();
            out.putIntArray("extent",new int[]{limits.minX(),limits.minZ(),limits.maxX(),limits.maxZ()});
            var main = atlas.main();
            out.putIntArray("island",new int[]{main.x(),main.z(),main.radius()});
            int[] points = new int[10];
            int i = 0;
            for (var point : atlas.marks()) {
                points[i++] = point.x();
                points[i++] = point.z();
            }
            out.putIntArray("route",points);
            out.putString("phase",open() ? "open" : "sealed");
            if (departure != null) {
                out.putUUID("batch",departure.id);
                out.putUUID("witness",departure.witness);
                out.putBoolean("forced",departure.forced);
                out.putIntArray("landing",coords(departure.landing));
                long[] players = new long[departure.roster.size()*2];
                int j = 0;
                for (UUID player : departure.roster) {
                    players[j++] = player.getMostSignificantBits();
                    players[j++] = player.getLeastSignificantBits();
                }
                out.putLongArray("first_roster",players);
            }
            return out;
        }
    }

    private static int[] coords(BlockPos pos) { return new int[]{pos.getX(),pos.getY(),pos.getZ()}; }

    static Snapshot parse(CompoundTag data, Identity expected) {
        int[] b = data.getIntArray("extent");
        if (b.length != 4) throw new IllegalArgumentException("Malformed world extent");
        var atlas = new DemonAtlas(expected.seed,new DemonAtlas.Limits(b[0],b[1],b[2],b[3]));
        Departure batch = null;
        if ("open".equals(data.getString("phase"))) {
            int[] p = data.getIntArray("landing");
            long[] ids = data.getLongArray("first_roster");
            if (p.length != 3 || !data.hasUUID("batch") || !data.hasUUID("witness")
                    || ids.length == 0 || (ids.length & 1) != 0 || ids.length > 131070)
                throw new IllegalArgumentException("Missing departure details");
            var people = new ArrayList<UUID>(ids.length/2);
            for (int i = 0; i < ids.length; i += 2) people.add(new UUID(ids[i],ids[i+1]));
            batch = new Departure(data.getUUID("batch"),data.getUUID("witness"),data.getBoolean("forced"),
                    people,new BlockPos(p[0],p[1],p[2]));
        }
        var snapshot = new Snapshot(expected,atlas,batch);
        // Also rejects type coercion, unknown formats, unsolicited keys, stray
        // batch fields, a different world with the same seed, and drift in V1.
        if (!data.equals(snapshot.save())) throw new IllegalArgumentException("Continent identity or phase mismatch");
        return snapshot;
    }

    static CompoundTag read(Path path) throws IOException {
        if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing " + path.getFileName());
        var root = NbtIo.readCompressed(path,NbtAccounter.create(MAX_NBT));
        if (!root.contains("data",Tag.TAG_COMPOUND)) throw new IOException("Invalid " + path.getFileName());
        return root.getCompound("data");
    }

    static Snapshot write(Path path, @Nullable Snapshot previous, Snapshot next) throws IOException {
        if (previous == null) {
            if (next.open() || !Files.notExists(path,LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Cannot initialise over an existing or inaccessible ledger");
        } else {
            if (previous.open() || !next.open() || !previous.identity.equals(next.identity)
                    || !previous.atlas.limits().equals(next.atlas.limits())
                    || !previous.save().equals(read(path))) throw new IOException("Stale or duplicate departure");
        }
        var encoded = next.save();
        var verified = parse(encoded,next.identity);
        publish(path,previous == null ? null : previous.save(),encoded);
        return verified;
    }

    /**
     * Verify the *durable staged file* before the only commit point. A failed
     * read must never leave an OPEN ledger on disk and a SEALED runtime.
     * There is deliberately no fallible I/O after a successful atomic move.
     */
    static void publish(Path path, @Nullable CompoundTag previous, CompoundTag encoded) throws IOException {
        var target = path.toAbsolutePath();
        var root = new CompoundTag();
        root.put("data",encoded);
        NbtUtils.addCurrentDataVersion(root);
        Files.createDirectories(target.getParent());
        var temp = Files.createTempFile(target.getParent(),target.getFileName().toString(),".pending");
        try {
            NbtIo.writeCompressed(root,temp);
            try (var channel = FileChannel.open(temp,StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            if (!read(temp).equals(encoded)) throw new IOException("Voyage staging readback differs");
            if (previous == null ? !Files.notExists(target,LinkOption.NOFOLLOW_LINKS)
                    : !read(target).equals(previous)) throw new IOException("Voyage data changed on disk");
            Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException failure) {
            try { Files.deleteIfExists(temp); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
}
