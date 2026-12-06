package dev.joblessreincarnation.client.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import dev.joblessreincarnation.npc.TownsfolkEntity.Role;
import dev.joblessreincarnation.npc.TownsfolkEntity.Variant;
import java.util.EnumMap;
import net.minecraft.resources.ResourceLocation;
import yesman.epicfight.api.client.model.Meshes.MeshAccessor;
import yesman.epicfight.client.mesh.HumanoidMesh;

/** Shared role/variant routing for the vanilla body pass and Epic Fight's patched body pass. */
public final class TownsfolkLook {
    private static final EnumMap<Role, MeshAccessor<HumanoidMesh>> MESHES = new EnumMap<>(Role.class);
    private static final ResourceLocation[][] SKINS = new ResourceLocation[Role.values().length][Variant.values().length];

    static {
        for (Role role : Role.values()) {
            MESHES.put(role, MeshAccessor.create(JoblessReincarnation.MOD_ID, "entity/townsfolk/" + role.id(),
                    loader -> loader.loadSkinnedMesh(HumanoidMesh::new)));
            String folder = "textures/entity/townsfolk/";
            for (Variant variant : Variant.values())
                SKINS[role.ordinal()][variant.ordinal()] = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID,
                        folder + role.id() + "_" + variant.id() + ".png");
        }
    }

    public static MeshAccessor<HumanoidMesh> mesh(Role role) {
        return MESHES.get(role);
    }

    public static ResourceLocation skin(TownsfolkEntity entity) {
        return skin(entity.role(), entity.variant());
    }

    static ResourceLocation skin(Role role, Variant variant) {
        return SKINS[role.ordinal()][variant.ordinal()];
    }

    public static float meshScale(Role role) {
        return switch (role) {
            case MAN, GUARD_TRAVELER -> 1.08F;
            case WOMAN -> 1.0F;
            case CHILD -> TownsfolkEntity.CHILD_SCALE;
        };
    }

    private TownsfolkLook() {}
}
