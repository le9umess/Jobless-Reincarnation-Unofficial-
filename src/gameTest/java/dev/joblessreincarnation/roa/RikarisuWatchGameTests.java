package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.terrain.JourneyRoute;
import dev.joblessreincarnation.worldgen.demon.terrain.RikarisuLayout;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The doorway verifier has independent real-fragment tests. Here the gate boolean is
 * controllable so an already open conversation can lose its supporting gate mid-turn. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RikarisuWatchGameTests {
    private static final String GATE="dialogue.jobless_reincarnation.rikarisu.gate.";
    private static final long TRIAL=945601272413284209L;
    private RikarisuWatchGameTests() {}

    @GameTest(template="empty", batch="passSurvey")
    public static void actualGuardWidthClearsStepsAndKeepsTheOriginalPairInView(GameTestHelper h) {
        for (long seed : new long[]{TRIAL,115,42,0,1,2,-1,5,8,134,144,159,176,219,225,-42,20261225,
                -TRIAL,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var atlas=new DemonAtlas(seed);
            var route=JourneyRoute.plan(atlas);
            var layout=RikarisuLayout.plan(atlas);
            var posts=route.sentries(atlas);
            h.assertTrue(posts.size()==2 && layout.pass().equals(route.pass()),"Both posts required on "+seed);
            if (seed==TRIAL) {
                h.assertTrue(route.sight(atlas).equals(posts),"Do not round the surveyed R3 poses");
                long size=layout.columns().stream().flatMap(c->c.runs().stream()).mapToLong(r->r.hi()-r.lo()+1).sum();
                h.assertTrue(size==61888,"Approved court and ridge volume");
            }
            for (var post : posts) h.assertTrue(post.fromPass()>0 && post.fromCover()<=-.5,
                    "Check coverage at the actual standing cell "+post+" / "+seed);
            int leaves=0, windows=0, lamps=0;
            for (var col : layout.columns()) for (var run : col.runs()) {
                h.assertTrue(run.lo()>col.ground() && run.hi()>=run.lo(),"No natural column overwritten");
                int count=run.hi()-run.lo()+1;
                if (run.id().equals("stonebark_planks")) leaves+=count;
                if (run.id().equals("black_iron_lit_window")) windows+=count;
                if (run.id().equals("directional_mine_lamp")) lamps+=count;
            }
            h.assertTrue(leaves==192 && windows==3 && lamps==2,"Two leaves, three windows and two posts "+seed);
        }
        h.succeed();
    }

    @GameTest(template="empty", batch="passAdmission")
    public static void onePairPerWorldNoLossOnVetoAndNoClaimingAnImpostor(GameTestHelper h) {
        var level=h.getLevel();
        try (var f=new Stage(h)) {
            f.ready=false;
            h.assertFalse(f.watch.admit(),"Cold or incomplete gate");
            f.ready=true;
            level.setBlock(f.at.east(2).above(),Blocks.STONE.defaultBlockState(),2);
            h.assertFalse(f.watch.admit(),"Both heads need room");
            level.setBlock(f.at.east(2).above(),Blocks.AIR.defaultBlockState(),2);
            boolean[] vetoed={false};
            Consumer<EntityJoinLevelEvent> cancel=e -> {
                if (e.getLevel()==level && e.getEntity() instanceof RikarisuGuard guard && !guard.snake()) {
                    vetoed[0]=true;
                    e.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class,cancel);
            try {
                h.assertTrue(!f.watch.admit() && vetoed[0] && f.guards().isEmpty(),"Roll back the first guard");
            } finally { NeoForge.EVENT_BUS.unregister(cancel); }
            h.assertTrue(f.watch.admit() && f.guards().size()==2,"Retry as a pair");
            var first=f.find(true);
            var second=f.find(false);
            h.assertTrue(!f.watch.admit() && !f.another(f.world).admit(),"No duplicate even with another director");
            var id=first.getUUID();
            first.discard();
            var visitor=ModContent.RIKARISU_GUARD_SNAKE.get().create(level);
            visitor.setUUID(id);
            visitor.stand(f.at.north(3).getBottomCenter(),f.at);
            try {
                h.assertTrue(level.addFreshEntity(visitor),"Set up a same-ID replacement");
                f.watch.dismiss();
                h.assertTrue(second.isRemoved() && level.getEntity(id)==visitor && !f.watch.admit(),
                        "Leave the foreign instance and the occupied ID alone");
            } finally { visitor.discard(); }
            h.assertTrue(f.watch.admit() && f.find(true).getUUID().equals(id),"Reattach only after the ID is free");
            f.watch.dismiss();
            var other=f.another(UUID.randomUUID());
            try {
                h.assertTrue(other.admit() && !f.find(true).getUUID().equals(id),"Independent world identities");
            } finally { other.dismiss(); }
        }
        h.succeed();
    }

    @GameTest(template="empty", batch="passDialogue")
    public static void sentriesSpeakOnlyForTheirOwnGateAndReader(GameTestHelper h) throws ReflectiveOperationException {
        var level=h.getLevel();
        try (var f=new Stage(h);
             var one=new CampLessonProbe(level,f.at.west(2).south(2).getBottomCenter());
             var two=new CampLessonProbe(level,f.at.west().south(2).getBottomCenter())) {
            h.assertTrue(f.watch.admit(),"Admit both");
            var watches=map();
            h.assertTrue(watches.putIfAbsent(level,f.watch)==null,"Isolated server");
            try {
                var snake=f.find(true);
                var boar=f.find(false);
                var off=NeoForge.EVENT_BUS.post(new PlayerInteractEvent.EntityInteract(one,InteractionHand.OFF_HAND,snake));
                h.assertTrue(off.isCanceled() && !NpcDialogues.reading(one),"No off-hand dialogue");
                one.setItemInHand(InteractionHand.MAIN_HAND,ModContent.MANA_READER.get().getDefaultInstance());
                use(h,one,snake,true);
                h.assertFalse(NpcDialogues.reading(one),"Mana reader has priority");
                one.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                use(h,one,snake,true);
                var initial=one.lastTurn();
                expect(h,one,"snake_halt");
                use(h,one,snake,false);
                h.assertTrue(one.received(NpcDialoguePayload.class).size()==1,"No repeated turn on fallback");
                h.assertTrue(two.received(NpcDialoguePayload.class).isEmpty(),"No broadcast");
                use(h,two,snake,false);
                expect(h,two,"snake_halt");
                one.answer(initial,NpcDialogueChoicePayload.CLOSE);
                use(h,one,snake,false);
                expect(h,one,"snake_repeat");
                one.answer(initial,NpcDialogueChoicePayload.CLOSE);
                h.assertTrue(NpcDialogues.reading(one),"Stale close ignored");
                one.answer(one.lastTurn(),NpcDialogueChoicePayload.CLOSE);
                one.stand(f.at.east(2).south(2).getBottomCenter(),180);
                use(h,one,boar,true);
                expect(h,one,"boar_warn");
                f.ready=false;
                h.assertTrue(!NpcDialogues.reading(one) && !NpcDialogues.reading(two),"Broken gate retires both");
                f.watch.dismiss();
                h.assertTrue(f.guards().isEmpty(),"Remove only the owned pair");
            } finally { watches.remove(level,f.watch); }
        }
        h.succeed();
    }

    private static void expect(GameTestHelper h, CampLessonProbe who, String name) {
        var turn=who.lastTurn();
        h.assertTrue(NpcDialogues.reading(who) && turn.pages().equals(List.of(Component.translatable(GATE+name)))
                && turn.choices().isEmpty(),"Guard spoke with no quest action: "+name);
    }

    private static void use(GameTestHelper h, CampLessonProbe player, RikarisuGuard guard, boolean precise) {
        if (precise) {
            var e=NeoForge.EVENT_BUS.post(new PlayerInteractEvent.EntityInteractSpecific(player,
                    InteractionHand.MAIN_HAND,guard,Vec3.ZERO));
            h.assertTrue(e.isCanceled() && e.getCancellationResult().consumesAction(),"Precise interaction");
        } else {
            var e=NeoForge.EVENT_BUS.post(new PlayerInteractEvent.EntityInteract(player,InteractionHand.MAIN_HAND,guard));
            h.assertTrue(e.isCanceled() && e.getCancellationResult().consumesAction(),"General interaction");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<ServerLevel,RikarisuWatch> map() throws ReflectiveOperationException {
        var field=RikarisuWatch.class.getDeclaredField("WATCHES");
        field.setAccessible(true);
        return (Map<ServerLevel,RikarisuWatch>)field.get(null);
    }

    private static final class Stage implements AutoCloseable {
        final Map<BlockPos,BlockState> original=new LinkedHashMap<>();
        final UUID world=UUID.randomUUID();
        final ServerLevel level;
        final BlockPos at;
        final RikarisuWatch watch;
        boolean ready=true;

        Stage(GameTestHelper h) {
            level=h.getLevel();
            at=h.absolutePos(new BlockPos(7,4,7));
            for (var p:BlockPos.betweenClosed(at.offset(-4,-1,-4),at.offset(4,3,4))) {
                original.put(p.immutable(),level.getBlockState(p));
                level.setBlock(p,(p.getY()<at.getY()?Blocks.STONE:Blocks.AIR).defaultBlockState(),2);
            }
            watch=another(world);
        }
        RikarisuWatch another(UUID world) {
            return new RikarisuWatch(level,world,at.south(15),at.west(2).getBottomCenter().add(.08,0,.05),
                    at.east(2).getBottomCenter().add(-.14,0,.15),() -> ready);
        }
        List<RikarisuGuard> guards() {
            return level.getEntitiesOfClass(RikarisuGuard.class,new AABB(at).inflate(4));
        }
        RikarisuGuard find(boolean snake) {
            return guards().stream().filter(v->v.snake()==snake).findFirst().orElseThrow();
        }
        @Override public void close() {
            watch.dismiss();
            original.forEach((p,state) -> level.setBlock(p,state,2));
        }
    }
}
