package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.reward.DenRewards;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DenClaimNoticeGameTests {
    private static final String PREFIX = "message.jobless_reincarnation.guard.";

    @GameTest(template = "empty")
    public static void denNoticeUsesOnlyTheDeliveredDeltaAndPreservesItemNames(GameTestHelper h) {
        var metal = new ItemStack(DemonSupplies.get("ochre_iron_ingot"), 2);
        var pelt = new ItemStack(DemonSupplies.get("coyote_pelt"), 4);
        var grant = new DenRewards.Grant(DenRewards.Claim.RECEIVED, List.of(metal, pelt));
        // Neither a later merge into the inventory nor a consumer of the response owns the delta.
        metal.grow(33);
        grant.contents().getLast().shrink(2);
        var parts = DenBattles.materials(grant.contents()).getSiblings();
        h.assertValueEqual(parts.size(), 3, "One localized separator between two repeat rewards");
        entry(h, parts.getFirst(), metal, 2);
        var separator = message(h, parts.get(1), "reward_separator");
        h.assertValueEqual(separator.getArgs().length, 0, "The recipient chooses the separator by locale");
        entry(h, parts.getLast(), pelt, 4);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void denNoticeNeverHasSeparatorsAtTheEdges(GameTestHelper h) {
        var fitting = new ItemStack(DemonSupplies.get("ochre_fitting"), 2);
        var parts = DenBattles.materials(List.of(ItemStack.EMPTY, fitting, ItemStack.EMPTY)).getSiblings();
        h.assertValueEqual(parts.size(), 1, "Exactly the actual stack, without empty slots or separators");
        entry(h, parts.getFirst(), fitting, 2);
        h.assertTrue(DenBattles.materials(List.of()).getSiblings().isEmpty(), "No award entries when nothing moved");
        h.succeed();
    }

    private static void entry(GameTestHelper h, Component c, ItemStack stack, int amount) {
        var args = message(h, c, "reward_entry").getArgs();
        h.assertValueEqual(args.length, 2, "Name and delivered count");
        h.assertTrue(stack.getHoverName().equals(args[0]) && Integer.valueOf(amount).equals(args[1]),
                "Preserve the translated name and the delivered count, independent of resulting stack size");
    }

    private static TranslatableContents message(GameTestHelper h, Component c, String key) {
        h.assertTrue(c.getContents() instanceof TranslatableContents, "No server-localized item strings");
        var contents = (TranslatableContents)c.getContents();
        h.assertValueEqual(contents.getKey(), PREFIX + key, "Personal reward message key");
        return contents;
    }
}
