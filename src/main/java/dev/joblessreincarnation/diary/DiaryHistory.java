package dev.joblessreincarnation.diary;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;

/** Save the original memory IDs in observation order, including names introduced by other versions. */
public record DiaryHistory(List<String> memoryIds, boolean issued, List<String> wildNotes) {
    public static final DiaryHistory EMPTY = new DiaryHistory(List.of(), false);
    public static final Codec<DiaryHistory> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.listOf()
                    .optionalFieldOf("memories", List.of()).forGetter(DiaryHistory::memoryIds),
            Codec.BOOL.optionalFieldOf("issued", false).forGetter(DiaryHistory::issued),
            Codec.STRING.listOf().optionalFieldOf("wild_notes_1", List.of()).forGetter(DiaryHistory::wildNotes)
    ).apply(instance, DiaryHistory::new));

    public DiaryHistory(List<String> memoryIds, boolean issued) {
        this(memoryIds, issued, List.of());
    }

    public DiaryHistory {
        wildNotes = List.copyOf(wildNotes);
        memoryIds = List.copyOf(memoryIds);
    }
}
