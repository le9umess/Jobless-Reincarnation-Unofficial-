package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.WorldData;
import org.jetbrains.annotations.Nullable;

/**
 * One birth certificate per actual save, not per seed, preset, worldgen object
 * or player. The primary level writer runs before any world events on both
 * dedicated and integrated servers. A loaded certificate can never issue one.
 */
public final class DemonBirth {
    public static final String KEY = "jobless_reincarnation:demon_atlas";
    private static final List<String> DATA_DIRS = List.of("region","poi","entities","data","playerdata",
            "players","DIM-1","DIM1","dimensions","stats","advancements");

    public interface Owner { DemonBirth jobless$birth(); }
    private boolean fresh;
    private boolean issued;
    private @Nullable Tag tag;

    public void fresh() { fresh = true; }
    public void restore(@Nullable Tag value) {
        fresh = issued = false;
        tag = value == null ? null : value.copy();
    }
    public void serialize(CompoundTag result) {
        if (tag != null) result.put(KEY,tag.copy());
    }

    public void beforeSave(RegistryAccess registries, Path root) {
        if (!fresh) return;
        fresh = false;
        var stem = registries.registry(Registries.LEVEL_STEM).map(r -> r.get(LevelStem.OVERWORLD)).orElse(null);
        if (stem == null || !(stem.generator() instanceof FittoaChunkGenerator fixed)
                || fixed.atlasVersion() != DemonAtlas.VERSION || !pristine(root)) return;
        tag = certificate(UUID.randomUUID());
        issued = true;
    }

    static boolean pristine(Path root) {
        if (!Files.notExists(root.resolve("level.dat"),LinkOption.NOFOLLOW_LINKS)
                || !Files.notExists(root.resolve("level.dat_old"),LinkOption.NOFOLLOW_LINKS)) return false;
        for (String dir : DATA_DIRS) {
            Path p = root.resolve(dir);
            if (Files.notExists(p,LinkOption.NOFOLLOW_LINKS)) continue;
            if (!Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)) return false;
            try (var entries = Files.newDirectoryStream(p)) {
                if (entries.iterator().hasNext()) return false;
            } catch (IOException | java.nio.file.DirectoryIteratorException ex) {
                return false;
            }
        }
        return true;
    }

    static CompoundTag certificate(UUID id) {
        var result = new CompoundTag();
        result.putInt("format",1);
        result.putString("origin","jobless_reincarnation:fittoa");
        result.putInt("atlas",DemonAtlas.VERSION);
        result.putUUID("world",id);
        return result;
    }

    boolean issued() { return issued; }
    boolean present() { return tag != null; }

    @Nullable UUID id() {
        if (!(tag instanceof CompoundTag data) || !data.hasUUID("world")) return null;
        UUID value = data.getUUID("world");
        return value.version() == 4 && value.variant() == 2 && data.equals(certificate(value)) ? value : null;
    }

    boolean onDisk(Path file) throws IOException {
        if (id() == null) return false;
        var data = NbtIo.readCompressed(file,NbtAccounter.create(64L*1024*1024)).getCompound("Data");
        return tag.equals(data.get(KEY));
    }

    static @Nullable DemonBirth get(WorldData data) {
        return data instanceof Owner owner ? owner.jobless$birth() : null;
    }
}
