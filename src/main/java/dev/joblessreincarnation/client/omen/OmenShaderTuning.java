package dev.joblessreincarnation.client.omen;

import net.minecraft.world.phys.Vec3;

/** How the purple omen sky looks under a shader pack, chosen from recordings of the game. Without a pack none of this is used. */
public final class OmenShaderTuning {
    /** The colour the pack's own sky is drawn towards by day and by night, and how far it goes there at full strength. */
    public static final Vec3 DAY_SKY = new Vec3(0.20, 0.07, 0.21);
    public static final float DAY_SKY_MIX = 1.00F;
    public static final Vec3 NIGHT_SKY = new Vec3(0.26, 0.02, 0.18);
    public static final float NIGHT_SKY_MIX = 0.90F;

    /** Complementary's marbled layer: thin enough to let the sky above through. */
    public static final float COMPLEMENTARY_BASE_ALPHA = 0.45F;
    public static final float COMPLEMENTARY_BASE_BOOST = 1.6F;
    /** Complementary's veins are light added over that layer, in this violet. */
    public static final float COMPLEMENTARY_VEIN_BOOST = 2.8F;
    public static final float COMPLEMENTARY_VEIN_R = 0.72F;
    public static final float COMPLEMENTARY_VEIN_G = 0.49F;
    public static final float COMPLEMENTARY_VEIN_B = 0.85F;

    /** Under other packs the veins cover this much, as they do without one. */
    public static final float OTHER_VEIN_ALPHA = 0.85F;

    private OmenShaderTuning() {}
}
