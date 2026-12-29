package dev.joblessreincarnation.diary;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.DiaryFacts.Fact;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.network.DiarySnapshotPayload.Advice;
import dev.joblessreincarnation.network.DiarySnapshotPayload.Page;
import dev.joblessreincarnation.roa.FirstFire;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import org.jetbrains.annotations.Nullable;

@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class DiaryNodes {
    private static final ResourceLocation RESOURCE = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "diary/nodes.json");
    private static final int MAX_BYTES = 64 * 1024;
    private static final List<Fact> FIRST_FIRE_PAGES = List.of(Fact.CAMP_RUIJERD, Fact.MIGURD_VILLAGE);
    private static final String CAMP_REVIEW = "diary.jobless_reincarnation.camp_ruijerd.review_neutral";
    private static final Map<ResourceManager, DiaryNodes> TABLES = Collections.synchronizedMap(new WeakHashMap<>());
    private record Node(int order, DiaryFacts.Fact fact, Page page, List<Hint> hints) {}
    private record Hint(DiaryFacts.When when, String text) {}
    record View(List<Page> pages, Optional<Advice> advice) {}
    private final List<Node> ordered;

    private final Map<String, List<Node>> byFactId;

    private DiaryNodes(List<Node> ordered) {
        this.ordered = List.copyOf(ordered);
        var index = new HashMap<String, List<Node>>();
        for (var node : ordered) index.computeIfAbsent(node.fact().getSerializedName(), ignored -> new ArrayList<>()).add(node);
        byFactId = Map.copyOf(index);
    }

    @SubscribeEvent public static void reload(AddReloadListenerEvent event) {
        event.addListener(new SimplePreparableReloadListener<DiaryNodes>() {
            @Override protected DiaryNodes prepare(ResourceManager resources, ProfilerFiller profiler) { return read(resources); }
            @Override protected void apply(DiaryNodes nodes, ResourceManager resources, ProfilerFiller profiler) {
                TABLES.put(resources, nodes);
            }
        });
    }

    static DiaryNodes current(ResourceManager resources) { return TABLES.computeIfAbsent(resources, DiaryNodes::read); }

    private static DiaryNodes read(ResourceManager resources) {
        try (var stream = resources.open(RESOURCE)) {
            return parse(stream);
        } catch (IOException io) {
            throw new UncheckedIOException("Cannot read " + RESOURCE, io);
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Invalid " + RESOURCE + ": " + invalid.getMessage(), invalid);
        }
    }

    static DiaryNodes parse(InputStream stream) throws IOException {
        byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw new IllegalArgumentException("Diary node table exceeds 64 KiB");
        var json = GsonHelper.parse(new String(bytes, StandardCharsets.UTF_8));
        if (integer(json, "version") != 1) throw new IllegalArgumentException("Unsupported diary format");
        var definitions = array(json, "nodes", DiarySnapshotPayload.MAX_PAGES);
        if (definitions.isEmpty()) throw new IllegalArgumentException("Empty diary node table");
        var nodes = new ArrayList<Node>();
        var ids = new HashSet<String>();
        var orders = new HashSet<Integer>();
        for (var element : definitions) {
            var row = element.getAsJsonObject();
            String id = text(row.get("id"));
            int order = integer(row, "order");
            if (!ids.add(id) || !orders.add(order) || order < 0 || order > 10_000)
                throw new IllegalArgumentException("Duplicate diary id/order or invalid order: " + id);
            var fact = keyword(DiaryFacts.Fact.class, row.get("fact"));
            var lines = new ArrayList<String>();
            for (var line : array(row, "lines", DiarySnapshotPayload.MAX_LINES)) lines.add(text(line));
            var page = new Page(id, text(row.get("title")), lines);
            var hints = new ArrayList<Hint>();
            var seen = EnumSet.noneOf(DiaryFacts.When.class);
            for (var item : array(row, "hints", DiaryFacts.When.values().length)) {
                var value = item.getAsJsonObject();
                var when = keyword(DiaryFacts.When.class, value.get("when"));
                if (!seen.add(when)) throw new IllegalArgumentException("Duplicate diary hint condition: " + id);
                String text = text(value.get("text"));
                DiarySnapshotPayload.requireKey(text);
                hints.add(new Hint(when, text));
            }
            nodes.add(new Node(order, fact, page, List.copyOf(hints)));
        }
        nodes.sort(Comparator.comparingInt(Node::order));
        return new DiaryNodes(nodes);
    }

    private static int integer(JsonObject row, String key) {
        var value = row.getAsJsonPrimitive(key);
        if (!value.isNumber()) throw new IllegalArgumentException("Expected numeric diary " + key);
        return value.getAsBigDecimal().intValueExact();
    }

    private static String text(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Expected diary string");
        return value.getAsString();
    }

    private static JsonArray array(JsonObject row, String key, int limit) {
        var result = GsonHelper.getAsJsonArray(row, key);
        if (result.size() > limit) throw new IllegalArgumentException("Too many diary entries in " + key);
        return result;
    }

    private static <E extends Enum<E>> E keyword(Class<E> type, JsonElement value) {
        String name = text(value);
        E resolved = Enum.valueOf(type, name.toUpperCase(Locale.ROOT));
        if (!resolved.name().toLowerCase(Locale.ROOT).equals(name)) throw new IllegalArgumentException("Invalid diary keyword: " + name);
        return resolved;
    }

    DiaryHistory remember(DiaryHistory previous, DiaryFacts now) {
        var memories = new ArrayList<>(previous.memoryIds());
        // Simultaneous discoveries and old saves use table order; playing a side branch first still records it first.
        for (var node : ordered) {
            String id = node.fact().getSerializedName();
            if (!now.earned().contains(node.fact()) || memories.contains(id)) continue;
            // An old player may answer the naming screen after already earning their other entries.
            if (node.fact() == DiaryFacts.Fact.BIRTH) memories.addFirst(id);
            else memories.add(id);
        }
        return memories.size() == previous.memoryIds().size() ? previous : new DiaryHistory(memories, previous.issued(), previous.wildNotes());
    }

    private @Nullable Page sharedChapter(DiaryFacts now) {
        if (!now.conditions().contains(DiaryFacts.When.SHARED_TP1)) return null;
        var nodes = byFactId.getOrDefault(DiaryFacts.Fact.TP1_ARRIVAL.getSerializedName(), List.of());
        for (var node : nodes) {
            if (!node.page().id().equals(DiaryChapter.TURNING_POINT_PAGE)) continue;
            var lines = now.earned().contains(DiaryFacts.Fact.TP1_ARRIVAL)
                    ? List.of(DiaryChapter.SYNCED_NOTE, DiaryChapter.PERSONAL_BODY)
                    : List.of(DiaryChapter.SYNCED_NOTE);
            return new Page(node.page().id(), node.page().titleKey(), lines);
        }
        return null;
    }

    View surveyAdvice(View regular, DiaryFacts now) {
        var pages = regular.pages();
        if (pages.isEmpty() || !now.conditions().contains(DiaryFacts.When.VOYAGE_READY)) return regular;
        if (regular.advice().isPresent()) {
            var key = regular.advice().get().textKey();
            if (!key.equals("diary.jobless_reincarnation.hint.voyage_ready")
                    && !key.equals("diary.jobless_reincarnation.camp_ruijerd.road_hint_plain")) return regular;
        }
        return new View(pages, Optional.of(new Advice(pages.getLast().id(), "diary.jobless_reincarnation.hint.survey_first")));
    }

    /** Project last, after survey advice and the personal pages. Only opening the book requests a beam. */
    static View campAdvice(ServerPlayer player, View regular, boolean openBook) {
        if (regular.pages().stream().noneMatch(page -> page.id().equals("migurd_village"))) return regular;
        return campAdvice(regular, FirstFire.campHint(player, openBook));
    }

    static View campAdvice(View regular, @Nullable String key) {
        if (key == null || regular.pages().isEmpty()) return regular;
        // The diary payload only admits diary.* keys. Localized aliases share the route's exact copy.
        String alias = key.replace("hint.jobless_reincarnation.", "diary.jobless_reincarnation.hint.");
        return new View(regular.pages(), Optional.of(new Advice(regular.pages().getLast().id(), alias)));
    }

    View view(DiaryHistory history, DiaryFacts now) {
        var pages = new ArrayList<Page>();
        var displayed = EnumSet.noneOf(DiaryFacts.Fact.class);
        var scenes = new ArrayList<Page>();
        for (String memory : history.memoryIds()) {
            var nodes = byFactId.get(memory);
            if (nodes == null) continue;
            var fact = nodes.getFirst().fact();
            // The saved memory order carries no world, departure or player identity.
            boolean firstFire = FIRST_FIRE_PAGES.contains(fact);
            boolean field = fact.survey() || fact.wild();
            if ((fact == Fact.TP1_ARRIVAL || firstFire || field) && !now.earned().contains(fact)) continue;
            if (!displayed.add(fact) || firstFire) continue;
            for (var node : nodes) (field ? scenes : pages).add(node.page());
        }
        var chapter = sharedChapter(now);
        if (chapter != null) {
            pages.removeIf(page -> page.id().equals(chapter.id()));
            pages.add(chapter);
        }
        // Personal milestones follow the shared chapter in story order, even after an older history is loaded.
        for (var fact : FIRST_FIRE_PAGES) {
            if (!displayed.contains(fact)) continue;
            for (var node : byFactId.get(fact.getSerializedName())) {
                var page = node.page();
                if (fact == Fact.CAMP_RUIJERD && !now.earned().contains(Fact.TP1_ARRIVAL)) {
                    page = new Page(page.id(), page.titleKey(), List.of(CAMP_REVIEW));
                }
                pages.add(page);
            }
        }
        // One bounded entry per kind in discovery order, after the shared and personal story.
        pages.addAll(scenes);
        var contents = List.copyOf(pages);
        if (!pages.isEmpty()) {
            if (now.conditions().contains(DiaryFacts.When.VOYAGE_STAFF))
                return new View(contents, Optional.of(new Advice(pages.getLast().id(),
                        "diary.jobless_reincarnation.hint.voyage_staff")));
            if (displayed.contains(Fact.CAMP_RUIJERD) && !displayed.contains(Fact.MIGURD_VILLAGE)
                    && (now.conditions().contains(DiaryFacts.When.VOYAGE_READY)
                        || now.conditions().contains(DiaryFacts.When.VOYAGE_LESSON)))
                return new View(contents, Optional.of(new Advice(pages.getLast().id(),
                        "diary.jobless_reincarnation.camp_ruijerd.road_hint_plain")));
            if (now.conditions().contains(DiaryFacts.When.VOYAGE_LESSON))
                return new View(contents, Optional.of(new Advice(pages.getLast().id(),
                        "diary.jobless_reincarnation.hint.voyage_lesson")));
            if (now.conditions().contains(DiaryFacts.When.VOYAGE_READY))
                return new View(contents, Optional.of(new Advice(pages.getLast().id(),
                        "diary.jobless_reincarnation.hint.voyage_ready")));
            // A current exam arrangement takes precedence even if the newest memory is a side lesson.
            for (var node : ordered.reversed()) {
                boolean unlocked = displayed.contains(node.fact());
                for (var hint : node.hints()) {
                    // The opening page's unconditional hint also fits a legacy reader who has not answered their name yet.
                    boolean fallback = node.fact() == DiaryFacts.Fact.BIRTH && hint.when() == DiaryFacts.When.ALWAYS;
                    if ((unlocked || fallback) && now.conditions().contains(hint.when()))
                        return new View(contents, Optional.of(new Advice(pages.getLast().id(), hint.text())));
                }
            }
        }
        return new View(contents, Optional.empty());
    }
}
