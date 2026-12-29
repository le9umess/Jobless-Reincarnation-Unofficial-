package dev.joblessreincarnation.worldgen.demon.gear;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.HashMap;
import net.minecraft.resources.ResourceLocation;
import yesman.epicfight.api.event.EpicFightEventHooks;
import yesman.epicfight.registry.deferred.holders.DeferredWeapon;
import yesman.epicfight.registry.entries.EpicFightItemCapabilityPresets;
import yesman.epicfight.world.capabilities.item.WeaponCapability;

/** Reuse Epic Fight's moves and controllers without writing into a shared preset's modifiers. */
final class WastelandWeaponTypes {
    private WastelandWeaponTypes() {}

    static void register() {
        EpicFightEventHooks.Registry.WEAPON_CAPABILITY_PRESET.registerEvent(event -> {
            var types = event.getTypeEntry();
            types.put(id("ochre_sabre"), item -> isolated(EpicFightItemCapabilityPresets.SWORD));
            types.put(id("stonebark_spear"), item -> isolated(EpicFightItemCapabilityPresets.SPEAR));
            types.put(id("wolf_fang_dagger"), item -> isolated(EpicFightItemCapabilityPresets.DAGGER));
            types.put(id("tortoise_maul"), item -> isolated(EpicFightItemCapabilityPresets.AXE));
            types.put(id("ochre_pickaxe"), item -> pickaxe());
            types.put(id("fossil_chisel"), item -> pickaxe());
            types.put(id("rowin_curved_blade"), item -> isolated(EpicFightItemCapabilityPresets.SWORD));
            types.put(id("pauls_gift_sword"), item -> isolated(EpicFightItemCapabilityPresets.SWORD));
            types.put(id("practice_wooden_sword"), item -> isolated(EpicFightItemCapabilityPresets.SWORD));
        });
    }

    private static WeaponCapability.Builder pickaxe() {
        // The built-in pickaxe inherits its movements and collision geometry from the axe.
        var copy = new LocalBuilder();
        WeaponCapability.applyWeapon(copy, EpicFightItemCapabilityPresets.AXE.value());
        WeaponCapability.applyWeapon(copy, EpicFightItemCapabilityPresets.PICKAXE.value());
        return copy.withoutModifiers();
    }

    private static ResourceLocation id(String key) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, key);
    }

    private static WeaponCapability.Builder isolated(DeferredWeapon preset) {
        var copy = new LocalBuilder();
        WeaponCapability.applyWeapon(copy, preset.value());
        // applyWeapon copies the motion providers but does not transfer the base weapon's tag.
        return copy.withoutModifiers().addTag(preset.getId());
    }

    private static final class LocalBuilder extends WeaponCapability.Builder {
        WeaponCapability.Builder withoutModifiers() {
            // In 21.17.3.1 Builder.copy() shares the style maps. applyWeapon() on a fresh
            // builder owns its outer map but still references each preset's inner map.
            // Drop the references before EF applies this item's datapack attributes.
            attributeMap = new HashMap<>();
            return this;
        }
    }
}
