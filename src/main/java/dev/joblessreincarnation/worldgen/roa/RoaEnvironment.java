package dev.joblessreincarnation.worldgen.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import dev.joblessreincarnation.worldgen.region.RegionLandmarks;
import dev.joblessreincarnation.worldgen.region.RegionSeed;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.LevelHeightAccessor;

/** Version-one placement contract. Road coordinates and gate are feet; city origin is template cell (0,0,0). */
public record RoaEnvironment(int layoutVersion, long worldSeed, UUID villageId, int villageOriginX, int villageOriginZ,
        String villageLayoutVersion, String villageLayoutHash, RegionLandmarks landmarks, int cityTemplateRevision) {
    /** Terrain, roads and actors share the 0.5.0 layout. The saved city selects its own building set. */
    public static final int VERSION = 1;
    static final String TEMPLATE_REVISION = "city_template_revision";
    static final int ORIGINAL = 1, WEST_GATE = 2;

    public RoaEnvironment {
        if (cityTemplateRevision != ORIGINAL && cityTemplateRevision != WEST_GATE)
            throw new IllegalArgumentException("Unknown Roa city template revision " + cityTemplateRevision);
    }

    /** Environments built through the original constructor must retain the original templates. */
    public RoaEnvironment(int layoutVersion, long worldSeed, UUID villageId, int villageOriginX, int villageOriginZ,
            String villageLayoutVersion, String villageLayoutHash, RegionLandmarks landmarks) {
        this(layoutVersion, worldSeed, villageId, villageOriginX, villageOriginZ,
                villageLayoutVersion, villageLayoutHash, landmarks, ORIGINAL);
    }

    public boolean westGateUpgrade() { return cityTemplateRevision == WEST_GATE; }

    boolean matchesRevision(CompoundTag receipt) {
        if (!receipt.contains(TEMPLATE_REVISION)) return cityTemplateRevision == ORIGINAL;
        return receipt.contains(TEMPLATE_REVISION, Tag.TAG_INT) && receipt.getInt(TEMPLATE_REVISION) == cityTemplateRevision;
    }

    static final List<String> ANCHORS = List.of("village_fork","west_bend","avenue_bend","west_gate","city_origin");
    private static final String BUENA_V02_HASH = "99a0f4305062cbb4c48daf3d5df9563d0d40fc514924ec76b61f76a37a9241b3";
    private static final ResourceLocation KIND = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "roa_environment_v1");

    static RoaEnvironment planV1(long worldSeed, BuenaVillagePlan village) {
        requireV1Village(village);
        // Local (24,92) is the existing junction of east_west_w and to_rawls. Its final grade is already in the village plan.
        var fork = new BlockPos(village.originX + 24, village.height(24,92) + 1, village.originZ + 92);
        long fingerprint = new RegionSeed(worldSeed).stream(KIND.toString()).nextLong();
        var random = new RegionSeed(fingerprint).stream("village_to_west_gate");

        // Leave the western side of Buena, outside the southern exam and farm corridors.
        // The final straight runs east along the authored west avenue. No segment samples live terrain.
        var westBend = fork.offset(-random.nextInt(128,161), random.nextInt(-2,3), 0);
        var avenueBend = westBend.offset(random.nextInt(-24,25), random.nextInt(-3,4), -random.nextInt(640,833));
        var gate = avenueBend.east(random.nextInt(224,321));
        var marks = new RegionLandmarks(KIND, fingerprint, Map.of(
                "village_fork", fork, "west_bend", westBend, "avenue_bend", avenueBend,
                "west_gate", gate, "city_origin", gate.offset(0,-4,-87)));
        return new RoaEnvironment(VERSION,worldSeed,village.id,village.originX,village.originZ,
                village.layoutVersion.key,village.layoutHash,marks,WEST_GATE);
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putInt("format",1);
        tag.putInt("roa_layout_version",layoutVersion);
        tag.putInt(TEMPLATE_REVISION, cityTemplateRevision);
        tag.putLong("world_seed",worldSeed);
        tag.putUUID("village",villageId);
        tag.putInt("village_origin_x",villageOriginX);
        tag.putInt("village_origin_z",villageOriginZ);
        tag.putString("village_layout_version",villageLayoutVersion);
        tag.putString("village_layout_hash",villageLayoutHash);
        tag.put("landmarks",landmarks.save());
        return tag;
    }

    private static void requireV1Village(BuenaVillagePlan village) {
        equal("unsupported Buena layout","village_layout_version",village.layoutVersion.key,BuenaVillageLayout.Version.V02.key);
        equal("unsupported Buena layout","village_layout_hash",village.layoutHash,BUENA_V02_HASH);
    }

    void verifyIdentity(long seed, BuenaVillagePlan village) {
        equal("identity mismatch","world_seed",worldSeed,seed);
        equal("identity mismatch","village UUID",villageId,village.id);
        equal("identity mismatch","village_origin_x",villageOriginX,village.originX);
        equal("identity mismatch","village_origin_z",villageOriginZ,village.originZ);
        equal("identity mismatch","village_layout_version",villageLayoutVersion,village.layoutVersion.key);
        equal("identity mismatch","village_layout_hash",villageLayoutHash,village.layoutHash);
        requireV1Village(village);
    }

    /** All tests here use the serialized v1 contract; none consult the RNG or the current village height map. */
    void verifyGeometry(LevelHeightAccessor heights) {
        for (String name : ANCHORS) {
            BlockPos pos = landmarks.at(name);
            range(name+".x",pos.getX(),-30_000_000,29_999_999);
            range(name+".z",pos.getZ(),-30_000_000,29_999_999);
            range(name+".y",pos.getY(),heights.getMinBuildHeight(),(long)heights.getMaxBuildHeight()-1);
        }
        var fork = landmarks.at("village_fork");
        var west = landmarks.at("west_bend");
        var avenue = landmarks.at("avenue_bend");
        var gate = landmarks.at("west_gate");
        var origin = landmarks.at("city_origin");
        // The saved origin is the bottom of the complete 48-block-high city.
        // Reject an impossible site before either the first terrain pass or template placement.
        range("city roof y", (long)origin.getY()+47, heights.getMinBuildHeight(), (long)heights.getMaxBuildHeight()-1);
        range("village_fork.x - village_origin_x",(long)fork.getX()-villageOriginX,24,24);
        range("village_fork.z - village_origin_z",(long)fork.getZ()-villageOriginZ,92,92);
        // Widen before subtraction, including for origin values read from untrusted NBT.
        offset("west_bend - village_fork",west,fork,-160,-128,-2,2,0,0);
        offset("avenue_bend - west_bend",avenue,west,-24,24,-3,3,-832,-640);
        offset("west_gate - avenue_bend",gate,avenue,224,320,0,0,0,0);
        offset("west_gate - city_origin",gate,origin,0,0,4,4,87,87);
    }

    private static void offset(String name, BlockPos to, BlockPos from, int minX,int maxX,int minY,int maxY,int minZ,int maxZ) {
        range(name+" (x)",(long)to.getX()-from.getX(),minX,maxX);
        range(name+" (y)",(long)to.getY()-from.getY(),minY,maxY);
        range(name+" (z)",(long)to.getZ()-from.getZ(),minZ,maxZ);
    }

    private static void range(String field, long actual, long min, long max) {
        if (actual<min || actual>max) throw new IllegalArgumentException("invalid geometry: "+field+"="+actual+", expected ["+min+","+max+"]");
    }

    private static void equal(String category,String field,Object actual,Object expected) {
        if (!actual.equals(expected)) throw new IllegalArgumentException(category+": "+field+"="+actual+", expected "+expected);
    }

    private static void field(CompoundTag tag,String key,int type) {
        if (!tag.contains(key,type)) throw new IllegalArgumentException("damaged record: "+key+" has "+
                (tag.contains(key) ? "NBT type "+tag.getTagType(key) : "no value")+", expected NBT type "+type);
    }

    static RoaEnvironment load(CompoundTag tag) {
        field(tag,"format",Tag.TAG_INT);
        equal("unknown record format","format",tag.getInt("format"),1);
        field(tag,"roa_layout_version",Tag.TAG_INT);
        equal("unknown layout version","roa_layout_version",tag.getInt("roa_layout_version"),VERSION);
        // Existing reservations may have no generated city chunks at all. A missing field
        // still pins every future slice of those worlds to the original city.
        int revision = ORIGINAL;
        if (tag.contains(TEMPLATE_REVISION)) {
            field(tag, TEMPLATE_REVISION, Tag.TAG_INT);
            revision = tag.getInt(TEMPLATE_REVISION);
        }
        field(tag,"world_seed",Tag.TAG_LONG);
        field(tag,"village",Tag.TAG_INT_ARRAY);
        equal("damaged record","village UUID array length",tag.getIntArray("village").length,4);
        field(tag,"village_origin_x",Tag.TAG_INT);
        field(tag,"village_origin_z",Tag.TAG_INT);
        field(tag,"village_layout_version",Tag.TAG_STRING);
        field(tag,"village_layout_hash",Tag.TAG_STRING);

        field(tag,"landmarks",Tag.TAG_COMPOUND);
        var marks = tag.getCompound("landmarks");
        field(marks,"format",Tag.TAG_INT);
        equal("unknown landmark format","landmarks.format",marks.getInt("format"),1);
        field(marks,"kind",Tag.TAG_STRING);
        equal("damaged record","landmarks.kind",marks.getString("kind"),KIND.toString());
        field(marks,"fingerprint",Tag.TAG_LONG);
        field(marks,"points",Tag.TAG_COMPOUND);
        var points = marks.getCompound("points");
        var known = new HashMap<String,BlockPos>();
        for (String name : ANCHORS) {
            field(points,name,Tag.TAG_LONG);
            known.put(name,BlockPos.of(points.getLong(name)));
        }
        // The SavedData owns the original compound, including any other keys.
        return new RoaEnvironment(VERSION,tag.getLong("world_seed"),tag.getUUID("village"),tag.getInt("village_origin_x"),
                tag.getInt("village_origin_z"),tag.getString("village_layout_version"),tag.getString("village_layout_hash"),
                new RegionLandmarks(KIND,marks.getLong("fingerprint"),known),revision);
    }
}
