package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.entity.animal.horse.Variant;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ExcursionTravelGameTests {
    @GameTest(template = "graduation_road", batch = "excursionHorseIdentity", skyAccess = true)
    public static void loadedHorseIdentitySurvivesUnloadAndOnlyConfirmedRemovalAllowsReplacement(GameTestHelper h) {
        try (var f = new ExcursionTestVillage(h)) {
            f.install();
            CaravaggioEntity original = f.horse;
            UUID id = original.getUUID();
            var ordinary = EntityType.HORSE.create(f.world);
            ordinary.setCustomName(original.getCustomName());
            ordinary.moveTo(Vec3.atBottomCenterOf(f.gate.east(5)));
            h.assertTrue(f.world.addFreshEntity(ordinary), "Ordinary same-name horse exists in the same real level");
            try {
                var player = f.player("G01HorseCare");
                h.assertTrue(original.isTamed() && original.isSaddled() && original.getVariant() == Variant.DARK_BROWN,
                        "The registered horse has its vanilla fixed coat and saddle");
                h.assertFalse(original.canBeLeashed() || original.canFallInLove() || original.canMate(ordinary)
                                || original.isFood(Items.GOLDEN_CARROT.getDefaultInstance()) || original.canUsePortal(false),
                        "Riding stock, breeding, food, portals and player leads are disabled");
                original.setCustomName(Component.literal("second name"));
                h.assertValueEqual(original.getCustomName(), Component.translatable("entity.jobless_reincarnation.caravaggio"), "The story name is stable");
                h.assertFalse(player.startRiding(original), "A real player cannot mount Caravaggio");
                var cart = EntityType.MINECART.create(f.world);
                cart.setPos(original.position());
                h.assertTrue(f.world.addFreshEntity(cart),"The natural rideable minecart is admitted");
                try {
                    cart.tick();
                    h.assertFalse(original.isPassenger() || original.startRiding(cart,true),
                            "Neither vanilla cart pickup nor a forced mount can take the story horse");
                } finally { cart.discard(); }
                h.assertFalse(dev.joblessreincarnation.magic.AttackSpellImpact.canAffect(player,original),
                        "Shared attack magic rejects the actual village horse before applying any impact");
                var stone = new dev.joblessreincarnation.magic.StoneCannonProjectile(f.world,player);
                try {
                    stone.setPos(original.position().add(0,.7,-2));
                    stone.setDeltaMovement(0,0,1.4);
                    h.assertTrue(f.world.addFreshEntity(stone),"An actual stone projectile approaches the horse");
                    Vec3 oldMotion=original.getDeltaMovement();
                    float oldHealth=original.getHealth();
                    for(int i=0;i<4 && !stone.isRemoved();i++)stone.tick();
                    h.assertTrue(original.getHealth()==oldHealth && original.getDeltaMovement().equals(oldMotion),
                            "Stone Cannon contact gives the horse neither damage nor knockback");
                } finally { stone.discard(); }
                original.setLeashedTo(player,true);
                h.assertFalse(original.isLeashed(), "A vanilla player leash never attaches");
                var click = NeoForge.EVENT_BUS.post(new PlayerInteractEvent.EntityInteract(player,InteractionHand.MAIN_HAND,original));
                h.assertTrue(click.isCanceled() && click.getCancellationResult().consumesAction(), "Right click is consumed before vanilla item interactions");
                float health = original.getHealth();
                h.assertFalse(original.hurt(f.world.damageSources().generic(), 9), "Ordinary damage is refused");
                h.assertTrue(original.getHealth() == health, "The horse remains healthy");
                CompoundTag snapshot = new CompoundTag();
                h.assertTrue(original.save(snapshot), "Vanilla saves the original horse");
                original.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
                h.assertTrue(ExcursionTravel.availableHorse(f.world) == null, "An unloaded UUID never spawns a second horse");
                var stored = ExcursionTravelData.existing(f.world).save(new CompoundTag(),f.world.registryAccess());
                f.world.getDataStorage().set(ExcursionTravelData.NAME,ExcursionTravelData.load(stored,f.world.registryAccess()));
                h.assertTrue(ExcursionTravel.availableHorse(f.world) == null, "Reloaded receipts do not adopt another named horse");
                f.horse = (CaravaggioEntity)EntityType.loadEntityRecursive(snapshot,f.world,entity -> entity);
                f.horse.setOnGround(true);
                h.assertTrue(f.world.addFreshEntity(f.horse) && ExcursionTravel.availableHorse(f.world) == f.horse
                        && id.equals(f.horse.getUUID()), "The actual original UUID returns after its chunk reload");
                f.horse.discard();
                h.assertTrue(ExcursionTravel.availableHorse(f.world) == null, "Confirmed permanent removal cannot respawn it in the same day");
                f.world.setDayTime(24_000);
                f.horse = ExcursionTravel.availableHorse(f.world);
                h.assertTrue(f.horse != null && !id.equals(f.horse.getUUID()) && ExcursionTravel.horse(f.world) == f.horse,
                        "The next morning permits exactly one newly registered replacement");
                h.assertTrue(f.world.getEntity(ordinary.getUUID()) == ordinary, "A player's same-name horse was never touched");
            } finally { ordinary.discard(); }
        }
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "excursionReturnLedger", skyAccess = true, timeoutTicks = 3200)
    public static void emptyDimensionDropsTicketsThenVillageObserverSeesTheSameActorsReturn(GameTestHelper h) {
        recoverPair(h,false);
    }

    @GameTest(template="graduation_road",batch="excursionPastureWalk",skyAccess=true,timeoutTicks=1800)
    public static void displacedHorseWalksBackAcrossSeveralFollowRanges(GameTestHelper h) {
        var f=new ExcursionTestVillage(h);
        try {
            f.install(); f.player("G01Pasture");
            var data=ExcursionTravelData.existing(f.world);
            UUID id=f.horse.getUUID();
            for(int z=0;z<=54;z++)for(int x=-4;x<=4;x++)f.world.setBlock(data.pasture.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            f.horse.moveTo(Vec3.atBottomCenterOf(data.pasture.south(50)));f.horse.setOnGround(true);
            h.assertTrue(ExcursionTravel.availableHorse(f.world)==null,"The actual horse is initially too far away to depart");
            Vec3[] previous={f.horse.position()};
            h.onEachTick(()->{
                if(f.closed)return;
                try{
                    h.assertTrue(previous[0].distanceToSqr(f.horse.position())<2.25,"Idle pasture recovery walks real steps");
                    previous[0]=f.horse.position();
                    if(ExcursionTravel.availableHorse(f.world)==f.horse){
                        h.assertTrue(f.horse.getUUID().equals(id)&&f.horse.canEatGrass(),"The same horse can graze and be collected again");
                        f.close();h.succeed();
                    }
                }catch(RuntimeException|Error error){f.close();throw error;}
            });
            h.runAfterDelay(1750,()->{if(!f.closed){var at=f.horse.position();f.close();h.fail("The horse did not return from 50 blocks away: "+at);}});
        }catch(RuntimeException|Error error){f.close();throw error;}
    }

    @GameTest(template="graduation_road",batch="excursionEmptyTrail",skyAccess=true)
    public static void oldEmptyTrailKeepsTheHorseAndReturnTransaction(GameTestHelper h) {
        try(var f=new ExcursionTestVillage(h)){
            f.install();
            UUID id=UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(f.world,id,f.teacher,f.horse),"A departure has taken ownership of the real pair");
            var old=ExcursionTravelData.existing(f.world).save(new CompoundTag(),f.world.registryAccess());
            old.putLongArray("trail",new long[0]);
            old.putInt("return_ticks",11760); old.putInt("rest",237);
            var back=ExcursionTravelData.load(old,f.world.registryAccess());
            h.assertTrue(back.readable() && id.equals(back.session) && f.horse.getUUID().equals(back.horse)
                            && f.teacher.getUUID().equals(back.teacher) && back.trail.size()==1 && back.trail.getFirst().horse().equals(back.pasture),
                    "A saved early departure still owns the original horse and has a genuine return fallback");
            h.assertTrue(back.returnTicks==12000 && back.rest==237,"A legacy post-timeout rest cannot restore spent ticket budget");
            var unknown=old.copy(); unknown.putInt("version",71);
            var future=ExcursionTravelData.load(unknown,f.world.registryAccess());
            h.assertTrue(!future.readable()&&future.save(new CompoundTag(),f.world.registryAccess()).equals(unknown),
                    "An unknown future record remains preserved");
        } h.succeed();
    }

    @GameTest(template="graduation_road",batch="excursionReturnBudget",skyAccess=true,timeoutTicks=1500)
    public static void frozenClockAndReloadedRestCannotSpendOrRenewReturnTickets(GameTestHelper h) {
        var f=new ExcursionTestVillage(h);
        try{
            f.install();f.player("G01ReturnBudget");
            UUID id=UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(f.world,id,f.teacher,f.horse),"The teacher and horse start their real trip");
            var prison=f.gate.south(23);
            f.teacher.moveTo(Vec3.atBottomCenterOf(prison));f.horse.moveTo(Vec3.atBottomCenterOf(prison.east(3)));
            f.teacher.setOnGround(true);f.horse.setOnGround(true);
            for(var centre:List.of(prison,prison.east(3)))
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)if(dx!=0||dz!=0)
                    for(int dy=0;dy<3;dy++)f.world.setBlock(centre.offset(dx,dy,dz),Blocks.STONE.defaultBlockState(),2);
            ExcursionTravel.beginReturn(f.world,id);
            var data=ExcursionTravelData.existing(f.world);
            data.returnTicks=11999;
            var rate=f.world.getServer().tickRateManager();boolean before=rate.isFrozen();
            try{
                rate.setFrozen(true);rate.tick();
                for(int i=0;i<40;i++) ExcursionTravel.clock(new net.neoforged.neoforge.event.tick.ServerTickEvent.Post(()->true,f.world.getServer()));
                h.assertTrue(data.returnTicks==11999 && data.rest==0,"Forty frozen server posts consume zero active return ticks");
            }finally{rate.setFrozen(before);rate.tick();}
            long[] released={-1}; boolean[] tried={false};
            h.onEachTick(()->{
                if(f.closed)return;
                try{
                    var d=ExcursionTravelData.existing(f.world);
                    if(released[0]<0) {
                        if(d.rest==0)return;
                        h.assertTrue(d.returnTicks==12000 && !f.teacher.underExcursionControl(),"Timeout yields MOVE at the saved limit");
                        h.assertFalse(f.teacher.canUsePortal(false) || f.teacher.canChangeDimensions(f.world,f.world.getServer().getLevel(net.minecraft.world.level.Level.NETHER)),
                                "A resting teacher with an outstanding trip is still protected from portal transfer");
                        var saved=d.save(new CompoundTag(),f.world.registryAccess());
                        ExcursionTravel.unload(f.world);
                        f.world.getDataStorage().set(ExcursionTravelData.NAME,ExcursionTravelData.load(saved,f.world.registryAccess()));
                        released[0]=h.getTick();
                        return;
                    }
                    h.assertTrue(d.returnTicks==12000 && ExcursionTravel.returnTicketCount(f.world)==0
                                    && !f.teacher.canUsePortal(false),
                            "Neither reloading nor subsequent retry windows can rearm tickets or portals");
                    if(d.rest==0 && f.teacher.underExcursionControl())tried[0]=true;
                    if(h.getTick()-released[0]>=1000){
                        h.assertTrue(tried[0] && id.equals(d.session),"The same blocked obligation can retry on naturally simulated ground");
                        f.close();h.succeed();
                    }
                }catch(RuntimeException|Error e){f.close();throw e;}
            });
            h.runAfterDelay(1440,()->{if(!f.closed){f.close();h.fail("No post-timeout natural retry");}});
        }catch(RuntimeException|Error e){f.close();throw e;}
    }

    @GameTest(template="graduation_road",batch="excursionObservedPasture",skyAccess=true)
    public static void visibleHorseAlreadyOnPastureNeverBlocksTheHiddenTeacher(GameTestHelper h) {
        try(var f=new ExcursionTestVillage(h)){
            f.install();
            var viewer=f.player("G01SeesOnlyHorse");
            UUID id=UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(f.world,id,f.teacher,f.horse),"The planned pair is in the ledger");
            ExcursionTravel.beginReturn(f.world,id);
            var d=ExcursionTravelData.existing(f.world);
            f.horse.moveTo(Vec3.atBottomCenterOf(d.pasture));f.horse.setOnGround(true);
            f.teacher.moveTo(Vec3.atBottomCenterOf(f.gate.offset(-12,0,23)));f.teacher.setOnGround(true);
            d.horseHome=false;d.returnTicks=11999;
            double sight=Math.max(96,(f.world.getServer().getPlayerList().getViewDistance()+2)*16.0);
            viewer.moveTo(Vec3.atBottomCenterOf(d.pasture).add(sight-1,0,0));
            var horseBefore=f.horse.position();
            h.assertTrue(ExcursionTravel.unseenDestination(f.world,f.teacher,f.home,true)!=null
                            && ExcursionTravel.unseenDestination(f.world,f.horse,d.pasture,false)==null,
                    "The teacher and home are hidden; the horse is visible on its own grass");
            ExcursionTravel.clock(new net.neoforged.neoforge.event.tick.ServerTickEvent.Post(()->true,f.world.getServer()));
            h.assertTrue(!ExcursionTravel.busy(f.world)&&f.teacher.insideHome(f.teacher.position())&&f.horse.position().equals(horseBefore),
                    "Only the missing teacher was returned; the watched original horse never moved");
        } h.succeed();
    }

    @GameTest(template="graduation_road",batch="excursionSurvivingTicket",skyAccess=true,timeoutTicks=5000)
    public static void permanentRemovalKeepsTheOtherActorsRealFootLease(GameTestHelper h) {
        var f=new ExcursionTestVillage(h);
        TicketType<UUID> setup=TicketType.create("jr_two_known_return_feet",UUID::compareTo);
        UUID owner=UUID.randomUUID();
        ChunkPos first=new ChunkPos(f.gate),second=new ChunkPos(f.gate.south(34));
        Runnable cleanup=()->{
            f.world.getChunkSource().removeRegionTicket(setup,first,3,owner,false);
            f.world.getChunkSource().removeRegionTicket(setup,second,3,owner,false);
            f.close();
        };
        try{
            f.install(); f.player("G01RetainedFoot");
            f.world.getChunkSource().addRegionTicket(setup,first,3,owner,false);
            f.world.getChunkSource().addRegionTicket(setup,second,3,owner,false);
            UUID session=UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(f.world,session,f.teacher,f.horse),"Both original actors joined the trip");
            var field=f.gate.south(34);
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)
                f.world.setBlock(field.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            f.horse.moveTo(Vec3.atBottomCenterOf(field)); f.horse.setOnGround(true);
            f.teacher.moveTo(Vec3.atBottomCenterOf(f.gate.south(4))); f.teacher.setOnGround(true);
            ExcursionTravel.beginReturn(f.world,session);
            f.teacher.setNoAi(true); f.horse.setNoAi(true);
            h.onEachTick(()->{
                if(f.closed)return;
                try{
                    if(ExcursionTravel.returnTicketCount(f.world)<2) return;
                    f.horse.discard();
                    h.assertTrue(ExcursionTravel.returnTicketCount(f.world)>0,
                            "The physical horse's leave event cannot tear down all leases under the remaining teacher");
                    var d=ExcursionTravelData.existing(f.world);
                    h.assertTrue(d.tripHorseLost && !d.teacherLost && d.teacher.equals(f.teacher.getUUID()),
                            "Only the confirmed removed actor was marked lost");
                    cleanup.run();h.succeed();
                }catch(RuntimeException|Error e){cleanup.run();throw e;}
            });
            h.runAfterDelay(4900,()->{if(!f.closed){cleanup.run();h.fail("Both tracked feet never obtained a proven return lease");}});
        }catch(RuntimeException|Error e){cleanup.run();throw e;}
    }

    @GameTest(template="graduation_road",batch="excursionForeignLookup",skyAccess=true,timeoutTicks=22000)
    public static void anActiveReturnChecksTheForeignHorseOnlyDuringItsLookupWindow(GameTestHelper h) {
        var f=new ExcursionTestVillage(h);
        var foreign=f.world.getServer().getLevel(net.minecraft.world.level.Level.END);
        h.assertTrue(foreign!=null,"A separate server dimension is available for the old horse receipt");
        var remote=new ChunkPos(51_200+Math.floorMod(UUID.randomUUID().hashCode(),20_000),-44_300);
        var at=remote.getMiddleBlockPosition(192);
        UUID prepareId=UUID.randomUUID();
        TicketType<UUID> prepare=TicketType.create("jr_foreign_horse_tracked_only",UUID::compareTo);
        var check=new Object(){
            boolean opened,seen,closed;
            long started;
            int fullColumns;
            final java.util.Map<BlockPos,net.minecraft.world.level.block.state.BlockState> savedFloor=new java.util.HashMap<>();
            String state(){
                return "halo="+fullColumns+"/49, opened="+opened+", seen="+seen+", elapsed="+(h.getTick()-started)
                        +", windowTick="+Math.floorMod(f.world.getGameTime(),600)+", foreignRunning="+foreign.isPositionEntityTicking(at)
                        +", source="+at+", held="+ExcursionTravel.returnTicketCount(f.world);
            }
            void close(){
                if(closed)return;closed=true;
                f.close();
                savedFloor.forEach((pos,state)->{
                    var c=foreign.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
                    if(c!=null)c.setBlockState(pos,state,false);
                });
                for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)
                    foreign.getChunkSource().removeRegionTicket(prepare,new ChunkPos(remote.x+x,remote.z+z),0,prepareId);
            }
            void tick(){
                if(closed)return;
                try{
                    // Keep polling across early returns while generation or the next clock window is pending.
                    h.runAfterDelay(1,this::tick);
                    long cycle=Math.floorMod(f.world.getGameTime(),600);
                    if(!opened){
                        if(h.getTick()>=19_000) h.fail("The foreign FULL-only halo did not finish preparing: "+state());
                        fullColumns=0;
                        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)
                            if(foreign.getChunkSource().getChunkNow(remote.x+x,remote.z+z)!=null)fullColumns++;
                        if(fullColumns!=49 || !foreign.areEntitiesLoaded(remote.toLong()))return;
                        if(cycle<240 || cycle>420)return;
                        h.assertFalse(foreign.isPositionEntityTicking(at),"FULL-only foreign preparation provides no entity simulation");
                        // Establish the gate/pasture scene only now. While the remote region prepares, an
                        // idle village tutor legitimately walks home instead of waiting at our setup gate.
                        f.install();
                        UUID id=UUID.randomUUID();
                        h.assertTrue(ExcursionTravel.begin(f.world,id,f.teacher,f.horse),"Start with the real original mare and teacher: gate="
                                +GraduationJourney.atGate(f.teacher)+", horseReady="+(ExcursionTravel.availableHorse(f.world)==f.horse)
                                +", tutor="+f.teacher.position()+", horse="+f.horse.position()+", feet="+f.teacher.onGround()+"/"+f.horse.onGround());
                        var c=foreign.getChunkSource().getChunkNow(remote.x,remote.z);
                        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
                            var pos=at.offset(x,-1,z);
                            savedFloor.put(pos,c.getBlockState(pos));
                            c.setBlockState(pos,Blocks.GRASS_BLOCK.defaultBlockState(),false);
                        }
                        var data=ExcursionTravelData.existing(f.world);
                        var outwardTrail=List.copyOf(data.trail);
                        // Exercise the real leave and added callbacks for an externally displaced original.
                        h.assertTrue(f.horse.returnSameHorse(foreign,Vec3.atBottomCenterOf(at))
                                        && foreign.getEntity(f.horse.getUUID())==f.horse && f.world.getEntity(f.horse.getUUID())==null
                                        && data.horseLast.dimension()==foreign.dimension() && !data.tripHorseLost,
                                "The same living horse is actually transferred; its foreign receipt is not a removal");
                        ExcursionTravel.beginReturn(f.world,id);
                        h.assertTrue(data.trail.equals(outwardTrail) && data.horseLast.dimension()==foreign.dimension(),
                                "Return retains the real foreign position without importing it into the Overworld trail");
                        opened=true;started=h.getTick();
                    } else {
                        if(h.getTick()-started>=1500) h.fail("The prior foreign position was not queried in a bounded lookup window: "+state());
                        if(!seen && cycle<200 && foreign.isPositionEntityTicking(at))seen=true;
                        if(cycle>=240 && !seen)
                            h.assertFalse(foreign.isPositionEntityTicking(at),"An ordinary return cannot ticket the foreign dimension outside its lookup window");
                        if(seen && cycle>=240) {
                            h.assertFalse(foreign.isPositionEntityTicking(at),"The foreign position loses its real entity-ticking lease between searches");
                            h.assertTrue(ExcursionTravel.returning(f.world),"A missing foreign entity is not replaced or reported as returned");
                            close();h.succeed();return;
                        }
                    }
                }catch(RuntimeException|Error error){close();throw error;}
            }
        };
        try{
            f.player("G01ForeignGuard").moveTo(h.absoluteVec(new Vec3(2,2,2)));
            for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)
                foreign.getChunkSource().addRegionTicket(prepare,new ChunkPos(remote.x+x,remote.z+z),0,prepareId);
            h.runAfterDelay(1,check::tick);
            h.runAfterDelay(21900,()->{if(!check.closed){String state=check.state();check.close();h.fail("Foreign lookup fixture did not settle: "+state);}});
        }catch(RuntimeException|Error e){check.close();throw e;}
    }

    @GameTest(template = "graduation_road", batch = "excursionSeparatedRecovery", skyAccess = true, timeoutTicks = 3200)
    public static void aTeacherAlreadyHomeNeverPullsTheStrandedHorseTowardsAnUnwalkedCorner(GameTestHelper h) {
        recoverPair(h,true);
    }

    private static void recoverPair(GameTestHelper h,boolean separated) {
        var f = new ExcursionTestVillage(h);
        try {
            f.install();
            var observer = f.player("G01VillageOnly");
            observer.moveTo(Vec3.atBottomCenterOf(f.home).add(0,0,-2));
            UUID session = UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(f.world,session,f.teacher,f.horse), "A real loaded pair grants exclusive movement");
            h.assertFalse(ExcursionTravel.begin(f.world,UUID.randomUUID(),f.teacher,f.horse), "A second director cannot take the travelling teacher");
            UUID horseId = f.horse.getUUID(), teacherId = f.teacher.getUUID();
            var to = f.gate.south(26);
            var companion = to.north(3);
            var trip = new Object() {
                boolean picked, returning, alone, rejoined, sawTicket;
                int followed;
                long emptySince;
                int waypoint;
                Vec3 oldT = f.teacher.position(), oldH = f.horse.position();
                void tick() {
                    if (f.closed) return;
                    try {
                        h.assertTrue(oldT.distanceToSqr(f.teacher.position()) < 2.25 && oldH.distanceToSqr(f.horse.position()) < 2.25,
                                "Normal outward and recovery movement use real steps");
                        oldT = f.teacher.position(); oldH = f.horse.position();
                        if (!picked) {
                            var motion = ExcursionTravel.pickup(f.world,session);
                            h.assertTrue(motion != ExcursionTravel.Motion.BLOCKED,"Teacher reaches the actual pasture horse");
                            picked = motion == ExcursionTravel.Motion.ARRIVED;
                        } else if (!returning) {
                            h.assertTrue(f.horse.leaderId() == f.teacher.getId() && !f.horse.isLeashed(),"The moving lead has no vanilla item physics");
                            BlockPos goal = waypoint < 3 ? f.gate.south(6+waypoint*7) : to;
                            var motion = waypoint < 3 ? ExcursionTravel.walkWaypoint(f.world,session,goal)
                                    : ExcursionTravel.walk(f.world,session,to,companion);
                            h.assertTrue(motion != ExcursionTravel.Motion.BLOCKED,"Both actors can walk the test corridor: waypoint="+waypoint
                                    +", target="+goal+", teacher="+f.teacher.position()+", horse="+f.horse.position()
                                    +", teacherPath="+f.teacher.getNavigation().getTargetPos()+", horsePath="+f.horse.getNavigation().getTargetPos()
                                    +", waiting="+ExcursionTravel.isWaitingForHorse(f.world,session));
                            if (motion != ExcursionTravel.Motion.ARRIVED) return;
                            if (waypoint < 3) { waypoint++; return; }
                            h.assertTrue(ExcursionTravel.tie(f.world,session) && f.horse.leaderId() < 0,"Both stopped at their distinct real standing cells");
                            f.horse.setEating(true);
                            h.assertFalse(f.horse.canEatGrass() || f.horse.isEating(),"The resting performance horse cannot lower its head to graze");
                            ExcursionTravel.beginReturn(f.world,session);
                            returning = true;
                        } else if (!alone) {
                            sawTicket |= ExcursionTravel.returnTicketCount(f.world)>0;
                            if (!sawTicket) return;
                            observer.discard();
                            h.assertTrue(f.world.players().isEmpty(),"The Overworld really has no remaining player");
                            alone = true;
                            emptySince = h.getTick();
                        } else if (!rejoined) {
                            if (h.getTick()-emptySince < 10) return;
                            h.assertValueEqual(ExcursionTravel.returnTicketCount(f.world),0,"All session tickets are released in the empty dimension");
                            if (h.getTick()-emptySince < 310) return;
                            var saved = ExcursionTravelData.existing(f.world).save(new CompoundTag(),f.world.registryAccess());
                            ExcursionTravel.unload(f.world);
                            f.world.getDataStorage().set(ExcursionTravelData.NAME,ExcursionTravelData.load(saved,f.world.registryAccess()));
                            h.assertTrue(ExcursionTravel.returning(f.world) && horseId.equals(ExcursionTravel.horse(f.world).getUUID())
                                    && teacherId.equals(ExcursionTravel.teacher(f.world).getUUID()),
                                    "Restart restores only the return obligation for the same identities");
                            var villager = f.player("G01VillageBack");
                            villager.moveTo(Vec3.atBottomCenterOf(f.home).add(0,0,-2));
                            if (separated) {
                                // Recreate the field witness after a visible timeout: ordinary home AI
                                // already returned the teacher while the horse stayed on the route.
                                f.teacher.moveTo(Vec3.atBottomCenterOf(f.home));
                                f.teacher.setOnGround(true);
                                oldT=f.teacher.position();
                            }
                            rejoined = true;
                        } else {
                            if (!separated && f.horse.leaderId()==f.teacher.getId()
                                    && f.teacher.getZ()<to.getZ()-8 && f.teacher.getZ()>f.gate.getZ()+6) {
                                double lead = f.horse.getZ()-f.teacher.getZ();
                                h.assertTrue(lead >= -.5,"On the straight return the horse cannot lead the teacher down the road: "+lead);
                                if(lead>=1.4) followed++;
                            }
                            if (separated) h.assertTrue(f.teacher.insideHome(f.teacher.position()),
                                    "The teacher already home is never sent back out to the horse's historical position");
                            if (ExcursionTravel.busy(f.world)) return;
                            if (!separated) h.assertTrue(followed>=10,"The tethered horse actually followed behind on a sustained section of the return");
                            var area=new net.minecraft.world.phys.AABB(Vec3.atCenterOf(f.gate),Vec3.atCenterOf(to)).inflate(10);
                            h.assertTrue(f.world.getEntitiesOfClass(LeashFenceKnotEntity.class,area).isEmpty()
                                            && f.world.getEntitiesOfClass(ItemEntity.class,area,i->i.getItem().is(Items.LEAD)).isEmpty(),
                                    "The entire trip creates neither a vanilla knot nor a dropped lead");
                            h.assertTrue(f.world.getEntity(teacherId)==f.teacher && f.world.getEntity(horseId)==f.horse
                                    && f.teacher.insideHome(f.teacher.position()) && f.horse.leaderId()<0 && !f.horse.isLeashed(),
                                    "The restored service walks the same actors back to the original home and pasture");
                            h.assertValueEqual(ExcursionTravel.returnTicketCount(f.world),0,"All explicit lease centres are released");
                            f.close(); h.succeed();
                        }
                    } catch (RuntimeException | Error failure) { f.close(); throw failure; }
                }
            };
            h.onEachTick(trip::tick);
            h.runAfterDelay(3150, () -> {
                if (f.closed) return;
                String state="teacher="+f.teacher.position()+", horse="+f.horse.position()+", picked="+trip.picked
                        +", returning="+trip.returning+", alone="+trip.alone+", observer="+trip.rejoined;
                f.close(); h.assertTrue(false,"The real return did not finish: "+state);
            });
        } catch (RuntimeException | Error failure) { f.close(); throw failure; }
    }

    @GameTest(template="empty",batch="excursionHoofFootprint")
    public static void integerCentredHorseNodesUseTheWholeHoofprintAndRequireRealSupport(GameTestHelper h) {
        var world=h.getLevel();
        var horse=ModContent.CARAVAGGIO.get().create(world);
        var centre=h.absolutePos(new BlockPos(7,2,7));
        // Path#getEntityPosAtNode for this wide horse ends at exactly (centre.x, centre.z).
        var start=new net.minecraft.world.level.pathfinder.Node(centre.getX()-2,centre.getY(),centre.getZ()-1);
        var end=new net.minecraft.world.level.pathfinder.Node(centre.getX()-1,centre.getY(),centre.getZ()-1);
        start.type=end.type=net.minecraft.world.level.pathfinder.PathType.WALKABLE;
        var path=new net.minecraft.world.level.pathfinder.Path(List.of(start,end),end.asBlockPos(),true);
        h.assertValueEqual(path.getEntityPosAtNode(horse,1),new Vec3(centre.getX(),centre.getY(),centre.getZ()),"Vanilla wide path has its real integer-centred hoofprint");
        for (int x=-2;x<=0;x++) for (int z=-1;z<=0;z++) {
            world.setBlock(centre.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            world.setBlock(centre.offset(x,0,z),Blocks.AIR.defaultBlockState(),2);
            world.setBlock(centre.offset(x,1,z),Blocks.AIR.defaultBlockState(),2);
        }
        world.setBlock(centre.below(),Blocks.AIR.defaultBlockState(),2);
        h.assertTrue(ExcursionFeet.safePath(horse,path),"One air column does not erase the broad horse's three real supporting columns");
        world.setBlock(centre.offset(-1,0,-1),Blocks.STONE.defaultBlockState(),2);
        h.assertFalse(ExcursionFeet.safePath(horse,path),"A flank collision is still a true obstruction");
        world.setBlock(centre.offset(-1,0,-1),Blocks.AIR.defaultBlockState(),2);
        world.setBlock(centre.below(),Blocks.WATER.defaultBlockState(),2);
        h.assertFalse(ExcursionFeet.safePath(horse,path),"A flooded hoofprint is not accepted as dry footing");
        for (int x=-1;x<=0;x++) for (int z=-1;z<=0;z++) world.setBlock(centre.offset(x,-1,z),Blocks.AIR.defaultBlockState(),2);
        h.assertFalse(ExcursionFeet.safePath(horse,path),"An unsupported full hoofprint cannot bridge a void");
        h.succeed();
    }

    @GameTest(template="graduation_road",batch="excursionVillageEdges",skyAccess=true)
    public static void actualRaisedGateAndWideGrassEdgeReleaseOnlyTheVillageReturnLeg(GameTestHelper h) {
        try(var f=new ExcursionTestVillage(h)) {
            f.install();
            var pasture=ExcursionTravelData.existing(f.world).pasture;
            f.world.setBlock(f.gate,Blocks.DIRT_PATH.defaultBlockState(),2);
            f.teacher.moveTo(Vec3.atBottomCenterOf(f.gate).add(0,15.0/16,0));
            f.teacher.setOnGround(true);
            f.horse.moveTo(Vec3.atBottomCenterOf(pasture).add(.581,0,1.031));
            f.horse.setOnGround(true);
            h.assertFalse(ExcursionFeet.near(f.teacher,f.gate) || ExcursionFeet.near(f.horse,pasture),
                    "The original observed coordinates do not qualify as exact tree marks");
            h.assertTrue(ExcursionTravel.atVillageReturnMark(f.teacher,f.gate,false)
                            && ExcursionTravel.atVillageReturnMark(f.horse,pasture,true),
                    "A teacher safely on an actual 15/16 step and a living horse standing 1.183 blocks away on grass can hand off");
            f.world.setBlock(ExcursionFeet.feet(f.horse).below(),Blocks.FARMLAND.defaultBlockState(),2);
            h.assertFalse(ExcursionTravel.atVillageReturnMark(f.horse,pasture,true),"Adjacent farmland is not the grazing endpoint");
            f.teacher.moveTo(f.teacher.position().add(4,0,0));
            h.assertFalse(ExcursionTravel.atVillageReturnMark(f.teacher,f.gate,false),"Return still needs real local proximity");
        }
        h.succeed();
    }

    @GameTest(template="graduation_road",batch="excursionPastureHandoff",skyAccess=true,timeoutTicks=400)
    public static void finalReturnWalkCannotReleaseTheHorseOnAdjacentFarmland(GameTestHelper h) {
        var f=new ExcursionTestVillage(h);
        try {
            f.install();
            f.player("G01PastureEdge");
            UUID session=UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(f.world,session,f.teacher,f.horse),"The actual pair begins the pasture handoff");
            ExcursionTravel.beginReturn(f.world,session);
            var d=ExcursionTravelData.existing(f.world);
            // Resume a durable final leg: the teacher has already returned to the village.
            d.horseHome=false; d.teacherStep=-1; d.horseStep=0;
            BlockPos adjacent=d.pasture.east();
            f.world.setBlock(adjacent.below(),Blocks.FARMLAND.defaultBlockState(),2);
            f.horse.moveTo(Vec3.atBottomCenterOf(adjacent).add(0,-1.0/16,0));
            f.horse.setOnGround(true);
            h.assertTrue(ExcursionFeet.near(f.horse,d.pasture) && !ExcursionTravel.atVillageReturnMark(f.horse,d.pasture,true),
                    "The native close-enough distance permits this farmland cell but the actual pasture check rejects it");
            h.onEachTick(()-> {
                if(f.closed)return;
                try {
                    if(!d.horseHome) return;
                    h.assertTrue(ExcursionTravel.atVillageReturnMark(f.horse,d.pasture,true)
                                    && f.world.getBlockState(ExcursionFeet.feet(f.horse).below()).is(Blocks.GRASS_BLOCK),
                            "The real final return leg moves the horse onto grass before the receipt is written");
                    f.close();h.succeed();
                } catch(RuntimeException|Error failure){f.close();throw failure;}
            });
            h.runAfterDelay(370,()->{if(!f.closed){f.close();h.assertTrue(false,"A reachable dry pasture neighbour never completed the handoff");}});
        } catch(RuntimeException|Error failure){f.close();throw failure;}
    }

    @GameTest(template="graduation_road",batch="excursionPastureReceipt",skyAccess=true)
    public static void pickupAbortAndStoredFinalCursorsBothRequireAnOriginalHorseStandingOnGrass(GameTestHelper h) {
        try (var f = new ExcursionTestVillage(h)) {
            f.install();
            f.player("G01IncompletePasture");
            UUID id = UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(f.world,id,f.teacher,f.horse),"The original pair starts before pickup");
            var data = ExcursionTravelData.existing(f.world);
            var grass = Vec3.atBottomCenterOf(data.pasture);
            BlockPos farmland = data.pasture.east();
            f.world.setBlock(farmland.below(),Blocks.FARMLAND.defaultBlockState(),2);
            f.horse.moveTo(Vec3.atBottomCenterOf(farmland).add(0,-1.0/16,0));
            f.horse.setOnGround(true);
            ExcursionTravel.beginReturn(f.world,id);
            h.assertFalse(data.horseHome,"An abort before pickup cannot hand off the horse from adjacent farmland");

            // Model the exact recorded step up: the centre is just over the grass boundary,
            // but the previous farmland surface still supports the feet 1/16 lower.
            f.horse.moveTo(grass.add(.418997,-1.0/16,.229819));
            f.horse.setOnGround(true);
            h.assertTrue(f.world.getBlockState(ExcursionFeet.feet(f.horse).below()).is(Blocks.GRASS_BLOCK),
                    "The column below the horse already projects onto the pasture grass");
            h.assertFalse(ExcursionTravel.atVillageReturnMark(f.horse,data.pasture,true),
                    "A projected grass column cannot certify a horse still below its surface");

            // A saved actor cursor can be exhausted before the other actor is ready to deliver.
            data.teacherStep = data.horseStep = -1;
            var post = new net.neoforged.neoforge.event.tick.ServerTickEvent.Post(()->true,f.world.getServer());
            ExcursionTravel.clock(post);
            h.assertTrue(!data.horseHome && data.horseStep == 0,
                    "The original horse must resume its final pasture leg despite exhausted cursors");

            f.horse.moveTo(grass);
            f.horse.setOnGround(true);
            f.horse.setDeltaMovement(.12,0,0);
            for (int i=0; i<3; i++) ExcursionTravel.clock(post);
            h.assertTrue(!data.horseHome && f.horse.getDeltaMovement().horizontalDistanceSqr() < 1.0e-8,
                    "Braking works immediately, while checking three times in one entity tick cannot certify a landing");
        }
        h.succeed();
    }

    @GameTest(template="graduation_road",batch="excursionDiagonalRegroup",skyAccess=true,timeoutTicks=80)
    public static void anArrivedDiagonalHorseOneBlockHigherReleasesTheWaitingTeacher(GameTestHelper h) {
        var f=new ExcursionTestVillage(h);
        try {
            f.install();
            var goal=f.gate.offset(3,1,-2);
            for(int x=-1;x<=1;x++) for(int z=-1;z<=1;z++)
                f.world.setBlock(goal.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            f.horse.moveTo(Vec3.atBottomCenterOf(goal).add(.3,0,-.35));
            f.horse.setOnGround(true);
            f.teacher.setNoAi(true);
            double gap=f.teacher.distanceToSqr(f.horse);
            h.assertTrue(gap>3.5*3.5 && gap<5.5*5.5,"Recreate the native diagonal+raised catch-up tolerance");
            var walker=new ExcursionWalker();
            h.onEachTick(()->{
                if(f.closed) return;
                try {
                    var state=walker.move(f.horse,goal,null);
                    if(state!=ExcursionTravel.Motion.ARRIVED) {
                        h.assertFalse(ExcursionTravel.regrouped(f.teacher,f.horse,state),"The leader still waits before a real settled arrival");
                        return;
                    }
                    h.assertTrue(ExcursionTravel.regrouped(f.teacher,f.horse,state),"A real settled diagonal catch-up releases the teacher at this safe gap");
                    f.horse.moveTo(Vec3.atBottomCenterOf(goal.east(4)));
                    f.horse.setOnGround(true);
                    h.assertFalse(ExcursionTravel.regrouped(f.teacher,f.horse,state),"A stale arrival cannot release her once the horse is too far away");
                    f.close(); h.succeed();
                } catch(RuntimeException|Error failed){f.close();throw failed;}
            });
            h.runAfterDelay(60,()->{if(!f.closed){f.close();h.assertTrue(false,"The real horse never settled on its raised mark");}});
        } catch(RuntimeException|Error failed){f.close();throw failed;}
    }

    @GameTest(template = "graduation_road", batch = "excursionHorseWidth", skyAccess = true, timeoutTicks = 1100)
    public static void aOneBlockDoorCannotCarryThePairThroughToTheField(GameTestHelper h) {
        var f = new ExcursionTestVillage(h);
        try {
            f.install();
            var doorway = f.gate.south(6);
            for (int x=-3;x<=3;x++) for(int z=0;z<=6;z++) {
                if (Math.abs(x)!=3 && z!=0 && z!=6 || z==0 && x==0) continue;
                for (int y=0;y<4;y++) f.world.setBlock(doorway.offset(x,y,z),Blocks.STONE.defaultBlockState(),2);
            }
            h.assertTrue(ExcursionFeet.safe(f.teacher,doorway) && !ExcursionFeet.safe(f.horse,doorway),
                    "The real one-block doorway fits the teacher's box and obstructs the horse's flanks");
            var session=UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(f.world,session,f.teacher,f.horse),"Valid loaded pair begins the width control");
            boolean[] picked={false};
            h.onEachTick(()-> {
                if(f.closed) return;
                try {
                    if(!picked[0]) {
                        picked[0]=ExcursionTravel.pickup(f.world,session)==ExcursionTravel.Motion.ARRIVED;
                        return;
                    }
                    var state=ExcursionTravel.walk(f.world,session,doorway.south(3),doorway.south(2));
                    h.assertTrue(state!=ExcursionTravel.Motion.ARRIVED && f.teacher.getZ()<doorway.getZ()+1,
                            "An individually reachable teacher endpoint cannot carry the group through a horse-width obstruction");
                    if(state==ExcursionTravel.Motion.BLOCKED) { f.close(); h.succeed(); }
                } catch(RuntimeException|Error failure){ f.close(); throw failure; }
            });
            h.runAfterDelay(1070,()->{ if(!f.closed){f.close();h.assertTrue(false,"The sealed narrow path must reach a bounded blocked outcome");}});
        } catch(RuntimeException|Error failure){ f.close(); throw failure; }
    }

    @GameTest(template = "empty", batch = "excursionUnexploredTicket", timeoutTicks = 5000)
    public static void missingUnexploredRegionCannotAcquireAReturnTicket(GameTestHelper h) {
        var world = h.getLevel();
        var distant = h.absolutePos(BlockPos.ZERO).offset(1_000_000,0,-1_000_000);
        var at = new ChunkPos(distant);
        var leases = new ExcursionReturnTickets(UUID.randomUUID());
        h.assertTrue(world.getChunkSource().getChunkNow(at.x,at.z)==null,"Unexplored control chunk is absent");
        var previous = GlobalPos.of(world.dimension(),h.absolutePos(new BlockPos(3,1,3)));
        var centre = new ChunkPos(previous.pos());
        TicketType<UUID> setup = TicketType.create("jr_return_known_foot",UUID::compareTo);
        UUID owner = UUID.randomUUID();
        world.getChunkSource().addRegionTicket(setup,centre,3,owner,false);
        long[] acquired = {-1};
        boolean[] closed = {false};
        Runnable cleanup=()->{
            closed[0]=true;
            leases.close(world);
            world.getChunkSource().removeRegionTicket(setup,centre,3,owner,false);
        };
        h.onEachTick(()->{
            if(closed[0])return;
            try{
                if(acquired[0]<0){
                    leases.refresh(world,previous,null,List.of());
                    if(leases.count()==1) acquired[0]=h.getTick();
                    h.assertTrue(h.getTick()<4800,"A legitimately generated 7x7 halo must support the previous foot");
                    return;
                }
                leases.refresh(world,GlobalPos.of(world.dimension(),distant),null,List.of());
                if(h.getTick()-acquired[0]<60)return;
                h.assertValueEqual(leases.count(),1,"Negative full-halo proof retains the previous foot lease without adding the missing centre");
                h.assertTrue(world.getChunkSource().getChunkNow(at.x,at.z)==null,"Read-only async proof did not generate a remote chunk");
                cleanup.run();h.succeed();
            }catch(RuntimeException|Error failure){cleanup.run();throw failure;}
        });
    }

    @GameTest(template="graduation_road", batch="excursionUnseenRecovery", skyAccess=true, timeoutTicks=90)
    public static void visibleTimeoutYieldsAndOnlyAnUnobservedSafeRecoveryMovesTheOriginals(GameTestHelper h) {
        var f=new ExcursionTestVillage(h);
        try {
            f.install();
            var witness=f.player("G01CanSeeBoth");
            UUID id=UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(f.world,id,f.teacher,f.horse),"The actual pair owns the obligation");
            BlockPos distant=f.gate.south(23);
            f.teacher.moveTo(Vec3.atBottomCenterOf(distant));
            f.horse.moveTo(Vec3.atBottomCenterOf(distant.north(3)));
            f.teacher.setOnGround(true); f.horse.setOnGround(true);
            ExcursionTravel.beginReturn(f.world,id);
            var d=ExcursionTravelData.existing(f.world);
            d.returnTicks=11_999; // Durable near-timeout state, independent of /time or daytime.
            witness.moveTo(Vec3.atBottomCenterOf(f.home));
            var phase=new int[1];
            Vec3[] expected = new Vec3[2];
            h.onEachTick(()->{
                if(f.closed)return;
                try {
                    if(phase[0]==0 && d.rest>0) {
                        h.assertTrue(ExcursionTravel.returning(f.world) && !f.teacher.underExcursionControl()
                                        && ExcursionTravel.returnTicketCount(f.world)==0 && f.teacher.getZ()>f.gate.getZ()+19
                                        && f.horse.getZ()>f.gate.getZ()+16,
                                "With a witness the timed-out pair stays in the field, yields movement and has zero tickets");
                        witness.moveTo(Vec3.atBottomCenterOf(f.home.east(2000)));
                        phase[0]=1;
                    } else if(phase[0]==1 && f.teacher.onGround() && f.horse.onGround()) {
                        expected[0]=ExcursionTravel.unseenDestination(f.world,f.teacher,f.home,true);
                        expected[1]=ExcursionTravel.unseenDestination(f.world,f.horse,d.pasture,false);
                        if (expected[0]==null || expected[1]==null) return;
                        // The visible attempt may have interrupted a step. Present the second
                        // near-timeout receipt only after BOTH real sources and endpoints are safe.
                        d.rest=0; d.returnTicks=11_999;
                        ExcursionTravel.clock(new net.neoforged.neoforge.event.tick.ServerTickEvent.Post(()->true,f.world.getServer()));
                        phase[0]=2;
                    } else if(phase[0]==2 && !ExcursionTravel.busy(f.world)) {
                        h.assertTrue(f.world.getEntity(f.teacher.getUUID())==f.teacher && f.world.getEntity(f.horse.getUUID())==f.horse,
                                "The exact existing objects, including UUIDs, survive fallback");
                        h.assertTrue(f.teacher.insideHome(f.teacher.position()) && f.teacher.position().distanceToSqr(expected[0])<.25
                                        && f.horse.position().distanceToSqr(expected[1])<.25 && f.horse.position().distanceToSqr(Vec3.atBottomCenterOf(d.pasture))<64
                                        && f.world.getBlockState(ExcursionFeet.feet(f.horse).below()).is(Blocks.GRASS_BLOCK)
                                        && f.horse.leaderId()<0 && ExcursionTravel.returnTicketCount(f.world)==0,
                                "Both exact prevalidated endpoints are reached without a rope or tickets: actual="
                                        +f.teacher.position()+"/"+f.horse.position()+", expected="+expected[0]+"/"+expected[1]+", pasture="+d.pasture);
                        f.close(); h.succeed();
                    }
                } catch(RuntimeException|Error failed){ f.close(); throw failed; }
            });
            h.runAfterDelay(80,()->{
                if (f.closed) return;
                String why = "phase="+phase[0]+", rest="+d.rest+", elapsed="+d.returnTicks+", horseHome="+d.horseHome
                        +", players="+f.world.players().stream().map(p -> p.getGameProfile().getName()+"@"+p.blockPosition()).toList()
                        +", T="+f.teacher.position()+"/"+f.teacher.onGround()+"/"+ExcursionFeet.safe(f.teacher,ExcursionFeet.feet(f.teacher))
                        +", H="+f.horse.position()+"/"+f.horse.onGround()+"/"+ExcursionFeet.safe(f.horse,ExcursionFeet.feet(f.horse))
                        +", homeRunning="+f.world.isPositionEntityTicking(f.home)+", pastureRunning="+f.world.isPositionEntityTicking(d.pasture)
                        +", anchor="+f.teacher.getTutorAnchor()+", radius="+f.teacher.insideHome(Vec3.atBottomCenterOf(f.home))
                        +", view="+f.world.getServer().getPlayerList().getViewDistance()+", TS="+ExcursionTravel.unseenDestination(f.world,f.teacher,f.home,true)
                        +", HS="+ExcursionTravel.unseenDestination(f.world,f.horse,d.pasture,false)+", tNoColl="+f.world.noCollision(f.teacher,f.teacher.getBoundingBox())
                        +", hNoColl="+f.world.noCollision(f.horse,f.horse.getBoundingBox())+", pasture="+d.pasture;
                f.close();h.assertTrue(false,"Unseen recovery did not complete: "+why);
            });
        } catch(RuntimeException|Error failed){ f.close(); throw failed; }
    }

    private ExcursionTravelGameTests() {}
}
