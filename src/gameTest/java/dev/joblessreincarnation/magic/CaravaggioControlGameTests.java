package dev.joblessreincarnation.magic;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CaravaggioControlGameTests {
    @GameTest(template="empty")
    public static void windAndMireExcludeOnlyTheStoryHorse(GameTestHelper h) {
        var world=h.getLevel();
        var player=new FakePlayer(world,new GameProfile(UUID.randomUUID(),"G01Wind"));
        var story=ModContent.CARAVAGGIO.get().create(world);
        var ordinary=EntityType.HORSE.create(world);
        ordinary.setCustomName(story.getCustomName());
        h.assertTrue(ControlSpellTargets.canAffect(player,ordinary),"The wind and mire target filter still accepts a normal same-name horse");
        h.assertFalse(ControlSpellTargets.canAffect(player,story),"The actual story horse is protected from both control effects");
        h.succeed();
    }
    private CaravaggioControlGameTests() {}
}
