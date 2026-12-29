package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** One reader's ordered memories and the one suggestion shown on their newest page. */
public record DiarySnapshotPayload(long revision, List<Page> pages, Optional<Advice> advice,
                                   boolean announce, boolean openBook, SeaChart chart) implements CustomPacketPayload {
    public static final int MAX_PAGES = 40;
    public static final int MAX_LINES = 4;
    private static final int MAX_ID = 48;
    private static final int MAX_KEY = 112;
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]*");
    private static final Pattern KEY = Pattern.compile("diary\\.jobless_reincarnation(?:\\.[a-z0-9_]+)+");
    public static final Type<DiarySnapshotPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "diary_snapshot"));
    public static final DiarySnapshotPayload EMPTY = new DiarySnapshotPayload(0, List.of(), Optional.empty(), false, false);

    public record Page(String id, String titleKey, List<String> bodyKeys) {
        public Page {
            requireId(id);
            requireKey(titleKey);
            bodyKeys = List.copyOf(bodyKeys);
            if (bodyKeys.isEmpty() || bodyKeys.size() > MAX_LINES) throw new IllegalArgumentException("Diary body length");
            bodyKeys.forEach(DiarySnapshotPayload::requireKey);
        }
    }

    public record Advice(String pageId, String textKey) {
        public Advice {
            requireId(pageId);
            requireKey(textKey);
        }
    }

    public DiarySnapshotPayload(long revision, List<Page> pages, Optional<Advice> advice,
                                boolean announce, boolean openBook) {
        this(revision, pages, advice, announce, openBook, SeaChart.EMPTY);
    }

    public DiarySnapshotPayload {
        java.util.Objects.requireNonNull(chart);
        pages = List.copyOf(pages);
        if (revision < 0 || pages.size() > MAX_PAGES) throw new IllegalArgumentException("Diary snapshot bounds");
        var ids = new HashSet<String>();
        for (var page : pages) if (!ids.add(page.id())) throw new IllegalArgumentException("Duplicate diary page");
        if (advice.isPresent() && (pages.isEmpty() || !pages.getLast().id().equals(advice.get().pageId())))
            throw new IllegalArgumentException("Diary advice must belong to the newest page");
    }

    public static final StreamCodec<FriendlyByteBuf, DiarySnapshotPayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeVarLong(payload.revision());
                buf.writeCollection(payload.pages(), (out, page) -> {
                    out.writeUtf(page.id(), MAX_ID);
                    out.writeUtf(page.titleKey(), MAX_KEY);
                    out.writeCollection(page.bodyKeys(), (lineBuf, line) -> lineBuf.writeUtf(line, MAX_KEY));
                });
                buf.writeOptional(payload.advice(), (out, hint) -> {
                    out.writeUtf(hint.pageId(), MAX_ID);
                    out.writeUtf(hint.textKey(), MAX_KEY);
                });
                buf.writeBoolean(payload.announce());
                buf.writeBoolean(payload.openBook());
                payload.chart().write(buf);
            },
            buf -> {
                long revision = buf.readVarLong();
                int count = readCount(buf, MAX_PAGES);
                var pages = new ArrayList<Page>(count);
                for (int i = 0; i < count; i++) {
                    String id = buf.readUtf(MAX_ID), title = buf.readUtf(MAX_KEY);
                    int length = readCount(buf, MAX_LINES);
                    var lines = new ArrayList<String>(length);
                    for (int j = 0; j < length; j++) lines.add(buf.readUtf(MAX_KEY));
                    pages.add(new Page(id, title, lines));
                }
                var advice = buf.readOptional(in -> new Advice(in.readUtf(MAX_ID), in.readUtf(MAX_KEY)));
                return new DiarySnapshotPayload(revision, pages, advice, buf.readBoolean(), buf.readBoolean(), SeaChart.read(buf));
            });

    private static int readCount(FriendlyByteBuf buf, int limit) {
        int count = buf.readVarInt();
        if (count < 0 || count > limit) throw new IllegalArgumentException("Diary list length: " + count);
        return count;
    }

    public static void requireId(String id) {
        if (id.length() > MAX_ID || !ID.matcher(id).matches()) throw new IllegalArgumentException("Invalid diary node id");
    }

    public static void requireKey(String key) {
        if (key.length() > MAX_KEY || !KEY.matcher(key).matches()) throw new IllegalArgumentException("Invalid diary translation key");
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
