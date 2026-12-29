package dev.joblessreincarnation.client.aura;

import com.google.gson.JsonElement;
import dev.joblessreincarnation.client.PunchyFirstPerson;
import yesman.epicfight.client.renderer.patched.item.RenderItemBase;

/** Retain Epic Fight's third-person model. AuraBlade handles the vanilla hand and its outline. */
public final class PracticeSwordRenderer extends RenderItemBase {
    public PracticeSwordRenderer(JsonElement skin) { super(skin); }

    @Override public boolean forceVanillaFirstPerson() {
        return !PunchyFirstPerson.practiceModelActive() || super.forceVanillaFirstPerson();
    }

    public boolean permitsAnimation() { return !super.forceVanillaFirstPerson(); }
}
