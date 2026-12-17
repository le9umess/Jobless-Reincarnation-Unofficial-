package dev.joblessreincarnation.worldgen.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** Placement runs in the owner chunk's FEATURES task, after terrain and decoration. */
public final class RoaCity {
    public static void place(WorldGenLevel world, ProtoChunk chunk, RoaEnvironment environment) {
        if (!generating(chunk) || environment.layoutVersion() != RoaEnvironment.VERSION) return;
        var origin = environment.landmarks().at("city_origin");
        var at = chunk.getPos();
        int x = at.getMinBlockX() - origin.getX();
        int z = at.getMinBlockZ() - origin.getZ();
        if (!RoaCityLayout.intersectsFootprint(x, z)) return;

        synchronized (chunk) {
            if (chunk.hasData(ModAttachments.ROA_CHUNK)) {
                if (!assembled(chunk, environment)) return;
            } else {
                try {
                    if (chunk.isOutsideBuildHeight(origin.getY()) || chunk.isOutsideBuildHeight(origin.getY() + 47)) {
                        throw new IllegalStateException("City exceeds build height");
                    }
                    var layout = RoaCityLayout.get(world.getLevel().getServer().getResourceManager(), environment);
                    if (layout.isEmpty()) {
                        recordAssembly(chunk, environment, false);
                        JoblessReincarnation.LOGGER.warn("Permanently skipping Roa layout and residents in {}: invalid city revision {}", at, environment.cityTemplateRevision());
                        return;
                    }
                    if (!layout.get().place(world, chunk, origin, x, z)) return;
                } catch (RuntimeException failure) {
                    recordAssembly(chunk, environment, false);
                    JoblessReincarnation.LOGGER.warn("Permanently skipping Roa layout and residents in " + at, failure);
                    return;
                }
                recordAssembly(chunk, environment, true);
            }
            if (RoaBuildStage.RESIDENTS_AND_LOOT) {
                RoaResidents.place(world, chunk, environment);
            }
        }
    }

    private static void recordAssembly(ProtoChunk chunk, RoaEnvironment environment, boolean assembled) {
        var receipt = new CompoundTag();
        receipt.putInt("format", 1);
        receipt.putInt("layout", environment.layoutVersion());
        receipt.putInt(RoaEnvironment.TEMPLATE_REVISION, environment.cityTemplateRevision());
        receipt.putLong("world_seed", environment.worldSeed());
        receipt.putUUID("village", environment.villageId());
        receipt.putLong("region", environment.landmarks().fingerprint());
        receipt.putLong("origin", environment.landmarks().at("city_origin").asLong());
        receipt.putLong("chunk", chunk.getPos().toLong());
        receipt.putBoolean(assembled ? "assembled" : "failed", true);
        receipt.put("slots", new CompoundTag());
        chunk.setData(ModAttachments.ROA_CHUNK, receipt);
        chunk.setUnsaved(true);
    }

    public static boolean assembled(ProtoChunk chunk, RoaEnvironment environment) {
        if (!generating(chunk) || !chunk.hasData(ModAttachments.ROA_CHUNK)) return false;
        CompoundTag receipt = chunk.getData(ModAttachments.ROA_CHUNK);
        return receipt.getInt("format") == 1 && receipt.getInt("layout") == environment.layoutVersion()
                && environment.matchesRevision(receipt)
                && receipt.hasUUID("village") && receipt.getUUID("village").equals(environment.villageId())
                && matchesLong(receipt, "world_seed", environment.worldSeed())
                && matchesLong(receipt, "region", environment.landmarks().fingerprint())
                && matchesLong(receipt, "origin", environment.landmarks().at("city_origin").asLong())
                && matchesLong(receipt, "chunk", chunk.getPos().toLong())
                && !receipt.getBoolean("failed") && receipt.getBoolean("assembled") && receipt.contains("slots", Tag.TAG_COMPOUND);
    }

    public static boolean slotDone(ProtoChunk chunk, RoaEnvironment environment, String slot) {
        return assembled(chunk, environment) && chunk.getData(ModAttachments.ROA_CHUNK).getCompound("slots").getBoolean(slot);
    }

    public static void markSlot(ProtoChunk chunk, RoaEnvironment environment, String slot) {
        synchronized (chunk) {
            if (!assembled(chunk, environment)) return;
            var receipt = chunk.getData(ModAttachments.ROA_CHUNK).copy();
            receipt.getCompound("slots").putBoolean(slot, true);
            chunk.setData(ModAttachments.ROA_CHUNK, receipt);
            chunk.setUnsaved(true);
        }
    }

    private static boolean matchesLong(CompoundTag receipt, String key, long expected) {
        return receipt.contains(key, Tag.TAG_LONG) && receipt.getLong(key) == expected;
    }

    private static boolean generating(ProtoChunk chunk) {
        return !(chunk instanceof ImposterProtoChunk) && !chunk.getPersistedStatus().isOrAfter(ChunkStatus.FULL);
    }

    private RoaCity() {}
}
