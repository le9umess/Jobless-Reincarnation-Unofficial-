package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CampMemoryGameTests {
    @GameTest(template = "empty", batch = "storyCamp")
    public static void wakingCannotBeReversedOrAppliedToAnotherBatch(GameTestHelper h) throws IOException {
        var data = h.getLevel().getServer().getWorldPath(LevelResource.ROOT);
        var file = Files.createTempDirectory(data, "camp-memory-").resolve("camp.dat");
        var memory = new CampMemory(UUID.randomUUID(), UUID.randomUUID());
        h.assertFalse(memory.read(file) || Files.exists(file), "Reading a new save is passive");
        memory.mark(file);
        var bytes = Files.readAllBytes(file);
        var reopened = new CampMemory(memory.world(), memory.batch());
        h.assertTrue(reopened.read(file), "Reopening must not put the companion back to sleep");
        reopened.mark(file);
        for (var other : new CampMemory[]{new CampMemory(memory.world(), UUID.randomUUID()),
                new CampMemory(UUID.randomUUID(), memory.batch())}) {
            boolean rejected = false;
            try { other.mark(file); }
            catch (IOException expected) { rejected = true; }
            h.assertTrue(rejected && Arrays.equals(bytes, Files.readAllBytes(file)), "Preserve unrelated evidence");
        }
        h.succeed();
    }
}
