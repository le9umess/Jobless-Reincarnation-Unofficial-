package dev.joblessreincarnation.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.joblessreincarnation.client.aura.SwordChargeHud;
import dev.joblessreincarnation.client.monster.AcidVisualsRenderer;
import dev.joblessreincarnation.client.monster.DenRingRenderer;
import dev.joblessreincarnation.client.shader.ShaderBaseChecks;
import dev.joblessreincarnation.client.shader.ShaderBaseChecks.Drawn;
import dev.joblessreincarnation.client.shader.ShaderPacks.Profile;
import dev.joblessreincarnation.client.turn.TurningPointEffects;
import dev.joblessreincarnation.compat.epic.ChargeBarSkill;
import dev.joblessreincarnation.encounter.acid.AcidVisuals;
import dev.joblessreincarnation.magic.FieldStorm;
import dev.joblessreincarnation.magic.FireBallProjectile;
import dev.joblessreincarnation.magic.MireEntity;
import dev.joblessreincarnation.magic.MireGround;
import dev.joblessreincarnation.magic.SpellSpriteOptions;
import dev.joblessreincarnation.magic.StoneCannonProjectile;
import dev.joblessreincarnation.magic.WaterBolt;
import dev.joblessreincarnation.magic.WaterControl;
import dev.joblessreincarnation.magic.WaterShieldEntity;
import dev.joblessreincarnation.network.TurningPointPayload;
import dev.joblessreincarnation.network.TurningPointPayload.Stage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.neoforged.neoforge.attachment.AttachmentType;
import yesman.epicfight.client.world.capabilites.entitypatch.player.LocalPlayerPatch;
import yesman.epicfight.skill.modules.HoldableSkill;
import yesman.epicfight.world.capabilities.entitypatch.player.PlayerPatch;
import yesman.epicfight.world.capabilities.provider.AttachmentEntityPatchProvider;

/**
 * The balls and the winding drops at a staff's tip in a world that has run for days, the storm's over a whole chant, the stone
 * cannon's hum, the bolts on a server that has run for long, the HUD's pulses in a game left running, which way the faces of what
 * is drawn in the world look, and the white curtain that closes ahead of the light from Roa. Like {@link ShaderBaseChecks} it runs
 * by {@link #main} on a plain JVM and is not a game test: the game's objects are stand-ins, the effects themselves are the real
 * ones. What they look like needs a real client.
 */
public final class SpellEffectChecks {
    /** Eleven and a half days of play. */
    private static final long LATE = 20_000_000L;
    /** Every speed tried here is a multiple of 0.025 radians a tick, so after this many ticks all of them stand as they did before. */
    private static final double ROUND = 2.0 * Math.PI / 0.025;
    private static final Vec3 TIP = new Vec3(12.5, 70.25, -8.75);
    private static final Vec3[] LINES = {new Vec3(0, 0, 1), new Vec3(0.48, 0.6, -0.64), new Vec3(0, 1, 0)};

    /** How thick the entities here are. */
    private static final float THICK = 0.25F;
    /** Thrown where an entity is asked for its name. */
    private static final IllegalStateException NAMING = new IllegalStateException("Naming an entity");

    private static final List<Start> STARTED = new ArrayList<>();
    private static Place level;
    private static Eye camera;
    private static int hums;
    private static int stones;

    public static void main(String[] args) throws Exception {
        ShaderBaseChecks.startGameClasses();
        ShaderBaseChecks.during(Profile.NONE);
        standIns();
        clock();
        balls();
        arms();
        gathering();
        hum();
        bolts();
        pulses();
        faces();
        curtain();
        System.out.println("Spell effect checks passed");
    }

    // --- The angle itself ---

    private static void clock() {
        for (long now : new long[] {0, 1, 23_999, 1_728_000, LATE, 100 * LATE}) for (float partial : new float[] {0, 0.25F, 0.999F}) for (double speed : new double[] {0.25, 0.7, 1.3}) {
            level.now = now;
            float angle = ClockAngle.ofWorld(level, partial, speed);
            double exact = (now + (double) partial) * speed;
            require(angle >= 0 && angle < 6.2832F, "Within one turn: " + angle);
            require(Math.abs(Math.sin(angle) - Math.sin(exact)) < 1.0E-5 && Math.abs(Math.cos(angle) - Math.cos(exact)) < 1.0E-5, "Points the same way at tick " + now);
        }
    }

    // --- The balls ---

    private static void balls() throws Exception {
        for (Vec3 line : LINES) for (int stage = 0; stage < 3; stage++) {
            for (double shaping : new double[] {0.5, 1.0}) ball("Stone, stage " + stage, gathered(StoneFocus::gather, line.scale(shaping), stage), line, false);
            for (double shaping : new double[] {0.5, 1.0, 2.0}) ball("Water, stage " + stage, gathered(WaterFocus::gather, line.scale(shaping), stage), line, false);
        }
        for (Vec3 line : LINES) for (float charge : new float[] {0, 0.5F, 1}) for (boolean ready : new boolean[] {false, true}) for (boolean calm : new boolean[] {false, true}) {
            ball("Storm at " + charge, storm(line, charge, Math.round(charge * FieldStorm.CHANT_TICKS), ready, calm), line, true);
        }
    }

    private static Particle storm(Vec3 line, float charge, int chanted, boolean ready, boolean calm) throws Exception {
        var core = Class.forName(CumulonimbusFocus.class.getName() + "$StormCore").getDeclaredConstructors()[0];
        core.setAccessible(true);
        return (Particle) core.newInstance(level, TIP.x, TIP.y, TIP.z, line, 0.07F, charge, chanted, ready, calm);
    }

    /**
     * Late in the world's life the ball is still a ball, the very one it was in its first minutes at the same turn. The storm's
     * ball has a spin of its own, so there both are drawn the same part of a tick on, and the rest stands as nearly the same.
     */
    private static void ball(String what, Particle ball, Vec3 line, boolean ownSpin) {
        int faces = 0, relit = 0;
        for (int i = 0; i < 20; i++) {
            long now = LATE + i * 37L;
            float partial = i % 4 * 0.25F;
            double early = ownSpin ? sameTurn(now, 0.05) + (double) partial : (now + (double) partial) % ROUND;
            var late = drawn(ball, now, partial);
            var young = drawn(ball, (long) early, (float) (early - (long) early));
            require(late.size() > 20 && late.size() == young.size(), what + ": is drawn");
            require(thinnest(young, line) > 0.25 && thinnest(late, line) > 0.25, what + ": round, not flat, at tick " + now + ": " + thinnest(late, line));
            for (int v = 0; v < late.size(); v++) {
                float[] a = late.get(v), b = young.get(v);
                for (int k = 0; k < 5; k++) require(Math.abs(a[k] - b[k]) < 5.0E-5F, what + ": the same shape at tick " + now + ", off by " + (a[k] - b[k]));
                if (v % 4 != 0) continue;
                faces++;
                for (int k = 5; k < 9; k++) if (Math.abs(a[k] - b[k]) > 2) { relit++; break; }
            }
        }
        // A face right on the edge of lighting up may go either way.
        require(relit * 200 <= faces, what + ": lit the same, but " + relit + " of " + faces + " faces are not");
    }

    private static List<float[]> drawn(Particle ball, long now, float partial) {
        level.now = now;
        var corners = new Corners();
        ball.render(corners, camera, partial);
        return corners.all;
    }

    /** Its narrowest width around the staff's line, as a share of its length along it. */
    private static double thinnest(List<float[]> corners, Vec3 line) {
        double length = across(corners, line), thinnest = Double.MAX_VALUE;
        for (int i = 0; i < 36; i++) thinnest = Math.min(thinnest, across(corners, around(line, i * Math.PI / 36)));
        return thinnest / length;
    }

    private static double across(List<float[]> corners, Vec3 way) {
        double least = Double.MAX_VALUE, most = -Double.MAX_VALUE;
        for (float[] c : corners) {
            double at = c[0] * way.x + c[1] * way.y + c[2] * way.z;
            least = Math.min(least, at);
            most = Math.max(most, at);
        }
        return most - least;
    }

    private static Vec3 around(Vec3 line, double angle) {
        Vec3 side = line.cross(Math.abs(line.y) > 0.9 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0)).normalize();
        return side.scale(Math.cos(angle)).add(line.cross(side).scale(Math.sin(angle)));
    }

    // --- What winds in ---

    private static void arms() {
        for (Vec3 line : LINES) for (double shaping : new double[] {0.2, 0.6, 0.95}) {
            for (int stage = 0; stage < 3; stage++) {
                int form = stage;
                arms("Stone, stage " + stage, 3, 0.7, () -> gathered(StoneFocus::gather, line.scale(shaping), form));
                arms("Water, stage " + stage, 3, stage == 2 ? 1.1 : 0.7, () -> gathered(WaterFocus::gather, line.scale(shaping), form));
            }
        }
    }

    /** Late in the world's life the arms still come from all sides, and from where they came at a tick of the first day at the same turn. */
    private static void arms(String what, int arms, double speed, Runnable gather) {
        for (int i = 0; i < 10; i++) {
            long now = LATE + i * 37L;
            var late = started(now, i, gather);
            var young = started(sameTurn(now, speed), i, gather);
            require(late.size() == young.size(), what + ": the same number winds in");
            // One sprite of the first kind on every arm; dust may follow a chip, and grit comes last.
            var leading = late.stream().filter(start -> start.what.style() == late.getFirst().what.style()).limit(arms).toList();
            require(leading.size() == arms, what + ": something on every arm");
            for (int a = 0; a < arms; a++) for (int b = 0; b < a; b++) {
                double apart = leading.get(a).at.distanceTo(leading.get(b).at);
                require(apart > 0.45, what + ": arms apart at tick " + now + ": " + apart);
            }
            for (int s = 0; s < late.size(); s++) {
                require(late.get(s).what.equals(young.get(s).what) && late.get(s).at.distanceTo(young.get(s).at) < 5.0E-4,
                        what + ": from the same place at tick " + now + ", off by " + late.get(s).at.distanceTo(young.get(s).at));
            }
        }
    }

    /** Whatever is started at {@code now}, with the same luck for the same {@code seed}. */
    private static List<Start> started(long now, long seed, Runnable gather) {
        level.now = now;
        put(Level.class, level, "random", RandomSource.create(seed));
        STARTED.clear();
        gather.run();
        return List.copyOf(STARTED);
    }

    private static long sameTurn(long late, double speed) {
        long best = 0;
        double least = Double.MAX_VALUE;
        for (long tick = 0; tick < 24_000; tick++) {
            double off = Math.abs(Math.IEEEremainder((late - tick) * speed, 2.0 * Math.PI));
            if (off < least) {
                least = off;
                best = tick;
            }
        }
        return best;
    }

    // --- The storm over its chant ---

    /** The ball and its arms spin up evenly from the first tick of the chant on: no batch at an angle of its own, whatever the world's age. */
    private static void gathering() throws Exception {
        for (Vec3 line : LINES) {
            List<Double> young = null;
            for (long begun : new long[] {0, 72_000, LATE}) {
                var turns = new ArrayList<Double>();
                Particle ball = null;
                double arm = 0, spin = 0, armSum = 0, spinSum = 0;
                int made = 0;
                for (int chanted = 1; chanted <= 2 * FieldStorm.CHANT_TICKS; chanted++) {
                    for (int part = 0; part < 100; part++) {
                        double gathered = smooth(chanted - 1 + (part + 0.5) / 100);
                        armSum += (0.65 + 0.45 * gathered) / 100;
                        spinSum += (0.35 + 0.55 * gathered) / 100;
                    }
                    // As often as the client makes them: every other tick, and on the one that completes the chant.
                    if (chanted % 2 == 0 && chanted != FieldStorm.CHANT_TICKS) continue;
                    int now = chanted, arms = chanted < 0.35 * FieldStorm.CHANT_TICKS ? 2 : 3;
                    float smooth = (float) smooth(chanted);
                    var drops = started(begun + chanted, chanted, () -> CumulonimbusFocus.windIn(level, TIP, line, arms, now, smooth, 1.0F));
                    require(drops.size() == arms, "A drop on every arm");
                    double newArm = turn(drops.getFirst().at.subtract(TIP), line, 1.0);
                    for (int a = 1; a < arms; a++) near(turn(drops.get(a).at.subtract(TIP), line, 1.0) - newArm, a * 2 * Math.PI / arms, 1.0E-3, "Storm arms evenly spread", chanted);
                    near(newArm, armSum, 1.0E-3, "Storm arms: their speed, added up", chanted);

                    var newBall = storm(line, smooth, chanted, chanted >= FieldStorm.CHANT_TICKS, false);
                    double newSpin = spin(newBall, line, 0), speed = 0.35 + 0.55 * smooth;
                    near(newSpin, spinSum, 1.0E-3, "Storm ball: its speed, added up", chanted);
                    near(spin(newBall, line, 0.5F) - newSpin, speed * 0.5, 1.0E-3, "Storm ball: on between ticks", chanted);
                    if (ball != null) {
                        double before = smooth(made);
                        near(newArm - arm, (0.65 + 0.45 * before) * (chanted - made), 0.03, "Storm arms: on from the last ones", chanted);
                        near(newSpin - spin, (0.35 + 0.55 * before) * (chanted - made), 0.03, "Storm ball: on from the last one", chanted);
                        // A new ball first shows when the last one has aged by as many ticks as lie between them.
                        for (int tick = made; tick < chanted; tick++) ball.tick();
                        near(spin(ball, line, 0), newSpin, 0.03, "Storm ball: takes over where the last one is", chanted);
                    }
                    ball = newBall;
                    arm = newArm;
                    spin = newSpin;
                    made = chanted;
                    turns.add(newArm);
                    turns.add(newSpin);
                }
                if (young == null) young = turns;
                for (int i = 0; i < turns.size(); i++) near(turns.get(i), young.get(i), 1.0E-4, "Storm: the same at any age of the world", i);
            }
        }
    }

    private static double smooth(double chanted) {
        double progress = Math.min(1.0, chanted / FieldStorm.CHANT_TICKS);
        return progress * progress * (3.0 - 2.0 * progress);
    }

    /** The angle its first meridian stands at, read off the corner where that crosses the equator. */
    private static double spin(Particle ball, Vec3 line, float partial) {
        float[] corner = drawn(ball, level.now, partial).get(3 * 10 * 4);
        return turn(new Vec3(corner[0], corner[1], corner[2]).add(camera.getPosition()).subtract(TIP), line, 1.08);
    }

    /** Which way round the staff's line {@code from} points, as the effects count it; {@code broad} is how far they stretch the sideways part. */
    private static double turn(Vec3 from, Vec3 line, double broad) {
        Vec3 across = line.cross(new Vec3(0, 1, 0)), side = across.lengthSqr() > 1.0E-4 ? across.normalize() : new Vec3(1, 0, 0);
        return Math.atan2(from.dot(line.cross(side).normalize()), from.dot(side) / broad);
    }

    private static void near(double angle, double wanted, double most, String what, int when) {
        double off = Math.abs(Math.IEEEremainder(angle - wanted, 2.0 * Math.PI));
        require(off < most, what + ", at " + when + ": off by " + off);
    }

    // --- The stone cannon's hum ---

    /** Once for each drill, from when it is first drawn on screen. The shadow pass draws it all the same, without a sound. */
    private static void hum() throws Exception {
        put(Minecraft.class, Minecraft.getInstance(), "soundManager", bare(Sounds.class));
        var renderer = bare(StoneCannonRenderer.class);
        var dispatcher = bare(EntityRenderDispatcher.class);
        dispatcher.camera = camera;
        put(EntityRenderer.class, renderer, "entityRenderDispatcher", dispatcher);
        var drill = stone(2);
        for (int frame = 0; frame < 2; frame++) require(hums(renderer, drill, Profile.OTHER, true) == 0, "No hum from a shadow");
        require(hums(renderer, drill, Profile.OTHER, false) == 1, "The hum starts once the drill is on screen");
        for (boolean shadowPass : new boolean[] {true, false}) require(hums(renderer, drill, Profile.OTHER, shadowPass) == 0, "One hum for each drill");
        require(hums(renderer, stone(2), Profile.NONE, false) == 1, "Without a pack the first frame starts it");
        for (int stage = 0; stage < 2; stage++) require(hums(renderer, stone(stage), Profile.NONE, false) == 0, "Only the drill hums");
        ShaderBaseChecks.during(Profile.NONE);
    }

    /** How many hums one drawing starts; it has to get as far as drawing something. */
    private static int hums(StoneCannonRenderer renderer, StoneCannonProjectile stone, Profile profile, boolean shadowPass) {
        ShaderBaseChecks.during(profile, shadowPass);
        hums = 0;
        var reached = new IllegalStateException("Drawing");
        try {
            renderer.render(stone, 0, 0.5F, new PoseStack(), type -> { throw reached; }, 0);
        } catch (IllegalStateException e) {
            if (e == reached) return hums;
            throw e;
        }
        throw new AssertionError("The stone is drawn in every pass");
    }

    /** One flying across the view, with a number of its own: that is how entities are told apart. */
    private static StoneCannonProjectile stone(int stage) throws Exception {
        var stone = flying(StoneCannonProjectile.class, ++stones, new Vec3(2.0, 0, -1.5), Map.of("FORM_STAGE", stage));
        require(stone.formStage() == stage, "A stone of stage " + stage);
        return stone;
    }

    // --- The bolts ---

    /**
     * A bolt begins its flicker, its waves and its turning at angles taken from its entity's number, and a server that has run for
     * long has counted into the millions. There a bolt has the very shape it has with number 100 whenever the angles are the same.
     * With either number it also keeps to the curves it was given: a jump that both make would pass the first alone.
     */
    private static void bolts() throws Exception {
        var view = new Eye();
        view.stand(TIP.add(3, 2, 4));
        var dispatcher = bare(EntityRenderDispatcher.class);
        dispatcher.camera = view;
        var fire = bare(FireBallRenderer.class);
        put(EntityRenderer.class, fire, "entityRenderDispatcher", dispatcher);
        var water = bare(WaterBoltRenderer.class);
        // The fire's sheet has eight frames. The waves take 2.3 times the number, and three quarters of that: 40 turns bring both round.
        int fireLike = likeHundred(2.0 * Math.PI, 8), waterLike = likeHundred(80.0 * Math.PI, 1);
        double turned = Math.toRadians((waterLike - 100) % 360 * 37 % 360);
        for (int stage = 0; stage < 3; stage++) for (float age = 3; age < 40; age += 0.35F) {
            String when = " of stage " + stage + " at age " + age;
            for (int number : new int[] {100, 1_000_000}) {
                var ball = drawn(fire, fireBall(stage, number), age);
                var glow = at(ball, 0).subtract(at(ball, 2));
                close(glow.length() / Math.sqrt(8), glow(stage, number, age), "Fireball " + number + when + ": its glow");
                if (stage == 0) {
                    Vec3 flame = at(ball, 4).add(at(ball, 6)).scale(0.5), wanted = flame(view, number, age);
                    close(flame.distanceTo(wanted), 0, "Fireball " + number + when + ": its first flame");
                    double apart = flame.distanceTo(at(ball, 12).add(at(ball, 14)).scale(0.5));
                    require(apart > 0.1, "Fireball " + number + when + ": its flames apart: " + apart);
                }
                // The skin comes after the heart and has as many corners. This is its sixth band's fourth facet, two patches of shine further on.
                var drop = drawn(water, waterBolt(stage, number), age);
                close(at(drop, drop.size() / 2 + 4 * (5 * 12 + 3 + 2)).distanceTo(corner(stage, number, age)), 0, "Water bolt " + number + when + ": one corner");
            }
            alike(drawn(fire, fireBall(stage, 100), age), drawn(fire, fireBall(stage, fireLike), age), 0, "Fireball " + fireLike + when);
            alike(drawn(water, waterBolt(stage, 100), age), drawn(water, waterBolt(stage, waterLike), age), turned, "Water bolt " + waterLike + when);
        }
    }

    /** The number from a million on that differs from 100 by whole {@code step}s and most nearly by whole {@code round}s. */
    private static int likeHundred(double round, int step) {
        int best = 1_000_100;
        for (int number = best; number < 1_100_100; number += step) {
            if (Math.abs(Math.IEEEremainder(number - 100, round)) < Math.abs(Math.IEEEremainder(best - 100, round))) best = number;
        }
        return best;
    }

    private static FireBallProjectile fireBall(int stage, int number) throws Exception {
        // Half across the view, so that it shows both its round frames and its tongue.
        return flying(FireBallProjectile.class, number, new Vec3(1.0, 0.2, -1.7), Map.of("FORM_STAGE", stage));
    }

    /** Straight up, so that it turns about the world's own upright axis. */
    private static WaterBolt waterBolt(int stage, int number) throws Exception {
        return flying(WaterBolt.class, number, new Vec3(0, 1.5, 0), Map.of("FORM_STAGE", stage, "CHARGE", 1.0F));
    }

    /** Half the width of the glow round a fireball. */
    private static double glow(int stage, int number, double age) {
        return 0.74 * (stage == 0 ? 0.8 : stage == 1 ? 1.0 : 0.88)
                * (1 + Math.sin(age * (stage == 0 ? 1.7 : 0.9) + number) * (stage == 0 ? 0.15 : stage == 1 ? 0.06 : 0.03));
    }

    /** The middle of the first of the novice's three flames, which circle on the screen. */
    private static Vec3 flame(Camera view, int number, double age) {
        double around = age * 0.55 + number, reach = 0.11 + Math.sin(age * 1.9) * 0.04;
        return new Vec3(view.getLeftVector()).scale(Math.cos(around) * reach).add(new Vec3(view.getUpVector()).scale(Math.sin(around) * reach)).add(0, THICK * 0.5, 0);
    }

    /** Where the corner of the water bolt's skin has to be that is 22.5 degrees above its middle and 90 degrees round it. */
    private static Vec3 corner(int stage, int number, double age) {
        double up = Math.PI / 8, round = Math.PI / 2, waves = age * 0.9 + number * 2.3;
        double swell = stage == 0 ? 1 + 0.17 * Math.sin(3 * round + 2 * up + waves) * Math.cos(2 * round - 3 * up + waves * 0.75) : 1;
        double wobble = Math.sin(age * (stage == 0 ? 1.15 : 0.85) + number) * (stage == 0 ? 0.12 : stage == 1 ? 0.05 : 0.02);
        double size = WaterControl.visualSize(1.0F) * 0.5 * swell, out = Math.cos(up) * size * ((stage == 2 ? 0.8 : 0.98) - wobble * 0.6);
        double turn = round - Math.toRadians(number * 37.0 + age * (stage == 2 ? 24 : 7));
        return new Vec3(Math.cos(turn) * out, THICK * 0.5 + Math.sin(up) * size * ((stage == 2 ? 1.4 : 1.08) + wobble), Math.sin(turn) * out);
    }

    /** Every corner where it is on the other one, turned on by {@code turned} about the upright axis, and painted the same. */
    private static void alike(List<float[]> small, List<float[]> large, double turned, String what) {
        require(!small.isEmpty() && small.size() == large.size(), what + ": is drawn");
        double cos = Math.cos(turned), sin = Math.sin(turned);
        for (int v = 0; v < small.size(); v++) {
            Vec3 from = at(small, v), to = at(large, v);
            double off = to.distanceTo(new Vec3(from.x * cos + from.z * sin, from.y, from.z * cos - from.x * sin));
            require(off < 5.0E-4, what + ": the shape of number 100, off by " + off);
            for (int k = 3; k < 9; k++) require(small.get(v)[k] == large.get(v)[k], what + ": painted as number 100");
        }
    }

    private static Vec3 at(List<float[]> corners, int which) {
        float[] corner = corners.get(which);
        return new Vec3(corner[0], corner[1], corner[2]);
    }

    private static void close(double got, double wanted, String what) {
        require(Math.abs(got - wanted) < 1.0E-4, what + ": " + got + ", wanted " + wanted);
    }

    private static <T extends Entity> List<float[]> drawn(EntityRenderer<T> renderer, T bolt, float age) {
        var corners = new Corners();
        draw(renderer, bolt, age, corners);
        return corners.all;
    }

    /** All that an entity's renderer draws at this age. Then it goes on to the name tag, which is not for here. */
    private static <T extends Entity> void draw(EntityRenderer<T> renderer, T entity, float age, VertexConsumer out) {
        entity.tickCount = (int) age;
        try {
            renderer.render(entity, 0, age - (int) age, new PoseStack(), type -> out, 0);
        } catch (IllegalStateException e) {
            if (e == NAMING) return;
            throw e;
        }
        throw new AssertionError("An entity is drawn first and named after");
    }

    // --- The HUD's pulses ---

    /**
     * What pulses in the HUD goes by the time since the game was started. Left running for ten hours or for days, it looks as it
     * did in the first minute at the same point of its pulse. Each is also held to its own curve, by the red of one spot.
     */
    private static void pulses() throws Exception {
        Minecraft.getInstance().player = bare(Charging.class);
        var bar = SwordChargeHud.class.getDeclaredMethod("render", GuiGraphics.class, DeltaTracker.class);
        bar.setAccessible(true);
        Paint full = screen -> bar.invoke(null, screen, DeltaTracker.ZERO);
        // The flash of light from the tiers it has just reached is over by the first minute.
        painted(0, full);
        for (long hours : new long[] {10, 72}) {
            long later = wholePulses(hours * 3_600_000L);
            pulse("Full charge bar", full, later, 24, 40, now -> 242 * (0.8 + 0.2 * Math.sin(now / 90.0)));
            pulse("Crystal near empty", screen -> ManaGem.draw(screen, 0, 0, 0, -1, false, 0, false), later, 12, 7,
                    now -> 0.72 * 138 * (1 + 0.14 * Math.sin(now / 240.0)));
            pulse("Crystal about to be overdrawn", screen -> ManaGem.draw(screen, 0, 0, 1, -1, false, 0, true), later, 12, 7,
                    now -> 0.72 * 15 + (255 - 0.72 * 15) * (0.25 + 0.4 * Math.abs(Math.sin(now / 90.0))));
        }
        Util.timeSource = System::nanoTime;
    }

    private static void pulse(String what, Paint paint, long later, int x, int y, DoubleUnaryOperator red) throws Exception {
        for (long now = 60_000; now < 65_000; now += 7) {
            int[] young = painted(now, paint), late = painted(now + later, paint);
            for (int i = 0; i < young.length; i++) for (int channel = 0; channel < 32; channel += 8) {
                int off = Math.abs((young[i] >>> channel & 255) - (late[i] >>> channel & 255));
                require(off <= 1, what + ": the same " + later + " ms later, off by " + off);
            }
            for (int[] seen : new int[][] {young, late}) {
                int got = seen[y * Screen.WIDE + x] >> 16 & 255;
                double wanted = red.applyAsDouble(now);
                require(Math.abs(got - wanted) < 0.6, what + (seen == late ? ", " + later + " ms later" : "") + ": red " + got + ", wanted " + wanted);
            }
        }
    }

    /** The time from {@code millis} on, within ten minutes, after which both kinds of pulse stand closest to where they began. */
    private static long wholePulses(long millis) {
        // 90 and 240 milliseconds a radian both go into 720.
        double round = 2.0 * Math.PI * 720.0;
        long best = millis;
        for (long at = millis; at < millis + 600_000L; at++) {
            if (Math.abs(Math.IEEEremainder(at, round)) < Math.abs(Math.IEEEremainder(best, round))) best = at;
        }
        return best;
    }

    /** The screen as it is painted {@code now} milliseconds after the game was started. */
    private static int[] painted(long now, Paint paint) throws Exception {
        Util.timeSource = () -> now * 1_000_000L;
        var screen = new Screen();
        paint.on(screen);
        return screen.pixels;
    }

    private interface Paint {
        void on(Screen screen) throws Exception;
    }

    // --- Which way a face looks ---

    /** All that is drawn lit in the world with normals of its own: its corners have to go round to match, see {@link Drawn#facing}. */
    private static void faces() throws Exception {
        var still = new PoseStack().last();
        var made = Class.forName(DenRingRenderer.class.getName() + "$ActiveRing").getDeclaredConstructors()[0];
        made.setAccessible(true);
        Object den = made.newInstance(BlockPos.ZERO, 18.0F, level, new UUID(0, 0), 0L, 100);
        float[] cos0 = read(den, "cos0"), sin0 = read(den, "sin0"), cos1 = read(den, "cos1"), sin1 = read(den, "sin1");
        var band = new Drawn();
        for (int i = 0; i < cos0.length; i++) {
            call(DenRingRenderer.class, "emitFlatBandSegment", still, band, 0, cos0[i], sin0[i], cos1[i], sin1[i], 0.1F, 17.5, 18.0, 255, 255, 255, 255);
        }
        band.facing("The ring round a den");

        var pos = new BlockPos.MutableBlockPos();
        for (int x = -2; x <= 2; x++) for (int y = -2; y <= 2; y++) for (int z = -2; z <= 2; z++) {
            if (x == 0 && y == 0 && z == 0) continue;
            Vec3 way = new Vec3(x, y, z).normalize();
            var drop = new Drawn();
            call(AcidVisualsRenderer.class, "renderFlightBlob", level, new PoseStack(), drop, camera.getPosition(),
                    new AcidVisuals.Flight(TIP, TIP.add(way.scale(5)), 0, 20), TIP.add(way.scale(4)), 0.8, pos);
            drop.facing("Acid flying along " + way);
        }
        var pool = new Drawn();
        call(AcidVisualsRenderer.class, "renderGroundPatch", level, new PoseStack(), pool, camera.getPosition(),
                new AcidVisuals.Patch(new Vec3(TIP.x, Place.GROUND, TIP.z), 0), 1.0F, 50L, 0.5F, pos);
        pool.facing("A pool of acid");

        for (int turn = 0; turn < 4; turn++) {
            var frost = new Drawn();
            call(IcicleFieldRenderer.class, "quad", still, frost, 1.0F, 0.1F, -2.0F, turn, 1.0F, 0);
            frost.facing("Frost turned " + turn);
        }
        var letter = new Drawn();
        call(Class.forName("dev.joblessreincarnation.client.epic.RoaLetter"), "rect", letter, still, 0, 0x704623, -16.0F, -10.5F, 16.0F, 10.5F, 0.0F);
        letter.facing("The letter from Roa");

        level.now = 0;
        for (int age = 5; age < 100; age += 5) {
            var shield = flying(WaterShieldEntity.class, 1, Vec3.ZERO, Map.of("START_GAME_TIME", (long) -age, "SHIELD_YAW", age * 7.0F));
            facing("The water shield at " + age, bare(WaterShieldRenderer.class), shield, age);
        }
        for (int age = 5; age < 120; age += 5) {
            var mire = flying(MireEntity.class, 1, Vec3.ZERO, Map.of("START_GAME_TIME", (long) -age));
            // Two corners of it one block up. It was looked at this very tick, so it is not asked of the level.
            put(MireEntity.class, mire, "surface", new MireGround.Surface(1, 0b10011));
            facing("The mire at " + age, bare(MireRenderer.class), mire, age);
        }
        for (int stage = 0; stage < 3; stage++) for (float age = 3; age < 40; age += 0.7F) {
            facing("Water bolt of stage " + stage + " at " + age, bare(WaterBoltRenderer.class), waterBolt(stage, 100), age);
        }
    }

    private static <T extends Entity> void facing(String what, EntityRenderer<T> renderer, T entity, float age) {
        var drawn = new Drawn();
        draw(renderer, entity, age, drawn);
        drawn.facing(what);
    }

    /** Calls the one static method of this name. */
    private static Object call(Class<?> owner, String name, Object... with) throws Exception {
        var method = Arrays.stream(owner.getDeclaredMethods()).filter(each -> each.getName().equals(name)).findFirst().orElseThrow();
        method.setAccessible(true);
        return method.invoke(null, with);
    }

    // --- The light from Roa ---

    /**
     * The white curtain stays away until its time, closes without a step back, and is shut when the wave of light reaches the
     * middle of the scene: past the wave there is nothing left to hide the land.
     */
    private static void curtain() throws Exception {
        // The northern meadow, and the place over the city that the light comes from.
        var middle = new BlockPos(-10, 4, 72);
        var focus = new BlockPos(88, 4, 72);
        var cue = new TurningPointPayload(new UUID(0, 0), 1, Stage.OUTSIDE, 0, TurningPointEffects.OUTSIDE_TICKS, 0, middle, focus, middle, middle, middle);
        float arrival = TurningPointEffects.WAVE_ARRIVAL_TICK;
        Double reached = read(call(TurningPointEffects.class, "computeWaveFrame", level, cue, arrival), "radius");
        require(Math.abs(reached - Math.sqrt(middle.distSqr(focus))) < 0.01, "The wave arrives at tick " + arrival + ", but has come " + reached + " blocks");
        for (int duration : new int[] {cue.duration(), 0}) {
            require(TurningPointEffects.outsideCurtainAlpha(arrival, duration) == 1, "The curtain is shut as the wave arrives");
            float last = 0;
            for (int i = 0; i <= 20 * cue.duration(); i++) {
                float age = i / 20.0F, shut = TurningPointEffects.outsideCurtainAlpha(age, duration);
                require(age > TurningPointEffects.CURTAIN_START_TICK || shut == 0, "No curtain yet at tick " + age);
                require(shut > last - 1.0E-6F && shut < last + 0.02F, "The curtain closes without a step back or a jump, at tick " + age);
                require(age < arrival || shut == 1, "The curtain stays shut, at tick " + age);
                last = shut;
            }
        }
    }

    // --- Stand-ins: made without their constructors, they only answer what the effects ask ---

    private interface Gather {
        Particle at(ClientLevel level, int caster, double x, double y, double z, double dx, double dy, double dz, int stage);
    }

    private static Particle gathered(Gather effect, Vec3 motion, int stage) {
        return effect.at(level, -1, TIP.x, TIP.y, TIP.z, motion.x, motion.y, motion.z, stage);
    }

    /** An entity at the tip with this {@code number}, and with these values from the server, by the names of the fields that hold their keys. */
    @SuppressWarnings("unchecked")
    private static <T extends Entity> T flying(Class<T> type, int number, Vec3 motion, Map<String, Object> shared) throws Exception {
        var entity = bare(type);
        var values = new SynchedEntityData.DataItem<?>[32];
        for (var value : shared.entrySet()) {
            var field = type.getDeclaredField(value.getKey());
            field.setAccessible(true);
            var key = (EntityDataAccessor<Object>) field.get(null);
            values[key.id()] = new SynchedEntityData.DataItem<>(key, value.getValue());
        }
        var data = bare(SynchedEntityData.class);
        put(SynchedEntityData.class, data, "itemsById", values);
        put(Entity.class, entity, "entityData", data);
        put(Entity.class, entity, "level", level);
        put(Entity.class, entity, "position", TIP);
        put(Entity.class, entity, "blockPosition", BlockPos.containing(TIP));
        put(Entity.class, entity, "dimensions", EntityDimensions.fixed(THICK, THICK));
        entity.setId(number);
        entity.xo = TIP.x;
        entity.yo = TIP.y;
        entity.zo = TIP.z;
        entity.setDeltaMovement(motion);
        return entity;
    }

    private static void standIns() {
        level = bare(Place.class);
        camera = new Eye();
        var client = bare(Game.class);
        put(Minecraft.class, null, "instance", client);
        put(Minecraft.class, client, "gameRenderer", bare(View.class));
        put(Minecraft.class, client, "particleEngine", bare(Engine.class));
        var options = bare(Options.class);
        var particles = bare(OptionInstance.class);
        put(OptionInstance.class, particles, "value", ParticleStatus.ALL);
        put(Options.class, options, "particles", particles);
        put(Minecraft.class, client, "options", options);
        put(Level.class, level, "random", RandomSource.create(0));
        camera.stand(TIP.add(1.5, 1.0, 2.0));
    }

    /** A small one that takes plain rectangles only, the last on top. */
    private static final class Screen extends GuiGraphics {
        static final int WIDE = 100, HIGH = 50;
        final int[] pixels = new int[WIDE * HIGH];
        Screen() { super(Minecraft.getInstance(), null); }
        @Override public int guiWidth() { return WIDE; }
        @Override public int guiHeight() { return HIGH; }
        @Override public void fill(int left, int top, int right, int bottom, int colour) {
            for (int y = top; y < bottom; y++) Arrays.fill(pixels, y * WIDE + left, y * WIDE + right, colour);
        }
    }

    /** A player who holds a sword skill at full charge and can pay for it. */
    private static final class Charging extends LocalPlayer {
        Charging() { super(null, null, null, null, null, false, false); }
        @Override public boolean isSpectator() { return false; }
        @SuppressWarnings("unchecked")
        @Override public <T> T getData(Supplier<AttachmentType<T>> what) {
            var patch = bare(AttachmentEntityPatchProvider.class);
            put(AttachmentEntityPatchProvider.class, patch, "entitypatch", bare(Held.class));
            return (T) patch;
        }
    }

    private static final class Held extends LocalPlayerPatch {
        Held() { super(null); }
        @Override public boolean isHoldingAny() { return true; }
        @Override public HoldableSkill getHoldingSkill() { return new FullCharge(); }
        @Override public float getSkillChargingTicks(float partialTick) { return 30; }
    }

    private static final class FullCharge implements HoldableSkill, ChargeBarSkill {
        @Override public KeyMapping getKeyMapping() { return null; }
        @Override public int[] chargeTiers() { return new int[] {10, 20, 30}; }
        @Override public int affordableTier(PlayerPatch<?> patch, int reached) { return reached; }
    }

    private static final class Sounds extends SoundManager {
        Sounds() { super(null); }
        @Override public void play(SoundInstance sound) { hums++; }
    }

    private record Start(SpellSpriteOptions what, Vec3 at) {}

    private static final class Place extends ClientLevel {
        /** Stone up to here, and air. */
        static final int GROUND = 70;
        long now;
        Place() { super(null, null, null, null, 0, 0, null, null, false, 0L); }
        @Override public long getGameTime() { return now; }
        @Override public boolean hasChunkAt(BlockPos pos) { return false; }
        @Override public ClientChunkCache getChunkSource() { return bare(NoChunks.class); }
        @Override public BlockState getBlockState(BlockPos pos) { return (pos.getY() < GROUND ? Blocks.STONE : Blocks.AIR).defaultBlockState(); }
        @Override public int getBrightness(LightLayer kind, BlockPos pos) { return kind == LightLayer.SKY ? 15 : 0; }
        @Override public Scoreboard getScoreboard() { throw NAMING; }
    }

    private static final class NoChunks extends ClientChunkCache {
        NoChunks() { super(null, 0); }
        @Override public boolean hasChunk(int x, int z) { return false; }
    }

    private static final class Eye extends Camera {
        void stand(Vec3 at) { setPosition(at); }
    }

    private static final class View extends GameRenderer {
        View() { super(null, null, null, null); }
        @Override public Camera getMainCamera() { return camera; }
    }

    private static final class Engine extends ParticleEngine {
        Engine() { super(null, null); }
        @Override public Particle createParticle(ParticleOptions what, double x, double y, double z, double dx, double dy, double dz) {
            STARTED.add(new Start((SpellSpriteOptions) what, new Vec3(x, y, z)));
            return null;
        }
    }

    private static final class Game extends Minecraft {
        Game() { super(null); }
        @Override public Function<ResourceLocation, TextureAtlasSprite> getTextureAtlas(ResourceLocation at) { return name -> bare(Sprite.class); }
    }

    private static final class Sprite extends TextureAtlasSprite {
        Sprite() { super(null, null, 0, 0, 0, 0); }
        @Override public float getU(float across) { return across; }
        @Override public float getV(float down) { return down; }
    }

    /** Each corner as x, y, z, u, v, then its colour. */
    private static final class Corners implements VertexConsumer {
        final List<float[]> all = new ArrayList<>();
        private float[] last;
        @Override public VertexConsumer addVertex(float x, float y, float z) { all.add(last = new float[] {x, y, z, 0, 0, 0, 0, 0, 0}); return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { last[5] = r; last[6] = g; last[7] = b; last[8] = a; return this; }
        @Override public VertexConsumer setUv(float u, float v) { last[3] = u; last[4] = v; return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static sun.misc.Unsafe unsafe() throws ReflectiveOperationException {
        var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (sun.misc.Unsafe) field.get(null);
    }

    private static <T> T bare(Class<T> type) {
        try {
            return type.cast(unsafe().allocateInstance(type));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** Sets a field whether or not it is final; a null {@code owner} means a static one. */
    private static void put(Class<?> type, Object owner, String name, Object value) {
        try {
            var field = type.getDeclaredField(name);
            var unsafe = unsafe();
            if (owner == null) unsafe.putObject(unsafe.staticFieldBase(field), unsafe.staticFieldOffset(field), value);
            else unsafe.putObject(owner, unsafe.objectFieldOffset(field), value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T read(Object owner, String name) throws Exception {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(owner);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
