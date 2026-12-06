package dev.joblessreincarnation.worldgen.region;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** Inclusive core columns and a smooth finite-width transition. Contains no placement, village or spawn policy. */
public record RegionFootprint(int minX,int minZ,int maxX,int maxZ,int transition) {
    public RegionFootprint {
        if(minX>maxX || minZ>maxZ || transition<=0) throw new IllegalArgumentException("Invalid regional bounds");
    }
    public double weight(int x,int z) {
        double dx=Math.max(0,Math.max((double)minX-x,(double)x-maxX));
        double dz=Math.max(0,Math.max((double)minZ-z,(double)z-maxZ));
        if(dx==0 && dz==0) return 1;
        double t=Math.hypot(dx,dz)/transition;
        return t>=1 ? 0 : 1-t*t*(3-2*t);
    }
    public boolean contains(ChunkPos p) {
        return minX<=p.getMinBlockX() && maxX>=p.getMaxBlockX() && minZ<=p.getMinBlockZ() && maxZ>=p.getMaxBlockZ();
    }
    public boolean intersects(BoundingBox b){return b.intersects(minX,minZ,maxX,maxZ);}
}
