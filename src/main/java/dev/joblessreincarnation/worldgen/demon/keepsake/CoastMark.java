package dev.joblessreincarnation.worldgen.demon.keepsake;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/** Portable artwork only. Never look up an island, a player or a reward by these bytes. */
public final class CoastMark {
    private static final String KEY = "jobless_reincarnation:coast";
    private static final int V1 = 1 << 24;
    private static final int MAIN = 1 << 30;
    private CoastMark() {}

    public static int of(DemonAtlas.Island island) {
        if (island == null || ((island.a() | island.b() | island.c()) & ~255) != 0) return 0;
        return V1 | (island.story() ? MAIN : 0) | (island.a() << 16) | (island.b() << 8) | island.c();
    }

    public static boolean valid(int mark) { return ((mark & ~MAIN) >>> 24) == 1; }

    public static Component label(int mark) {
        if (!valid(mark)) return Component.empty();
        String prefix = "tooltip.jobless_reincarnation.island.";
        if ((mark & MAIN) != 0) return Component.translatable(prefix + "main");
        int a = (mark >>> 16) & 255, b = (mark >>> 8) & 255, c = mark & 255;
        var word = Component.translatable(prefix + "name",
                Component.translatable(prefix + "first_" + ((a ^ b >>> 4 ^ c) & 15)),
                Component.translatable(prefix + "last_" + ((b ^ c >>> 4 ^ a >>> 4) & 15)));
        return Component.translatable(prefix + "remote", word);
    }

    public static int of(ItemStack stack) {
        return stack.isEmpty() ? 0 : read(stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY));
    }

    public static int read(CustomData data) {
        if (data == null || data.isEmpty()) return 0;
        var value = data.copyTag();
        if (!value.contains(KEY, Tag.TAG_INT)) return 0;
        int mark = value.getInt(KEY);
        return valid(mark) ? mark : 0;
    }

    public static CustomData data(int mark) {
        if (!valid(mark)) return CustomData.EMPTY;
        var tag = new CompoundTag();
        tag.putInt(KEY, mark);
        return CustomData.of(tag);
    }

    /** 24 by 24, north up. Frozen v1 profile from DemonAtlas.Island.shore at unit radius.
     * A later terrain change must not redraw a souvenir already hanging on a wall. */
    public static boolean inside(int mark, int i, int j) {
        if (!valid(mark) || i < 0 || j < 0 || i >= 24 || j >= 24) return false;
        double x = i - 11.5, z = j - 11.5;
        double angle = StrictMath.atan2(z, x);
        double radius = .88 + .06 * StrictMath.cos(3 * angle + ((mark >> 16) & 255) / 39.0)
                + .035 * StrictMath.sin(5 * angle + ((mark >> 8) & 255) / 39.0)
                + .025 * StrictMath.sin(9 * angle + (mark & 255) / 39.0);
        return StrictMath.hypot(x, z) <= 11 * radius;
    }

    public static int ridge(int mark, int column) {
        if (!valid(mark) || column < 0 || column >= 5) return 0;
        for (int row = 0; row <= 4; row++) {
            if (inside(mark, 4 + 4 * column, row)) return row <= 2 ? 0 : 1;
        }
        return 2;
    }
}
