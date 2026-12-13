package dev.joblessreincarnation.worldgen.roa;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** Two wayfinding stops on the reserved road. Sign coordinates refer to the owner's chunk only. */
public final class RoaRoadSigns {
    private static final String PREFIX = "sign.jobless_reincarnation.roa.";

    public static void place(WorldGenLevel world, ProtoChunk chunk, RoaEnvironment environment) {
        if (!RoaBuildStage.OUTER_AND_ROAD || chunk instanceof ImposterProtoChunk
                || chunk.getPersistedStatus().isOrAfter(ChunkStatus.FULL)) return;
        var marks = environment.landmarks();
        put(world, chunk, environment, marks.at("village_fork").west(48).north(4), true);
        put(world, chunk, environment, marks.at("west_gate").west(160).north(4), false);
    }

    private static void put(WorldGenLevel world, ProtoChunk chunk, RoaEnvironment environment,
                            BlockPos shoulder, boolean fork) {
        if (chunk.getPos().x != (shoulder.getX() >> 4) || chunk.getPos().z != (shoulder.getZ() >> 4)) return;
        var feet = RoaTerrain.of(environment).roadFeetY(shoulder.getX(), shoulder.getZ());
        if (feet.isEmpty()) return;
        var pos = new BlockPos(shoulder.getX(), feet.getAsInt(), shoulder.getZ());
        var below = pos.below();
        if (chunk.isOutsideBuildHeight(pos) || chunk.isOutsideBuildHeight(below)
                || !chunk.getBlockState(pos).isAir()
                || !chunk.getBlockState(below).isFaceSturdy(chunk, below, Direction.UP)) return;

        // Fork faces south: a traveller looking north has west (Roa) on the left.
        // At the avenue the front faces west to greet travellers approaching the city.
        var sign = Blocks.OAK_SIGN.defaultBlockState().setValue(StandingSignBlock.ROTATION, fork ? 0 : 4);
        var data = new CompoundTag();
        data.putString("id", "minecraft:sign");
        data.putInt("x", pos.getX());
        data.putInt("y", pos.getY());
        data.putInt("z", pos.getZ());
        data.putBoolean("is_waxed", true);
        if (fork) {
            data.put("front_text", face(world, "road_fork.buena_right", "road_fork.roa_left", "road_fork.3", "road_fork.4"));
            data.put("back_text", face(world, "road_fork.buena_left", "road_fork.roa_right", "road_fork.3", "road_fork.4"));
        } else {
            data.put("front_text", face(world, "road_west_gate.1", "road_west_gate.2", "road_west_gate.3", ""));
            data.put("back_text", face(world, "road_west_gate.4", "road_fork.3", "road_fork.4", ""));
        }
        chunk.setBlockState(pos, sign, false);
        chunk.setBlockEntityNbt(data);
    }

    private static CompoundTag face(WorldGenLevel world, String... keys) {
        var messages = new ListTag();
        for (String key : keys) {
            Component line = key.isEmpty() ? Component.empty() : Component.translatable(PREFIX + key);
            messages.add(StringTag.valueOf(Component.Serializer.toJson(line, world.registryAccess())));
        }
        var text = new CompoundTag();
        text.put("messages", messages);
        text.putString("color", "black");
        text.putBoolean("has_glowing_text", false);
        return text;
    }

    private RoaRoadSigns() {}
}
