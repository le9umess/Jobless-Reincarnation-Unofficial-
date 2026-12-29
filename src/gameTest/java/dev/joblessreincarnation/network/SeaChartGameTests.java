package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.SeaChart.Island;
import dev.joblessreincarnation.network.SeaChart.Seal;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SeaChartGameTests {
    private static final int MAIN = 0x41FEDCBA;
    private static final int REMOTE = 0x01ABCDEF;

    @GameTest(template = "empty")
    public static void privateChartEncodesOnlyCoarseCluesForUnknownSeals(GameTestHelper h) {
        checkClues();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void chartRejectsConflictingIslandsAndInvalidSeals(GameTestHelper h) {
        checkRows();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void chartDecoderRejectsMalformedAndTruncatedRows(GameTestHelper h) {
        checkWire();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void diaryCoversItsOwnChartAndNoTargetMayBeRequested(GameTestHelper h) {
        checkDiary();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void fullChartRoundTripsInOneDiarySnapshot(GameTestHelper h) {
        checkLimit();
        h.succeed();
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void invalid(Runnable action, String message) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Accepted " + message);
    }

    private static void buffer(Consumer<FriendlyByteBuf> test) {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            test.accept(buf);
        } finally {
            buf.release();
        }
    }

    private static void roundTrip(SeaChart chart) {
        buffer(buf -> {
            chart.write(buf);
            require(SeaChart.read(buf).equals(chart) && !buf.isReadable(), "Chart changed or bytes left unread");
        });
    }

    private static List<Seal> clues() {
        return List.of(new Seal("", "surface", 0), new Seal("", "coast", 14), new Seal("", "underground", -2));
    }

    private static Island current() {
        return new Island(0, 0, MAIN, clues(), List.of(), false, true, false);
    }

    private static Island visited(int col, int row, boolean next) {
        return new Island(col, row, REMOTE, List.of(new Seal("bones", "surface", -1),
                new Seal("", "salt", -1), new Seal("", "highland", -1)), List.of("mine"), false, false, next);
    }

    private static SeaChart chart(Island... rows) {
        return new SeaChart(true, List.of(rows), 0, -1);
    }

    private static void checkClues() {
        buffer(buf -> {
            SeaChart.EMPTY.write(buf);
            require(buf.readableBytes() == 1 && buf.getByte(0) == 0, "Hidden chart must contain only false");
            require(SeaChart.read(buf).equals(SeaChart.EMPTY) && !buf.isReadable(), "Hidden chart round trip");
        });
        roundTrip(new SeaChart(true, List.of(), -1, -1));
        var hollow = current();
        var noSlots = new Island(2, -1, REMOTE, List.of(), List.of(), false, true, false);
        require(hollow.visitedOnly() && noSlots.visitedOnly() && !visited(1, 1, false).visitedOnly(),
                "Current unrecorded island has a hollow outline");
        roundTrip(chart(noSlots));
        var extrasOnly = new Island(2442, -2442, 0x01000000, List.of(), List.of("ruins"), false, false, false);
        require(!extrasOnly.visitedOnly(), "An extra observation counts even when there are no seal slots");
        roundTrip(chart(extrasOnly));
        roundTrip(chart(hollow, visited(-2442, 2442, true)));
        // Independent wire fixture: grid and shore bytes belong to the visible island.
        // Each unseen seal has exactly a zero scene tag, a terrain byte and a coarse bearing.
        buffer(buf -> {
            chart(hollow).write(buf);
            byte[] expected = {1, 1, 1, -1, 0, 0, 0, 0, (byte) 0xFE, (byte) 0xDC, (byte) 0xBA, 10,
                    0, 0, 0, 0, 1, 14, 0, 2, -2, 0, -1};
            byte[] actual = new byte[buf.readableBytes()];
            buf.readBytes(actual);
            require(Arrays.equals(actual, expected), "Unseen landmark leaked data or changed wire order");
        });
        var names = List.of("n", "nne", "ne", "ene", "e", "ese", "se", "sse",
                "s", "ssw", "sw", "wsw", "w", "wnw", "nw", "nnw");
        for (int i = 0; i < 16; i++) {
            require(names.get(i).equals(SeaChart.direction(i)), "North-clockwise bearing " + i);
            roundTrip(new SeaChart(true, List.of(hollow), 0, i));
            if (i % 2 == 0) require(!new Seal("", "coast", i).seen(), "Bearing disclosed a scene");
        }
    }

    private static void checkRows() {
        var home = current();
        var target = visited(1, 0, true);
        invalid(() -> new SeaChart(false, List.of(home), 0, -1), "hidden rows");
        invalid(() -> new SeaChart(false, List.of(), -1, 0), "hidden direction");
        invalid(() -> new SeaChart(true, List.of(), 0, -1), "selection without rows");
        for (int index : new int[]{-1, 1})
            invalid(() -> new SeaChart(true, List.of(home), index, -1), "selection " + index);
        for (int angle : new int[]{-2, 16})
            invalid(() -> new SeaChart(true, List.of(home), 0, angle), "next bearing " + angle);
        invalid(() -> chart(target, visited(1, 0, false)), "duplicate grid cell");
        invalid(() -> chart(home, new Island(1, 2, REMOTE, clues(), List.of(), false, true, false)), "two current islands");
        invalid(() -> chart(target, visited(2, 1, true)), "two marked destinations");
        invalid(() -> new SeaChart(true, List.of(target), 0, 5), "both an arrow and a marked destination");
        for (int edge : new int[]{Integer.MIN_VALUE, -2443, 2443, Integer.MAX_VALUE}) {
            invalid(() -> visited(edge, 0, false), "column " + edge);
            invalid(() -> visited(0, edge, false), "row " + edge);
        }
        for (int mark : new int[]{0, REMOTE, 0x42000000})
            invalid(() -> new Island(0, 0, mark, clues(), List.of(), false, true, false), "main mark");
        invalid(() -> new Island(1, 0, MAIN, clues(), List.of(), false, true, false), "main bit on remote");
        invalid(() -> new Island(0, 0, MAIN, clues(), List.of(), false, true, true), "main destination");
        invalid(() -> new Island(1, 1, REMOTE, List.of(), List.of(), false, true, true), "destination without seals");
        invalid(() -> new Island(1, 1, REMOTE, List.of(), List.of(), false, false, false), "unvisited remote island");
        invalid(() -> new Island(1, 1, REMOTE, clues(), List.of("bones"), false, false, false), "off-island bearing");
        invalid(() -> new Island(0, 0, MAIN, clues(), List.of(), true, true, false), "completion without three discoveries");
        var seen = new Seal("bones", "surface", -1);
        invalid(() -> new Island(0, 0, MAIN, List.of(seen), List.of(), false, true, false), "partial slot list");
        invalid(() -> new Island(0, 0, MAIN, List.of(seen, seen, seen), List.of(), false, true, false), "duplicate seals");
        for (var extras : List.of(List.of("mine", "mine"), List.of("bones"), List.of("unknown")))
            invalid(() -> new Island(1, 0, REMOTE, target.seals(), extras, false, false, false), "invalid extras");
        for (int angle : new int[]{-3, 1, 15, 16})
            invalid(() -> new Seal("", "surface", angle), "landmark bearing " + angle);
        invalid(() -> new Seal("mine", "underground", -2), "nearby hint on a seen seal");
        invalid(() -> new Seal("wreck", "coast", 4), "bearing on a seen seal");
        invalid(() -> new Seal("unknown", "surface", -1), "scene id");
        invalid(() -> new Seal("", "unknown", -1), "terrain id");
    }

    @GameTest(template = "empty")
    public static void chartDenByteAcceptsOnlyLocalDisplayHints(GameTestHelper h) {
        checkDen();
        h.succeed();
    }

    private static void checkDen() {
        var local = current();
        var other = visited(1, 0, false);
        require(local.den() == -1 && other.den() == -1, "Old constructor must hide the den");
        for (int raw = -128; raw < 128; raw++) {
            final int code = raw;
            boolean valid = List.of(-3, -2, -1, 0, 2, 4, 6, 8, 10, 12, 14).contains(code);
            buffer(buf -> {
                chart(local).write(buf);
                require(buf.writerIndex() == 23 && buf.getByte(22) == -1, "Den must be one signed byte");
                buf.setByte(22, code);
                if (valid) {
                    var parsed = SeaChart.read(buf);
                    require(!buf.isReadable() && parsed.islands().getFirst().den() == code, "Den byte " + code);
                    roundTrip(parsed);
                } else invalid(() -> SeaChart.read(buf), "local den " + code);
            });
            if (code != -1) buffer(buf -> {
                chart(other).write(buf);
                buf.setByte(buf.writerIndex() - 1, code);
                invalid(() -> SeaChart.read(buf), "foreign den " + code);
            });
        }
        invalid(() -> new Island(0, 0, MAIN, clues(), List.of(), false, true, false, 256), "wrapped den");
        invalid(() -> new Island(1, 0, REMOTE, other.seals(), other.extras(), false, false, false, -3),
                "off-island checkmark");
    }

    private static void checkWire() {
        buffer(buf -> {
            chart(current(), visited(1, -1, true)).write(buf);
            truncated(buf, SeaChart::read);
        });
        for (int count : new int[]{-1, 4097}) {
            buffer(buf -> {
                buf.writeBoolean(true);
                buf.writeVarInt(count);
                invalid(() -> SeaChart.read(buf), "wire count " + count);
            });
        }
        // One-byte count and selection, followed by the main island in checkClues.
        for (int[] damage : new int[][]{{2, 2}, {3, 16}, {11, 16}, {11, 11}, {12, 7}, {13, 5}, {14, 3}, {21, 7}}) {
            buffer(buf -> {
                chart(current()).write(buf);
                buf.setByte(damage[0], damage[1]);
                invalid(() -> SeaChart.read(buf), "wire byte " + damage[0]);
            });
        }
        for (int id : new int[]{0, 6}) {
            buffer(buf -> {
                chart(visited(1, 0, false)).write(buf);
                buf.setByte(buf.writerIndex() - 2, id);
                invalid(() -> SeaChart.read(buf), "extra repeats bones or has unknown id " + id);
            });
        }
        buffer(buf -> {
            chart(visited(1, 0, false), visited(2, 0, false)).write(buf);
            buf.setShort(4, 2);
            invalid(() -> SeaChart.read(buf), "duplicate island on wire");
        });
    }

    private static void checkDiary() {
        buffer(buf -> {
            var request = RequestSeaChartPayload.INSTANCE;
            RequestSeaChartPayload.STREAM_CODEC.encode(buf, request);
            require(buf.writerIndex() == 0 && RequestSeaChartPayload.class.getRecordComponents().length == 0,
                    "The request cannot carry an identity, island or position");
            require(RequestSeaChartPayload.STREAM_CODEC.decode(buf).equals(request), "Empty request must decode");
        });
        var pages = List.of(new DiarySnapshotPayload.Page("survey_bones", "diary.jobless_reincarnation.survey.bones.title",
                List.of("diary.jobless_reincarnation.survey.bones.body")));
        var advice = Optional.of(new DiarySnapshotPayload.Advice("survey_bones",
                "diary.jobless_reincarnation.hint.survey_first"));
        var previous = new DiarySnapshotPayload(0x100000003L, pages, advice, true, false);
        require(previous.chart().equals(SeaChart.EMPTY) && DiarySnapshotPayload.EMPTY.chart().equals(SeaChart.EMPTY),
                "The five-argument constructor must not carry another reader's chart");
        var fresh = new DiarySnapshotPayload(previous.revision() + 1, pages, advice, false, true,
                chart(current(), visited(-1, 2, true)));
        buffer(buf -> {
            var codec = DiarySnapshotPayload.STREAM_CODEC;
            codec.encode(buf, fresh);
            codec.encode(buf, previous);
            require(codec.decode(buf).equals(fresh), "Chart, flags, advice and diary must travel together");
            require(codec.decode(buf).equals(previous) && !buf.isReadable(), "Hidden second snapshot must stay empty");
        });
        buffer(buf -> {
            var codec = DiarySnapshotPayload.STREAM_CODEC;
            codec.encode(buf, new DiarySnapshotPayload(1, List.of(), Optional.empty(), false, true, chart(current())));
            truncated(buf, codec::decode);
            buf.setByte(buf.writerIndex() - 2, 7);
            invalid(() -> codec.decode(buf), "invalid extra count inside snapshot");
        });
    }

    private static void checkLimit() {
        require(SeaChart.LIMIT == 4096, "Protocol 50 island cap");
        var rows = new ArrayList<Island>(SeaChart.LIMIT + 1);
        var all = List.of(new Seal("bones", "surface", -1), new Seal("mine", "underground", -1),
                new Seal("wreck", "coast", -1));
        var extras = List.of("salt_fall", "ruins", "hunters");
        invalid(() -> new Island(1, 1, REMOTE, all, extras, true, false, true), "completed destination");
        for (int i = 0; i < SeaChart.LIMIT; i++) {
            rows.add(new Island(i % 64 - 32, i / 64 + 1, REMOTE, all, extras, true, false, false));
        }
        var full = new SeaChart(true, rows, 4095, 15);
        rows.add(current());
        invalid(() -> new SeaChart(true, rows, 0, -1), "4097 islands");
        require(full.islands().size() == 4096, "Chart must not track caller list mutations");
        var snapshot = new DiarySnapshotPayload(9, List.of(), Optional.empty(), false, false, full);
        buffer(buf -> {
            DiarySnapshotPayload.STREAM_CODEC.encode(buf, snapshot);
            require(buf.readableBytes() < 1_048_576, "Chart exceeds the clientbound payload budget");
            var copy = DiarySnapshotPayload.STREAM_CODEC.decode(buf);
            require(snapshot.equals(copy) && !buf.isReadable(), "4096 rows including the last selected island");
        });
    }

    private static void truncated(FriendlyByteBuf buf, Consumer<FriendlyByteBuf> read) {
        for (int size = 0; size < buf.readableBytes(); size++) {
            var prefix = new FriendlyByteBuf(buf.slice(0, size));
            try {
                read.accept(prefix);
            } catch (IndexOutOfBoundsException expected) {
                continue;
            }
            throw new AssertionError("Accepted a truncated payload at " + size);
        }
    }
}
