package dev.joblessreincarnation.worldgen.buena;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.TownsfolkBounds;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import dev.joblessreincarnation.npc.TownsfolkEntity.Role;
import dev.joblessreincarnation.npc.TownsfolkEntity.Variant;
import dev.joblessreincarnation.registry.ModContent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.core.registries.BuiltInRegistries;
import java.util.function.BooleanSupplier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import org.jetbrains.annotations.Nullable;

/** Optional authored people, frozen once at reservation. All placement checks read only the finishing chunk. */
final class BuenaTownsfolk {
    static final ResourceLocation RESOURCE = BuenaVillageLayout.id("buena_village/v02/townsfolk.json");

    record Slot(String name, BlockPos feet, float yaw, Role role, Variant variant, int radius) {
        Slot {
            if (!name.matches("[a-z0-9_]+") || !Float.isFinite(yaw) || role == null || variant == null
                    || role == Role.GUARD_TRAVELER && variant == Variant.B
                    || radius < 0 || radius > TownsfolkEntity.MAX_HOME_RADIUS)
                throw new IllegalArgumentException("Invalid Buena townsfolk slot " + name);
            feet = feet.immutable();
        }

        boolean belongsTo(ChunkPos owner, BoundingBox clip) {
            return owner.equals(new ChunkPos(feet)) && clip.isInside(feet);
        }

        UUID identity(UUID village) {
            return UUID.nameUUIDFromBytes(("jobless_reincarnation:townsfolk/" + village + "/" + name).getBytes(StandardCharsets.UTF_8));
        }

        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putString("slot",name); tag.put("feet", NbtUtils.writeBlockPos(feet)); tag.putFloat("yaw",yaw);
            tag.putString("role",role.id()); tag.putString("variant",variant.id()); tag.putInt("home_radius",radius);
            return tag;
        }

        static Slot load(CompoundTag tag) {
            if (!tag.contains("yaw",Tag.TAG_FLOAT) || !tag.contains("home_radius",Tag.TAG_INT))
                throw new IllegalArgumentException("Incomplete saved Buena townsfolk slot");
            return new Slot(tag.getString("slot"),NbtUtils.readBlockPos(tag,"feet").orElseThrow(() -> new IllegalArgumentException("Invalid slot feet")),tag.getFloat("yaw"),
                    Role.byId(tag.getString("role")),Variant.byId(tag.getString("variant")),tag.getInt("home_radius"));
        }
    }

    static BuenaVillagePlan reserve(ResourceManager resources, BuenaVillagePlan plan, BuenaVillageLayout layout, List<BlockPos> fields) {
        if (plan.layoutVersion != BuenaVillageLayout.Version.V02) return plan;
        var resource = resources.getResource(RESOURCE);
        if (resource.isEmpty()) return plan;
        try (var in = resource.get().openAsReader()) {
            return plan.withTownsfolk(resolve(JsonParser.parseReader(in).getAsJsonObject(),plan,layout,fields));
        } catch (RuntimeException | IOException invalid) {
            JoblessReincarnation.LOGGER.error("Ignoring invalid optional Buena townsfolk roster {}",RESOURCE,invalid);
            return plan;
        }
    }

    static List<Slot> resolve(JsonObject json, BuenaVillagePlan plan, BuenaVillageLayout layout, List<BlockPos> fields) {
        if (integer(json.get("format")) != 1 || !"buena".equals(json.get("settlement").getAsString())
                || !plan.matches(layout) || layout.version != BuenaVillageLayout.Version.V02
                || !layout.hash.equals(json.get("layout_sha256").getAsString()))
            throw new IllegalArgumentException("Townsfolk roster does not match the frozen Buena layout");
        List<Slot> slots = new ArrayList<>();
        Set<String> names = new HashSet<>(); Set<BlockPos> positions = new HashSet<>();
        for (var value : json.getAsJsonArray("slots")) {
            var row = value.getAsJsonObject();
            var coords = row.getAsJsonArray("feet");
            if (coords.size() != 3) throw new IllegalArgumentException("Expected three local foot coordinates");
            var local = new BlockPos(integer(coords.get(0)),integer(coords.get(1)),integer(coords.get(2)));
            var yawValue = row.getAsJsonPrimitive("yaw");
            if (!yawValue.isNumber() || !Float.isFinite(yawValue.getAsFloat())) throw new IllegalArgumentException("Invalid rotation");
            float yaw = yawValue.getAsFloat();
            BlockPos feet;
            if (row.has("part")) {
                var part = layout.byKey.get(row.get("part").getAsString());
                if (part == null || !plan.hasPart(part.key()) || part.kind() == BuenaVillageLayout.Kind.TREE)
                    throw new IllegalArgumentException("Unknown townsfolk building/plot");
                var at = transform(local,part);
                if (local.getY() < 0 || local.getY() > part.height() || !part.rect().contains(at.getX(),at.getZ()))
                    throw new IllegalArgumentException("Slot outside template: " + part.key());
                feet = at.offset(plan.originX,plan.partHeight(part.key()),plan.originZ);
                yaw = rotateYaw(yaw,part.rotation());
            } else {
                if (!core(local.getX(),local.getZ())) throw new IllegalArgumentException("Slot outside village");
                feet = new BlockPos(plan.originX+local.getX(), Math.addExact(plan.height(local.getX(),local.getZ()),local.getY()), plan.originZ+local.getZ());
            }
            var role = Objects.requireNonNull(Role.byId(row.get("role").getAsString()),"Unknown role");
            var variant = Objects.requireNonNull(Variant.byId(row.get("variant").getAsString()),"Unknown variant");
            int radius = row.has("home_radius") ? integer(row.get("home_radius")) : role.defaultRadius(variant);
            var slot = new Slot(row.get("slot").getAsString(),feet,Mth.wrapDegrees(yaw),role,variant,radius);
            if (!names.add(slot.name) || !positions.add(feet) || !core(feet.getX()-plan.originX,feet.getZ()-plan.originZ) || !plan.bounds().isInside(feet))
                throw new IllegalArgumentException("Duplicate or out-of-bounds Buena slot " + slot.name);
            int x=feet.getX()-plan.originX, z=feet.getZ()-plan.originZ;
            if (protectedArea(plan,layout,slot,x,z) || fields.stream().anyMatch(field -> nearField(slot,field))) continue;
            slots.add(slot);
        }
        return List.copyOf(slots);
    }

    private static int integer(JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Expected integer");
        try { return value.getAsBigDecimal().intValueExact(); }
        catch (ArithmeticException invalid) { throw new IllegalArgumentException("Expected a representable integer", invalid); }
    }
    private static boolean core(int x,int z) { return x>=0 && x<176 && z>=0 && z<176; }

    static BlockPos transform(BlockPos local, BuenaVillageLayout.Part part) {
        return StructureTemplate.transform(local,Mirror.NONE,part.rotation(),BlockPos.ZERO)
                .offset(part.offset()).offset(part.x(),0,part.z());
    }
    static float rotateYaw(float yaw, Rotation rotation) {
        return Mth.wrapDegrees(yaw + switch (rotation) {
            case NONE -> 0; case CLOCKWISE_90 -> 90; case CLOCKWISE_180 -> 180; case COUNTERCLOCKWISE_90 -> -90;
        });
    }

    static boolean nearField(Slot slot,@Nullable BlockPos field) {
        if (field==null) return false;
        return Math.hypot((double)slot.feet.getX()-field.getX(),(double)slot.feet.getZ()-field.getZ())
                <= slot.radius+1+TownsfolkBounds.EXAM_FIELD_RADIUS;
    }
    private static boolean protectedArea(BuenaVillagePlan plan,BuenaVillageLayout layout,Slot slot,int x,int z) {
        // Include the strolling tolerance and body width when checking the gate and story positions.
        double reach=slot.radius+1;
        int gateX=Math.clamp(x,TownsfolkBounds.GATE_LANE_MIN_X,TownsfolkBounds.GATE_LANE_MAX_X);
        int gateZ=Math.clamp(z,TownsfolkBounds.GATE_LANE_MIN_Z,TownsfolkBounds.GATE_LANE_MAX_Z);
        if (Math.hypot(x-gateX,z-gateZ)<=reach || Math.hypot(x-layout.sparX,z-layout.sparZ)<=reach+layout.sparRadius
                || layout.road(x,z) || layout.mud.contains(x,z)) return true;
        var centre=Vec3.atBottomCenterOf(slot.feet);
        for (var person:layout.residents) {
            var part=layout.byKey.get(person.part());
            Vec3 actor=StructureTemplate.transform(person.localFeet(),Mirror.NONE,part.rotation(),BlockPos.ZERO)
                    .add(plan.originX+part.x()+part.offset().getX(),plan.partHeight(part.key()),plan.originZ+part.z()+part.offset().getZ());
            if (Math.abs(actor.y-centre.y)<=TownsfolkEntity.HOME_HEIGHT+2 && Math.hypot(actor.x-centre.x,actor.z-centre.z)<=reach+0.6) return true;
        }
        return false;
    }

    static void place(WorldGenLevel world, ProtoChunk chunk, BoundingBox clip, BuenaVillagePlan plan, BuenaVillageLayout layout, @Nullable BlockPos examField) {
        for (var slot:plan.townsfolk) {
            BlockPos foot=slot.feet;
            if (!slot.belongsTo(chunk.getPos(),clip) || nearField(slot,examField)
                    || protectedArea(plan,layout,slot,foot.getX()-plan.originX,foot.getZ()-plan.originZ)) continue;
            String receipt="townsfolk/" + slot.name;
            if (BuenaChunkMarks.done(chunk,plan.id,receipt)) continue;
            if (insertOnce(chunk.getEntities(), plan.id, slot, () -> spawn(world,chunk,clip,plan.id,slot)))
                BuenaChunkMarks.mark(chunk,plan.id,receipt);
        }
    }

    static boolean insertOnce(List<CompoundTag> existing, UUID village, Slot slot, BooleanSupplier spawn) {
        UUID identity=slot.identity(village);
        for (var entity:existing) {
            if (!entity.hasUUID("UUID") || !entity.getUUID("UUID").equals(identity)) continue;
            var placement=entity.getCompound(TownsfolkEntity.DATA);
            return entity.getString("id").equals("jobless_reincarnation:townsfolk") && placement.hasUUID("settlement_instance")
                    && placement.getUUID("settlement_instance").equals(village) && placement.getString("settlement").equals("buena")
                    && placement.getString("slot").equals(slot.name);
        }
        return spawn.getAsBoolean();
    }

    private static boolean spawn(WorldGenLevel world, ProtoChunk chunk, BoundingBox clip, UUID village, Slot slot) {
        BlockPos foot=slot.feet;
        if(!clip.isInside(foot.below()) || world.isOutsideBuildHeight(foot.below()))return false;
        var person=ModContent.TOWNSFOLK.get().create(world.getLevel());
        if (person==null) return false;
        person.setUUID(slot.identity(village));
        person.setLook(slot.role,slot.variant);
        person.setPlacement("buena",village,slot.name,slot.radius);
        var dimensions=person.getDimensions(person.getPose());
        Vec3 pos=standingPosition(world,foot,dimensions,clip);
        if (pos==null) return false;
        var box=dimensions.makeBoundingBox(pos);
        if (!world.getLevel().getWorldBorder().isWithinBounds(box) || occupied(chunk.getEntities(),box)) return false;
        person.moveTo(pos.x,pos.y,pos.z,slot.yaw,0);
        person.finalizeSpawn(world,world.getCurrentDifficultyAt(foot),MobSpawnType.STRUCTURE,null);
        return world.addFreshEntity(person);
    }

    static @Nullable Vec3 standingPosition(BlockGetter world, BlockPos foot, EntityDimensions dimensions, BoundingBox clip) {
        if(!clip.isInside(foot.below()) || world.isOutsideBuildHeight(foot.below())) return null;
        var floor=world.getBlockState(foot.below());
        if (!floor.isFaceSturdy(world,foot.below(),Direction.UP) || !floor.getFluidState().isEmpty()
                || floor.is(Blocks.FARMLAND) || floor.is(Blocks.MAGMA_BLOCK) || floor.is(Blocks.CACTUS) || floor.is(BlockTags.CAMPFIRES)) return null;
        var at=world.getBlockState(foot);
        double cover=at.is(BlockTags.WOOL_CARPETS) ? at.getCollisionShape(world,foot).max(Direction.Axis.Y) : 0;
        Vec3 pos=Vec3.atBottomCenterOf(foot).add(0,cover,0);
        var box=dimensions.makeBoundingBox(pos);
        if(!clip.isInside(BlockPos.containing(box.minX,box.minY,box.minZ))
                || !clip.isInside(BlockPos.containing(Math.nextDown(box.maxX),Math.nextDown(box.maxY),Math.nextDown(box.maxZ)))) return null;
        var body=Shapes.create(box);
        for(int y=foot.getY();y<box.maxY;y++) {
            var cell=new BlockPos(foot.getX(),y,foot.getZ());
            var state=world.getBlockState(cell);
            if(!state.getFluidState().isEmpty() || state.is(BlockTags.FIRE) || state.is(Blocks.POWDER_SNOW)
                    || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.WITHER_ROSE) || state.is(Blocks.NETHER_PORTAL)
                    || state.is(Blocks.END_PORTAL) || state.is(BlockTags.CROPS) || state.is(BlockTags.DOORS) || state.is(BlockTags.FENCE_GATES)
                    || Shapes.joinIsNotEmpty(body,state.getCollisionShape(world,cell).move(cell.getX(),cell.getY(),cell.getZ()),BooleanOp.AND)) return null;
        }
        return pos;
    }

    private static boolean occupied(List<CompoundTag> entities,AABB body) {
        for(var tag:entities) {
            var id=ResourceLocation.tryParse(tag.getString("id"));
            var p=tag.getList("Pos",Tag.TAG_DOUBLE);
            if(id==null || p.size()!=3) continue;
            var type=BuiltInRegistries.ENTITY_TYPE.getOptional(id);
            if(type.isPresent() && body.intersects(type.get().getDimensions().makeBoundingBox(p.getDouble(0),p.getDouble(1),p.getDouble(2))))return true;
        }
        return false;
    }

    private BuenaTownsfolk() {}
}
