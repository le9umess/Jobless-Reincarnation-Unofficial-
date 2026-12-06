package dev.joblessreincarnation.worldgen.region;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

/** Positions for one established region instance. The owning content chooses where and how
 * many instances to keep. Landmark lookup never creates terrain, residents or a player spawn. */
public record RegionLandmarks(ResourceLocation kind,long fingerprint,Map<String,BlockPos> points) {
    public RegionLandmarks {
        var copy=new HashMap<String,BlockPos>();
        points.forEach((name,pos)->copy.put(name,pos.immutable()));
        points=Map.copyOf(copy);
    }
    public BlockPos at(String name) {
        var value=points.get(name);
        if(value==null)throw new IllegalArgumentException("Missing landmark "+name+" in "+kind);
        return value;
    }
    public CompoundTag save() {
        var tag=new CompoundTag(); tag.putInt("format",1);tag.putString("kind",kind.toString());tag.putLong("fingerprint",fingerprint);
        var values=new CompoundTag();points.forEach((k,p)->values.putLong(k,p.asLong())); tag.put("points",values);return tag;
    }
    public static RegionLandmarks load(CompoundTag tag) {
        if(tag.getInt("format")!=1 || !tag.contains("fingerprint",Tag.TAG_LONG) || !tag.contains("points",Tag.TAG_COMPOUND))
            throw new IllegalArgumentException("Unreadable region landmarks");
        var values=tag.getCompound("points"); var points=new HashMap<String,BlockPos>();
        for(String k:values.getAllKeys()){
            if(!values.contains(k,Tag.TAG_LONG)) throw new IllegalArgumentException("Invalid landmark "+k);
            points.put(k,BlockPos.of(values.getLong(k)));
        }
        return new RegionLandmarks(ResourceLocation.parse(tag.getString("kind")),tag.getLong("fingerprint"),points);
    }
}
