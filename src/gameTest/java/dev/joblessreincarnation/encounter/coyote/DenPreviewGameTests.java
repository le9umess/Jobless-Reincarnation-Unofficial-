package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.network.DenRingPayload;
import dev.joblessreincarnation.worldgen.demon.reward.DenGround;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DenPreviewGameTests {
    private static final long START = 1003;

    private static DenGround site(BlockPos pos) {
        return new DenGround(UUID.randomUUID(), pos, pos.below(), pos.east(), List.of());
    }

    @GameTest(template = "empty")
    public static void ringLeasesCoverExactlyThirtySecondsOnTheOriginalProtocol(GameTestHelper h) {
        var den = site(BlockPos.ZERO);
        var shown = new DenBattles.Preview(den, START);
        h.assertFalse(shown.matches(den, START - 1) || shown.matches(site(den.centre()), START)
                || shown.matches(den, START + 600), "Reject rollback, foreign identity and expiry");
        int end = 0;
        for (int age = 0; age <= 600; age++) {
            int ticks = shown.lease(START + age);
            int expected = switch (age) {
                case 0, 150, 300 -> 200;
                case 450 -> 150;
                default -> 0;
            };
            h.assertTrue(ticks == expected && shown.matches(den, START + age) == (age < 600),
                    "The ring and prompt suppression have one original deadline at age " + age);
            if (ticks != 0) {
                h.assertTrue(age == 0 || age < end, "Renew before the old lease fades");
                end = age + new DenRingPayload(den.centre(), ticks).ticks();
            }
        }
        h.assertTrue(end == 600, "Last renewal must stop at the preview deadline");
        h.succeed();
    }

    // Enter immediately after the real site's reach, identity and cooldown gates. The flat
    // server cannot host this landmark. No global battle, wolf, clock change or reward.
    @GameTest(template = "empty", batch = "denPreview")
    public static void clickAfterTwentyFiveSecondsJoinsAndExpiryRequiresFreshConfirmation(GameTestHelper h)
            throws ReflectiveOperationException {
        var den = site(h.absolutePos(new BlockPos(2, 2, 2)));
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(den.centre().getBottomCenter());
            for (int delay : new int[]{500, 599, 600, 601}) check(h, player, den, delay);
        }
        h.succeed();
    }

    private static void check(GameTestHelper h, ServerPlayer p, DenGround den, int delay)
            throws ReflectiveOperationException {
        var worldType = Class.forName(DenBattles.class.getName() + "$World");
        var fightType = Class.forName(DenBattles.class.getName() + "$Fight");
        var ctor = worldType.getDeclaredConstructor();
        ctor.setAccessible(true);
        var local = ctor.newInstance();
        var inspect = DenBattles.class.getDeclaredMethod("enrollOrPreview",
                ServerPlayer.class, DenGround.class, worldType, fightType, long.class);
        inspect.setAccessible(true);
        var refresh = DenBattles.class.getDeclaredMethod("refreshPreviews", ServerLevel.class, worldType, long.class);
        refresh.setAccessible(true);
        var previews = (Map<?, ?>) field(local, "previews");
        var players = (Map<?, ?>) field(local, "players");
        var id = p.getUUID();
        try {
            if (delay == 601) {
                // A flat pad has no valid original chest. No renewed ring or stale confirmation.
                inspect.invoke(null, p, den, local, null, START - 160);
                refresh.invoke(null, p.serverLevel(), local, START - 10);
                h.assertTrue(previews.isEmpty(), "A missing site cannot renew a preview");
            }
            inspect.invoke(null, p, den, local, null, START);
            var first = previews.get(id);
            inspect.invoke(null, p, den, local, null, START + 3);
            h.assertTrue(first != null && previews.get(id) == first && players.isEmpty(), "Debounce without restart");
            // Sample the old periodic eviction boundary, independently of terrain-dependent renewals.
            refresh.invoke(null, p.serverLevel(), local, 1240L);
            h.assertTrue(previews.get(id) == first, "Keep the original preview past ten seconds");
            if (delay > 600) {
                refresh.invoke(null, p.serverLevel(), local, START + 600);
                h.assertTrue(previews.isEmpty(), "Server cleanup at the original deadline");
            }
            long click = START + delay;
            inspect.invoke(null, p, den, local, null, click);
            if (delay >= 600) {
                h.assertTrue(players.isEmpty() && previews.get(id) instanceof DenBattles.Preview reopened
                        && reopened.tick() == click, "Expired input opens a new preview only");
                click += 4;
                inspect.invoke(null, p, den, local, null, click);
            }
            var fight = players.get(id);
            h.assertTrue(fight != null && previews.isEmpty(), "Direct registration on the eligible click: " + delay);
            var round = (DenRound) field(fight, "round");
            h.assertTrue(round.phase() == DenRound.Phase.GATHERING && round.participants().equals(List.of(id))
                    && round.deadline() == click + 60, "The separate solo countdown starts on enrollment");
        } finally {
            for (var fight : players.values()) ((DenBout) field(fight, "bout")).close();
        }
    }

    private static Object field(Object instance, String name) throws ReflectiveOperationException {
        var f = instance.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(instance);
    }
}
