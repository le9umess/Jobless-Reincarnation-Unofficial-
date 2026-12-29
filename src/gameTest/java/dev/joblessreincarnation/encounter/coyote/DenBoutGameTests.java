package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.encounter.StoneTreantSpawns;
import dev.joblessreincarnation.magic.AirBurstSpell;
import dev.joblessreincarnation.magic.DenControlGameTests;
import dev.joblessreincarnation.magic.ManaData;
import dev.joblessreincarnation.magic.WaterBolt;
import dev.joblessreincarnation.music.MusicRegion;
import dev.joblessreincarnation.music.MusicRegions;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.reward.DenGround;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** A physical substitute for the six generated pads only. All guards belong to the live DenBout. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DenBoutGameTests {
    private static final String BATCH = "denBout01";
    private static final String GROUPS = "jobless_pax_coyotes";
    private static final SavedData.Factory<CoyoteGroups> FACTORY =
            new SavedData.Factory<>(CoyoteGroups::new, CoyoteGroups::load);

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static final class Floor implements DenBout.Arena, AutoCloseable {
        final GameTestHelper h;
        final ServerLevel level;
        final BlockPos centre;
        final AABB bounds;
        final List<BlockPos> blocks = new ArrayList<>();
        final List<ServerPlayer> fighters = new ArrayList<>();
        final List<Entity> extras = new ArrayList<>();
        final Set<BlockPos> cold = new HashSet<>();
        final List<BlockPos> pads;
        final CoyoteGroups wild = new CoyoteGroups();
        final long gameTime;
        ServerPlayer outsider;
        DenRound round;
        DenBout bout;
        long now;
        int blocked, skipped;
        boolean isolated, closed;

        Floor(GameTestHelper h) {
            this.h = h;
            level = h.getLevel();
            gameTime = level.getGameTime();
            var chunk = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
            centre = new BlockPos(chunk.getMinBlockX() + 7, level.getMaxBuildHeight() - 24, chunk.getMinBlockZ() + 7);
            bounds = new AABB(centre).inflate(6, 10, 6);
            var seats = new ArrayList<BlockPos>();
            for (int x : new int[]{-3, 0, 3}) for (int z : new int[]{-3, 3}) seats.add(centre.offset(x, 0, z));
            pads = List.copyOf(seats);
        }

        void install(StoneTreantParty party, int count) throws Exception {
            check(level.getDifficulty() == Difficulty.NORMAL && level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT),
                    "Require normal difficulty with loot enabled");
            check(level.isPositionEntityTicking(centre) && NpcLoadedChunks.ready(level,
                    AABB.ofSize(centre.getBottomCenter(), 12, 20, 12)), "Cold test floor");
            check(indexed().isEmpty(), "Unrelated coyotes on test floor");
            cleanDrops();
            isolated = true;
            for (int dx = -6; dx <= 6; dx++) for (int dz = -6; dz <= 6; dz++) stone(centre.offset(dx, -1, dz));
            for (int i = 0; i < count; i++)
                fighters.add(party.add(centre.offset((i - 1) * 2, 0, 0).getBottomCenter()));
            outsider = party.add(centre.offset(4, 0, 0).getBottomCenter());
            check(StoneTreantSpawns.traveler(outsider) && fighters.stream().allMatch(StoneTreantSpawns::traveler),
                    "All players must enter the real server index as eligible travellers");
        }

        void stone(BlockPos at) {
            check(level.getBlockState(at).isAir() && level.getBlockEntity(at) == null, "Occupied fixture " + at);
            check(level.setBlock(at, Blocks.STONE.defaultBlockState(), 2), "Could not place " + at);
            blocks.add(at);
        }

        @Override public BlockPos centre() { return centre; }

        @Override public boolean authentic() {
            return DemonWorlds.identity(level).isPresent() && level.isPositionEntityTicking(centre)
                    && level.getBlockState(centre.below()).is(Blocks.STONE);
        }

        @Override public boolean permits(BlockPos feet) {
            if (cold.contains(feet) || !DenReach.inside(centre, feet.getBottomCenter())) return false;
            return level.getChunkSource().getChunkNow(feet.getX() >> 4, feet.getZ() >> 4) != null
                    && level.isPositionEntityTicking(feet) && NpcLoadedChunks.ready(level, new AABB(feet));
        }

        @Override public @Nullable BlockPos pad(int slot, PaxCoyoteEntity actor) {
            if (slot < 0 || slot >= pads.size()) return null;
            var at = pads.get(slot);
            if (!permits(at)) { skipped++; return null; }
            var box = actor.getDimensions(actor.getPose()).makeBoundingBox(at.getBottomCenter());
            if (!level.getBlockState(at.below()).is(Blocks.STONE) || !NpcLoadedChunks.ready(level, box)
                    || !level.noCollision(actor, box) || level.containsAnyLiquid(box)
                    || !level.getEntities(actor, box, other -> other instanceof LivingEntity
                            && other.isAlive() && !other.isSpectator()).isEmpty()) {
                blocked++;
                return null;
            }
            return at;
        }

        List<PaxCoyoteEntity> indexed() { return level.getEntitiesOfClass(PaxCoyoteEntity.class, bounds); }

        void cleanDrops() {
            check(level.getEntitiesOfClass(ItemEntity.class, bounds).isEmpty()
                    && level.getEntitiesOfClass(ExperienceOrb.class, bounds).isEmpty(), "Unexpected material or XP");
        }

        void open() {
            // No global clock mutation. The test server can be younger than the group gathering period.
            long start = Math.max(0L, gameTime - 200);
            round = new DenRound(fighters.getFirst().getUUID(), start, true);
            for (var p : fighters) check(round.confirm(p.getUUID(), start, DenRound.PlayerState.INSIDE), "Enrollment");
            bout = new DenBout(level, this, round);
            now = round.deadline();
            bout.step(now);
        }

        List<PaxCoyoteEntity> lock() {
            open();
            int expected = fighters.size() + 3;
            var guards = List.copyOf(bout.wolves());
            check(round.phase() == DenRound.Phase.FIGHTING && guards.size() == expected
                    && round.wolfCount() == expected && indexed().size() == expected, "Wrong physical roster " + expected);
            var ids = guards.stream().map(Entity::getUUID).toList();
            check(round.wolves().equals(ids) && bout.group().members().equals(ids), "Roster identities diverged");
            check(round.participants().equals(fighters.stream().map(Entity::getUUID).toList())
                    && !round.confirm(outsider.getUUID(), now, DenRound.PlayerState.INSIDE)
                    && !bout.participant(outsider), "Late join or spectator drift");
            var used = new HashSet<BlockPos>();
            for (var wolf : guards) {
                check(wolf.watch() == bout && wolf.isAlive() && level.getEntity(wolf.getUUID()) == wolf
                        && pads.contains(wolf.blockPosition()) && used.add(wolf.blockPosition()), "Guard placement " + wolf);
                var tag = new CompoundTag();
                check(!wolf.shouldBeSaved() && !wolf.saveAsPassenger(tag) && !tag.contains("JrPaxPack"),
                        "Guard escaped the transient roster");
            }
            check(guards.getFirst().isAlpha() && guards.stream().filter(PaxCoyoteEntity::isAlpha).count() == 1,
                    "Expected exactly one live founder");
            return guards;
        }

        void reject(ServerPlayer p, PaxCoyoteEntity wolf) {
            check(!bout.participant(p), "Expected denied traveller");
            DenControlGameTests.verifyDenied(h, p, wolf);
            float hp = wolf.getHealth();
            check(!wolf.hurt(level.damageSources().playerAttack(p), 3) && wolf.getHealth() == hp,
                    "Denied fighter dealt damage");
        }

        void kill(PaxCoyoteEntity wolf, DamageSource source) {
            check(wolf.isAlive() && wolf.hurt(source, 1000) && wolf.isDeadOrDying(), "No confirmed guard death");
            check(!round.liveWolf(wolf.getUUID()), "Confirmed guard remained live in the encounter");
            cleanDrops();
        }

        @Override public void close() {
            try {
                closed = true;
                if (bout != null) {
                    var guards = bout.wolves();
                    bout.close();
                    for (var wolf : guards) check(level.getEntity(wolf.getUUID()) != wolf, "Live guard after close");
                }
            } finally {
                for (var extra : extras) if (!extra.isRemoved()) extra.discard();
                if (isolated) {
                    indexed().forEach(Entity::discard);
                    level.getEntitiesOfClass(ItemEntity.class, bounds).forEach(Entity::discard);
                    level.getEntitiesOfClass(ExperienceOrb.class, bounds).forEach(Entity::discard);
                }
                for (var at : blocks.reversed()) if (level.getBlockState(at).is(Blocks.STONE))
                    level.setBlock(at, Blocks.AIR.defaultBlockState(), 2);
            }
        }
    }

    private static void exercise(GameTestHelper h, int players, Consumer<Floor> test) throws Exception {
        var level = h.getLevel();
        try (var party = new StoneTreantParty(h)) {
            var floor = new Floor(h);
            try {
                floor.install(party, players);
                DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                    var store = level.getDataStorage();
                    var old = store.get(FACTORY, GROUPS);
                    store.set(GROUPS, floor.wild);
                    try {
                        test.accept(floor);
                        check(level.getGameTime() == floor.gameTime, "Test escaped its original server tick");
                    } finally {
                        try { floor.close(); }
                        finally { store.set(GROUPS, old); }
                    }
                });
            } finally {
                if (!floor.closed) floor.close();
            }
        }
        h.succeed();
    }

    private enum MusicCase { WIN, EXIT, COLD, UNLOAD }

    @GameTest(template = "empty", batch = "denMusic", timeoutTicks = 360)
    public static void registeredGuardsSwitchOnlyTheirFightersUntilDeathOrVictory(GameTestHelper h) {
        musicExercise(h, MusicCase.WIN);
    }

    @GameTest(template = "empty", batch = "denMusic", timeoutTicks = 360)
    public static void switchingModeDimensionOrDisconnectingEndsDenMusicImmediately(GameTestHelper h) {
        musicExercise(h, MusicCase.EXIT);
    }

    @GameTest(template = "empty", batch = "denMusic", timeoutTicks = 360)
    public static void aMissingLastGuardCannotStartBattleMusic(GameTestHelper h) {
        musicExercise(h, MusicCase.COLD);
    }

    @GameTest(template = "empty", batch = "denMusic", timeoutTicks = 360)
    public static void unloadingTheDenClearsTheSameOnlineOwners(GameTestHelper h) {
        musicExercise(h, MusicCase.UNLOAD);
    }

    private static void musicExercise(GameTestHelper h, MusicCase scenario) {
        // Only the gathering timestamps are backdated. Never advance or rewind the server clock.
        h.runAfterDelay(Math.max(1L, 205 - h.getLevel().getGameTime()), () -> {
            try {
                exercise(h, 3, f -> {
                    try {
                        musicRound(f, scenario);
                    } catch (ReflectiveOperationException error) {
                        throw new AssertionError(error);
                    }
                });
            } catch (Exception error) {
                throw new IllegalStateException("Den music fixture failed", error);
            }
        });
    }

    private static Field denField(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void music(ServerPlayer p, boolean expected, String phase) {
        var hint = p.getExistingDataOrNull(ModAttachments.MUSIC_REGION);
        check(hint != null && DenBattles.fighting(p) == expected && MusicRegion.battle(hint) == expected,
                "Wrong private music at " + phase + ": " + hint);
    }

    @SuppressWarnings("unchecked")
    private static void musicRound(Floor f, MusicCase scenario) throws ReflectiveOperationException {
        var worldType = Class.forName(DenBattles.class.getName() + "$World");
        var fightType = Class.forName(DenBattles.class.getName() + "$Fight");
        var ctor = worldType.getDeclaredConstructor();
        ctor.setAccessible(true);
        var local = ctor.newInstance();
        var active = (Map<ServerLevel,Object>) denField(DenBattles.class, "WORLDS").get(null);
        var members = (Map<UUID,Object>) denField(worldType, "players").get(local);
        var enter = DenBattles.class.getDeclaredMethod("enrollOrPreview", ServerPlayer.class, DenGround.class,
                worldType, fightType, long.class);
        var progress = DenBattles.class.getDeclaredMethod("progress", ServerLevel.class, worldType, fightType, long.class);
        enter.setAccessible(true);
        progress.setAccessible(true);
        var a = f.fighters.get(0);
        var b = f.fighters.get(1);
        var c = f.fighters.get(2);
        var den = new DenGround(DemonWorlds.identity(f.level).orElseThrow(), f.centre, f.centre.below(),
                f.centre.east(), f.pads);
        check(!den.authentic(f.level), "This synthetic pad must never reach a reward ledger");
        long deadline = f.gameTime - 1;
        long enrolled = deadline - 200;
        check(enrolled >= 4 && active.putIfAbsent(f.level, local) == null, "Require an isolated, idle den world");
        try {
            f.fighters.forEach(MusicRegions::opened);
            MusicRegions.opened(f.outsider);
            enter.invoke(null, a, den, local, null, enrolled - 4);
            check(members.isEmpty(), "First click is only a preview");
            music(a, false, "preview");
            enter.invoke(null, a, den, local, null, enrolled);
            var fight = members.get(a.getUUID());
            check(fight != null, "No confirmed round");
            enter.invoke(null, b, den, local, fight, enrolled);
            enter.invoke(null, c, den, local, fight, enrolled);
            f.round = (DenRound) denField(fightType, "round").get(fight);
            check(f.round.deadline() == deadline && members.size() == 3 && !members.containsKey(f.outsider.getUUID()),
                    "Only the three acceptances register");
            f.fighters.forEach(p -> music(p, false, "gathering"));
            music(f.outsider, false, "invited bystander");
            // As in the regular floor tests, substitute only the six pads. No guard or
            // phase is injected. The live director must start and retire the physical pack.
            f.bout = (DenBout) denField(fightType, "bout").get(fight);
            denField(DenBout.class, "arena").set(f.bout, f);
            if (scenario == MusicCase.COLD) f.cold.add(f.pads.getLast());
            progress.invoke(null, f.level, local, fight, deadline);
            music(f.outsider, false, "unregistered bystander");
            if (scenario == MusicCase.COLD) {
                check(f.round.phase() == DenRound.Phase.FAILED && f.indexed().isEmpty(), "Reject incomplete pack");
            } else {
                check(f.round.phase() == DenRound.Phase.FIGHTING && f.indexed().size() == 6, "Require six live guards");
                f.fighters.forEach(p -> music(p, true, "first fighting tick"));
                if (scenario == MusicCase.WIN) {
                    var pack = f.bout.wolves();
                    f.kill(pack.getFirst(), f.level.damageSources().playerAttack(a));
                    a.setHealth(0);
                    DenBattles.died(new LivingDeathEvent(a, f.level.damageSources().generic()));
                    music(a, false, "fallen contributor");
                    music(b, true, "surviving teammate");
                    a.setHealth(20);
                    MusicRegions.respawn(new PlayerEvent.PlayerRespawnEvent(a, false));
                    music(a, false, "respawn in the original round");
                    for (var guard : pack) if (guard.isAlive()) f.kill(guard, f.level.damageSources().drown());
                    DenBattles.tick(new LevelTickEvent.Post(() -> true, f.level));
                    check(f.round.phase() == DenRound.Phase.WON && f.round.winners().equals(List.of(a.getUUID())),
                            "Death preserves the earned credit only");
                } else if (scenario == MusicCase.EXIT) {
                    DenBattles.mode(new PlayerEvent.PlayerChangeGameModeEvent(a, GameType.SURVIVAL, GameType.SPECTATOR));
                    music(a, false, "spectator transition");
                    music(b, true, "second player still fighting");
                    DenBattles.dimension(new PlayerEvent.PlayerChangedDimensionEvent(b, Level.OVERWORLD, Level.NETHER));
                    music(b, false, "dimension transition");
                    music(c, true, "third player still fighting");
                    DenBattles.logout(new PlayerEvent.PlayerLoggedOutEvent(c));
                    music(c, false, "logout callback");
                    DenBattles.tick(new LevelTickEvent.Post(() -> true, f.level));
                    check(f.round.phase() == DenRound.Phase.FAILED, "Last survivor left");
                } else {
                    DenBattles.unload(new LevelEvent.Unload(f.level));
                    check(!active.containsKey(f.level), "Unloaded world was retained");
                }
            }
            f.fighters.forEach(p -> music(p, false, "after " + scenario));
            music(f.outsider, false, "observer after " + scenario);
            check(f.indexed().isEmpty(), "No residual pack");
        } finally {
            active.remove(f.level, local);
        }
    }

    private static void won(Floor f, List<PaxCoyoteEntity> guards, ServerPlayer... credited) {
        f.bout.step(++f.now);
        check(f.round.phase() == DenRound.Phase.WON, "No victory: " + f.round.phase() + "/" + f.round.failure());
        check(f.round.winners().equals(java.util.Arrays.stream(credited).map(Entity::getUUID).toList()),
                "Wrong personal credit " + f.round.winners());
        check(f.bout.wolves().equals(guards), "Victory replaced or shortened the original roster");
        f.cleanDrops();
    }

    private static void failAttack(Floor f, PaxCoyoteEntity wolf, WaterBolt bolt, @Nullable ServerPlayer claimed) {
        var source = f.level.damageSources().thrown(bolt, claimed);
        float health = wolf.getHealth();
        check(!wolf.hurt(source, 100) && wolf.getHealth() == health && f.round.liveWolf(wolf.getUUID()),
                "Forged or unclaimed projectile passed the live damage gate");
    }

    private static WaterBolt projectile(Floor f, @Nullable ServerPlayer owner) {
        var bolt = owner == null ? new WaterBolt(ModContent.WATER_BOLT.get(), f.level) : new WaterBolt(f.level, owner);
        bolt.setPos(f.centre.above(2).getBottomCenter());
        f.extras.add(bolt);
        check(f.level.addFreshEntity(bolt) && bolt.getOwner() == owner, "Wrong projectile owner");
        return bolt;
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denFourLiveGuardsCheckProjectileOwnershipAndSuccession(GameTestHelper h) throws Exception {
        exercise(h, 1, f -> {
            var guards = f.lock();
            var lead = guards.getFirst();
            var heir = guards.get(1);
            var player = f.fighters.getFirst();
            f.reject(f.outsider, lead);
            var own = projectile(f, player);
            var other = projectile(f, f.outsider);
            var missing = projectile(f, null);
            failAttack(f, lead, other, player);
            failAttack(f, lead, own, f.outsider);
            failAttack(f, lead, missing, player);
            failAttack(f, lead, missing, null);
            failAttack(f, lead, other, f.outsider);
            float scale = heir.getScale(), health = heir.getHealth();
            f.kill(lead, f.level.damageSources().thrown(own, player));
            check(f.bout.group().brain().leader() == 1 && heir.isAlpha() && heir.getScale() == scale
                    && heir.getHealth() == health && f.bout.wolves().equals(guards),
                    "Successor must be the existing second without healing or resizing");
            f.bout.step(++f.now);
            check(f.round.phase() == DenRound.Phase.FIGHTING, "One kill ended the fight");
            for (int i = 1; i < guards.size(); i++) f.kill(guards.get(i), f.level.damageSources().fall());
            won(f, guards, player);
        });
    }

    /** Independent, registered wild roster. Its single death must still pay ordinary loot but no den credit. */
    private static void wildDeath(Floor f, ServerPlayer attacker) {
        var pack = new ArrayList<PaxCoyoteEntity>();
        for (int i = 0; i < 4; i++) {
            var wolf = ModContent.PAX_COYOTE.get().create(f.level);
            check(wolf != null, "No wild coyote");
            pack.add(wolf);
            f.extras.add(wolf);
            wolf.moveTo(f.centre.offset(-5 + 3 * i, 0, 5).getBottomCenter());
            wolf.companion = i != 0;
            EventHooks.finalizeMobSpawn(wolf, f.level, f.level.getCurrentDifficultyAt(wolf.blockPosition()),
                    MobSpawnType.NATURAL, null);
            check(wolf.natural && !wolf.isSpawnCancelled() && f.level.addFreshEntity(wolf), "Wild fixture registration");
        }
        var first = pack.getFirst();
        var ids = pack.stream().map(Entity::getUUID).toList();
        var world = DemonWorlds.identity(f.level).orElseThrow();
        check(f.wild.register(world, first.blockPosition(), ids), "Wild roster unavailable");
        for (int i = 0; i < 4; i++) pack.get(i).bind(first.getUUID(), i);
        check(first.watch() == null && !f.round.wolves().contains(first.getUUID()), "Wild guard mix-up");
        check(first.hurt(f.level.damageSources().playerAttack(attacker), 1000) && first.isDeadOrDying(),
                "No wild control death");
        check(f.wild.find(world, first.getUUID()).brain().deadMask() == 1 && f.bout.group().brain().deadMask() == 0,
                "Wild death reached the wrong brain");
        check(f.round.phase() == DenRound.Phase.FIGHTING && f.round.wolves().stream().allMatch(f.round::liveWolf),
                "Wild death changed the den roster");
        var drops = f.level.getEntitiesOfClass(ItemEntity.class, f.bounds);
        var xp = f.level.getEntitiesOfClass(ExperienceOrb.class, f.bounds);
        check(!drops.isEmpty() && !xp.isEmpty(), "Missing positive control for ordinary material and experience");
        drops.forEach(Entity::discard);
        xp.forEach(Entity::discard);
        pack.forEach(Entity::discard);
        f.cleanDrops();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denFiveSeparateWildDeathOutsideAndWithdrawal(GameTestHelper h) throws Exception {
        exercise(h, 2, f -> {
            var guards = f.lock();
            var owner = f.fighters.getFirst();
            var partner = f.fighters.get(1);
            var wolf = guards.getLast();
            f.reject(f.outsider, wolf);
            wildDeath(f, partner);
            var feet = partner.position();
            var shot = projectile(f, partner);
            partner.moveTo(f.centre.above(8).getBottomCenter());
            var warning = f.bout.step(++f.now);
            check(warning.warnOutside().contains(partner.getUUID()), "No out-of-arena warning");
            f.reject(partner, wolf);
            failAttack(f, wolf, shot, partner);
            partner.moveTo(feet);
            f.bout.step(++f.now);
            check(f.bout.participant(partner), "Return within grace failed");
            f.kill(wolf, f.level.damageSources().playerAttack(partner));
            check(f.round.withdraw(partner.getUUID()), "Withdraw the living contributor");
            f.reject(partner, guards.getFirst());
            failAttack(f, guards.getFirst(), shot, partner);
            for (var guard : guards) if (guard.isAlive()) f.kill(guard, f.level.damageSources().playerAttack(owner));
            won(f, guards, owner);
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denSixControlAndFallenCreditButNoCreditForWildOnly(GameTestHelper h) throws Exception {
        exercise(h, 3, f -> {
            var guards = f.lock();
            var fallen = f.fighters.getFirst();
            var caster = f.fighters.get(1);
            var idle = f.fighters.get(2);
            var target = guards.get(2);
            f.reject(f.outsider, target);
            wildDeath(f, idle);
            caster.getData(ModAttachments.KNOWLEDGE).learn(AirBurstSpell.SPELL);
            caster.setData(ModAttachments.MANA, ManaData.full(100));
            caster.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
            caster.setYRot(180);
            caster.setXRot(17);
            var before = target.getDeltaMovement();
            float hp = target.getHealth();
            check(AirBurstSpell.cast(caster) && !target.getDeltaMovement().equals(before) && target.getHealth() == hp,
                    "Require an actual nondamaging air-burst impulse");
            f.kill(guards.get(5), f.level.damageSources().playerAttack(fallen));
            fallen.setHealth(0);
            check(f.round.playerDied(fallen.getUUID(), f.now), "Fallen participant not latched");
            f.bout.step(++f.now);
            check(!f.bout.participant(fallen), "Dead contributor remained active");
            fallen.setHealth(20);
            f.reject(fallen, target);
            for (var wolf : guards) if (wolf.isAlive()) f.kill(wolf, f.level.damageSources().drown());
            won(f, guards, fallen, caster);
        });
    }

    private static void failedFormation(Floor f) {
        int before = f.level.getChunkSource().getLoadedChunksCount();
        f.open();
        check(f.round.phase() == DenRound.Phase.FAILED && f.round.winners().isEmpty()
                && f.round.wolves().isEmpty() && f.indexed().isEmpty(), "Partial guard group leaked on failed start");
        check(f.level.getChunkSource().getLoadedChunksCount() == before, "Formation forced a chunk");
        f.cleanDrops();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denNoPartialStartAtAColdSixthPad(GameTestHelper h) throws Exception {
        exercise(h, 3, f -> {
            f.cold.add(f.pads.getLast());
            failedFormation(f);
            check(f.skipped > 0, "Cold final pad was not inspected");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denNoPartialStartOnTopOfAnUnregisteredPlayer(GameTestHelper h) throws Exception {
        exercise(h, 3, f -> {
            var occupied = f.pads.getLast().getBottomCenter();
            f.outsider.moveTo(occupied);
            failedFormation(f);
            check(f.blocked > 0 && f.outsider.position().equals(occupied), "Moved the blocking player");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denWideFounderLeavesTheFirstSlopeToASmallerGuard(GameTestHelper h) throws Exception {
        exercise(h, 3, f -> {
            var first = f.pads.getFirst();
            f.stone(first.west());
            var guards = f.lock();
            check(f.blocked > 0 && guards.getFirst().getBbWidth() > 1
                    && !guards.getFirst().blockPosition().equals(first), "Founder clipped its neighbour");
            check(guards.stream().anyMatch(w -> w.blockPosition().equals(first) && w.getBbWidth() < 1),
                    "Smaller guard did not use the original empty cell");
            guards.getLast().discard();
            f.bout.step(++f.now);
            check(f.round.phase() == DenRound.Phase.FAILED && f.round.failure() == DenRound.Failure.MISSING_WOLF
                    && f.round.winners().isEmpty(), "Despawn was counted as a confirmed kill");
            f.cleanDrops();
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denAStuckGuardCannotReturnIntoAnOccupiedCell(GameTestHelper h) throws Exception {
        exercise(h, 3, f -> {
            var stranded = f.lock().getFirst();
            var pad = stranded.blockPosition();
            var away = f.centre.above(8).getBottomCenter();
            stranded.moveTo(away);
            f.outsider.moveTo(pad.getBottomCenter());
            f.bout.step(++f.now);
            f.now += 160;
            var firstTry = f.bout.step(f.now);
            check(firstTry.returnWolves().contains(stranded.getUUID()) && stranded.position().equals(away)
                    && f.outsider.position().equals(pad.getBottomCenter()), "Unsafe recovery into a player");
            f.outsider.moveTo(f.centre.east(4).getBottomCenter());
            check(!f.bout.step(++f.now).returnWolves().contains(stranded.getUUID()), "Tight recovery loop");
            f.now += 159;
            var secondTry = f.bout.step(f.now);
            check(secondTry.returnWolves().contains(stranded.getUUID()) && stranded.blockPosition().equals(pad)
                    && f.round.phase() == DenRound.Phase.FIGHTING, "The original guard did not return to its open pad");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denRealPillarKeepsThePackOutUntilTheReachDeadline(GameTestHelper h) throws Exception {
        exercise(h, 1, f -> {
            var guards = f.lock();
            var player = f.fighters.getFirst();
            var base = player.blockPosition();
            check(!DenReach.reachable(f.level, f.centre, guards, f.fighters).isEmpty(), "Flat floor never connected");
            player.moveTo(base.above(5).getBottomCenter());
            for (int i = 0; i < 5; i++) f.stone(base.above(i));
            check(f.bout.participant(player) && DenReach.reachable(f.level, f.centre, guards, f.fighters).isEmpty(),
                    "Pillar must isolate a fighter still inside the ring");
            f.bout.step(++f.now);
            check(!f.bout.step(f.now += 159).warnUnreachable(), "Early warning");
            check(f.bout.step(++f.now).warnUnreachable(), "No warning after eight seconds");
            check(!f.bout.step(f.now += 239).warnUnreachable() && f.round.phase() == DenRound.Phase.FIGHTING,
                    "Repeated warning or early defeat");
            f.bout.step(++f.now);
            check(f.round.phase() == DenRound.Phase.FAILED && f.round.failure() == DenRound.Failure.UNREACHABLE
                    && f.round.winners().isEmpty(), "Persistent blockade did not cleanly fail");
            f.cleanDrops();
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denHuntIgnoresANearerOutsiderAndCancelsTheDepartingTarget(GameTestHelper h) throws Exception {
        exercise(h, 2, f -> {
            var guards = f.lock();
            var near = f.fighters.getFirst();
            var other = f.fighters.getLast();
            near.moveTo(f.centre.offset(-3, 0, -1).getBottomCenter());
            other.moveTo(f.centre.offset(0, 0, 0).getBottomCenter());
            f.outsider.moveTo(f.centre.offset(3, 0, -2).getBottomCenter());
            for (var wolf : guards) {
                wolf.move(MoverType.SELF, new Vec3(0, -.08, 0));
                check(wolf.onGround(), "Expected real contact with the fixture floor");
            }
            var pack = f.bout.group();
            pack.hunt().advance(f.level, pack, f.now);
            var lead = guards.getFirst();
            check(lead.getTarget() == near && lead.visualPhase() == PaxCoyoteEntity.Motion.WARN_HIGH
                    && near.getUUID().equals(pack.brain().target()), "Closest eligible opponent must receive the warning");
            check(f.round.withdraw(near.getUUID()), "Withdraw the targeted player during warning");
            pack.hunt().advance(f.level, pack, ++f.now);
            check(pack.brain().target() == null && guards.stream().noneMatch(w -> w.getTarget() == near
                    || w.getTarget() == f.outsider), "Pending strike locked onto an ineligible player");
            f.reject(near, lead);
        });
    }

    private DenBoutGameTests() {}
}
