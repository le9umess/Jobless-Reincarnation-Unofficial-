package dev.joblessreincarnation.client.diary;

import com.mojang.blaze3d.platform.NativeImage;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.keepsake.CoastMark;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/**
 * Bounded LRU cache of {@link DynamicTexture} silhouettes for the Sea Chart and island rubbing.
 *
 * <p>For {@code size <= 24}, evaluates the exact {@link CoastMark} polar contour directly at {@code size x size} so
 * 1-pixel ink outlines and shallow-water rims stay 100% closed with zero dropped pixels at any icon scale
 * ({@code 12..24}). For {@code size > 24} (such as the {@code 48x48} detail rubbing), renders the exact {@code 24x24}
 * R2 silhouette and nearest-scales cleanly.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
final class SeaChartIcons {
    private static final int MAX_ENTRIES = 128;
    private static final Map<Key, Entry> CACHE = new LinkedHashMap<>(MAX_ENTRIES + 4, 0.75F, true);
    private static long serial;

    private record Key(int mark, int size, boolean completed, boolean halo) {}

    static final class Entry {
        final ResourceLocation id;
        final DynamicTexture texture;
        final int width;
        final int height;

        Entry(ResourceLocation id, DynamicTexture texture, int width, int height) {
            this.id = id;
            this.texture = texture;
            this.width = width;
            this.height = height;
        }
    }

    static Entry get(int mark, int size, boolean completed, boolean halo) {
        int clampedSize = Math.clamp(size, 12, 48);
        Key key = new Key(mark, clampedSize, completed, halo);
        Entry existing = CACHE.get(key);
        if (existing != null) {
            return existing;
        }
        int outSize = halo ? clampedSize + 2 : clampedSize;
        int[] argb = rasterizeArgb(mark, clampedSize, completed, halo);
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, outSize, outSize, false);
        for (int y = 0; y < outSize; y++) {
            int row = y * outSize;
            for (int x = 0; x < outSize; x++) {
                image.setPixelRGBA(x, y, argbToAbgr(argb[row + x]));
            }
        }
        DynamicTexture texture = new DynamicTexture(image);
        texture.setFilter(false, false);
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(
                JoblessReincarnation.MOD_ID, "dynamic/sea_chart_" + (++serial));
        Minecraft.getInstance().getTextureManager().register(id, texture);
        Entry created = new Entry(id, texture, outSize, outSize);
        CACHE.put(key, created);
        evictIfNeeded();
        return created;
    }

    private static void evictIfNeeded() {
        var manager = Minecraft.getInstance().getTextureManager();
        Iterator<Map.Entry<Key, Entry>> it = CACHE.entrySet().iterator();
        while (CACHE.size() > MAX_ENTRIES && it.hasNext()) {
            Entry evicted = it.next().getValue();
            it.remove();
            manager.release(evicted.id);
        }
    }

    static void clear() {
        Minecraft mc = Minecraft.getInstance();
        var manager = mc != null ? mc.getTextureManager() : null;
        for (Entry entry : CACHE.values()) {
            if (manager != null) {
                manager.release(entry.id);
            } else {
                entry.texture.close();
            }
        }
        CACHE.clear();
    }

    @SubscribeEvent
    private static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    /** NativeImage.setPixelRGBA expects ABGR byte order (alpha in bits 24..31, red in bits 0..7). */
    static int argbToAbgr(int argb) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        return (a << 24) | (b << 16) | (g << 8) | r;
    }

    static boolean insidePolar(int mark, double u, double v) {
        if (!CoastMark.valid(mark)) {
            return false;
        }
        double x = u - 11.5;
        double z = v - 11.5;
        double angle = StrictMath.atan2(z, x);
        double radius = 0.88
                + 0.06 * StrictMath.cos(3.0 * angle + ((mark >>> 16) & 255) / 39.0)
                + 0.035 * StrictMath.sin(5.0 * angle + ((mark >>> 8) & 255) / 39.0)
                + 0.025 * StrictMath.sin(9.0 * angle + (mark & 255) / 39.0);
        return StrictMath.hypot(x, z) <= 11.0 * radius;
    }

    static int[] rasterizeArgb(int mark, int targetSize, boolean completed, boolean halo) {
        int n = targetSize >= 24 ? 24 : targetSize;
        int stride = n + 2;
        int[] dist = new int[stride * stride];
        for (int j = 0; j < n; j++) {
            double v = n == 24 ? j : ((j + 0.5) * 24.0 / n - 0.5);
            for (int i = 0; i < n; i++) {
                double u = n == 24 ? i : ((i + 0.5) * 24.0 / n - 0.5);
                int p = (j + 1) * stride + (i + 1);
                boolean hit = n == 24 ? CoastMark.inside(mark, i, j) : insidePolar(mark, u, v);
                if (hit) {
                    dist[p] = 1 + Math.min(dist[p - 1], dist[p - stride]);
                }
            }
        }
        for (int j = n; j >= 1; j--) {
            for (int i = n; i >= 1; i--) {
                int p = j * stride + i;
                if (dist[p] > 0) {
                    dist[p] = Math.min(dist[p], 1 + Math.min(dist[p + 1], dist[p + stride]));
                }
            }
        }

        int[] base = new int[n * n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int p = (j + 1) * stride + (i + 1);
                boolean up = dist[p - stride] > 0;
                boolean left = dist[p - 1] > 0;
                boolean down = dist[p + stride] > 0;
                boolean right = dist[p + 1] > 0;
                int argb = 0;
                if (!completed) {
                    if (dist[p] == 1) {
                        argb = 0xF566523D;
                    } else if (dist[p] > 1) {
                        argb = halo ? 0xE1E5D7BA : 0x91E5D7BA;
                    }
                } else if (dist[p] == 0) {
                    if (down) {
                        argb = 0xFF6CA9A9;
                    } else if (up || left || right) {
                        argb = 0xFF3E6B6E;
                    }
                } else {
                    double ds = dist[p] * (24.0 / n);
                    boolean nw = (10 * i + 12 * j) < (253.0 * n / 24.0);
                    int rgb;
                    if (!up || !left) {
                        rgb = 0xF6E6BC;
                    } else if (!down || !right) {
                        rgb = 0x915840;
                    } else if (ds < 3.5) {
                        rgb = 0xCE9564;
                    } else if (ds < 4.5) {
                        rgb = nw ? 0xEFCB93 : 0xA96C46;
                    } else if (ds < 6.5) {
                        rgb = 0xD8A26C;
                    } else if (ds < 7.5) {
                        rgb = nw ? 0xF6E6BC : 0xA96C46;
                    } else {
                        rgb = 0xE5B780;
                    }
                    argb = 0xFF000000 | rgb;
                }
                base[j * n + i] = argb;
            }
        }

        int[] scaled;
        if (targetSize == n) {
            scaled = base;
        } else {
            scaled = new int[targetSize * targetSize];
            for (int y = 0; y < targetSize; y++) {
                int sy = (y * n) / targetSize;
                for (int x = 0; x < targetSize; x++) {
                    int sx = (x * n) / targetSize;
                    scaled[y * targetSize + x] = base[sy * n + sx];
                }
            }
        }

        if (!halo) {
            return scaled;
        }
        int outSize = targetSize + 2;
        int[] out = new int[outSize * outSize];
        for (int y = 0; y < targetSize; y++) {
            for (int x = 0; x < targetSize; x++) {
                int c = scaled[y * targetSize + x];
                if ((c >>> 24) == 0) {
                    continue;
                }
                for (int oy = -1; oy <= 1; oy++) {
                    for (int ox = -1; ox <= 1; ox++) {
                        int idx = (y + 1 + oy) * outSize + (x + 1 + ox);
                        if ((out[idx] >>> 24) == 0) {
                            out[idx] = 0xE1F1E6CD;
                        }
                    }
                }
            }
        }
        for (int y = 0; y < targetSize; y++) {
            for (int x = 0; x < targetSize; x++) {
                int c = scaled[y * targetSize + x];
                if ((c >>> 24) != 0) {
                    out[(y + 1) * outSize + (x + 1)] = c;
                }
            }
        }
        return out;
    }

    private SeaChartIcons() {}
}
