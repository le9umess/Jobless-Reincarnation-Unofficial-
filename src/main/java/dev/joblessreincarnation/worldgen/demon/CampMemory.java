package dev.joblessreincarnation.worldgen.demon;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;

/** One shared fact, separate from personal conversations: Eris has already woken in this world. */
public record CampMemory(UUID world, UUID batch) {
    public static CampMemory of(ServerLevel level) throws IOException {
        var d = DemonWorlds.snapshot(level);
        if (level != level.getServer().overworld() || !level.getServer().isSameThread()
                || d == null || !d.open()) throw new IOException("Camp is not open");
        return new CampMemory(d.identity().world(), d.departure().id());
    }

    private CompoundTag encode() {
        var data = new CompoundTag();
        data.putInt("version", 1);
        data.putUUID("world", world);
        data.putUUID("batch", batch);
        data.putBoolean("awake", true);
        return data;
    }

    private Path file(ServerLevel level) throws IOException {
        if (!equals(of(level))) throw new IOException("Camp belongs to a different journey");
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve("data/jobless_first_fire_camp.dat");
    }

    public boolean awake(ServerLevel level) throws IOException { return read(file(level)); }

    boolean read(Path file) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return false;
        if (!encode().equals(DemonLedger.read(file))) throw new IOException("Unrecognized first fire record");
        return true;
    }

    public void awaken(ServerLevel level) throws IOException { mark(file(level)); }

    void mark(Path file) throws IOException {
        if (!read(file)) DemonLedger.publish(file, null, encode());
    }
}
