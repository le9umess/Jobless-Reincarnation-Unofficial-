package dev.joblessreincarnation.client.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.ModelEvent;

/**
 * Props NPCs carry, side-loaded as standalone models. Roxy's staff is not an item: nothing for it is registered or
 * obtainable. Paul's practice sword is the practice wooden sword's own item model, so he holds what the player holds.
 */
public final class NpcHeldModels {
    /** Roxy's own staff (white crook, blue gem), {@code assets/jobless_reincarnation/models/npc/roxy_staff.json}. */
    public static final ModelResourceLocation ROXY_STAFF =
            ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "npc/roxy_staff"));

    /** The practice wooden sword's item model, {@code assets/jobless_reincarnation/models/item/practice_wooden_sword.json}. */
    public static final ModelResourceLocation PAUL_PRACTICE_SWORD =
            ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "item/practice_wooden_sword"));

    /** R3 serpent sentry only. Never an inventory model or a registered item. */
    public static final ModelResourceLocation PASS_SCABBARD =
            ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "npc/pass_scabbard"));

    // Use the raw authored geometry at the NPC palm. Inventory display transforms belong to players.
    public static final ModelResourceLocation ROWIN_SPEAR = ModelResourceLocation.standalone(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "npc/rowin_short_spear"));
    public static final ModelResourceLocation ROKUS_CANE = ModelResourceLocation.standalone(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "npc/rokus_cane"));
    public static final ModelResourceLocation ROWIN_BLADE = ModelResourceLocation.standalone(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "item/rowin_curved_blade"));

    public static void register(ModelEvent.RegisterAdditional event) {
        event.register(ROXY_STAFF);
        event.register(PASS_SCABBARD);
        event.register(ROWIN_SPEAR);
        event.register(ROKUS_CANE);
        event.register(ROWIN_BLADE);
        event.register(PAUL_PRACTICE_SWORD);
    }

    private NpcHeldModels() {}
}
