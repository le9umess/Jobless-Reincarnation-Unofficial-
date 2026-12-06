package dev.joblessreincarnation.client.npc;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.joblessreincarnation.npc.TownsfolkEntity.Role;
import dev.joblessreincarnation.npc.TownsfolkEntity.Variant;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.*;
import java.util.jar.JarFile;
import javax.imageio.ImageIO;
import net.minecraft.resources.ResourceLocation;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.asset.JsonAssetLoader;
import yesman.epicfight.api.client.model.Mesh;
import yesman.epicfight.api.model.Armature;

/** CPU-only checks on the ordinary JAR, original EF biped rig, and both mesh coordinate frames. */
public final class TownsfolkRenderChecks {
    private record Vertex(float x,float y,float z,float u,float v) {}
    private static final class Capture implements VertexConsumer {
        final List<Vertex> vertices=new ArrayList<>();
        float x,y,z;
        public VertexConsumer addVertex(float x,float y,float z){this.x=x;this.y=y;this.z=z;return this;}
        public VertexConsumer setUv(float u,float v){vertices.add(new Vertex(x,y,z,u,v));return this;}
        public VertexConsumer setColor(int r,int g,int b,int a){return this;}
        public VertexConsumer setUv1(int u,int v){return this;}
        public VertexConsumer setUv2(int u,int v){return this;}
        public VertexConsumer setNormal(float x,float y,float z){return this;}
    }

    private static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    private static InputStream open(JarFile jar,String path)throws Exception {
        var entry=jar.getJarEntry(path);require(entry!=null,path);return jar.getInputStream(entry);
    }
    private static double[] bounds(Capture capture,BufferedImage atlas) {
        double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
        var vs=capture.vertices;
        require(!vs.isEmpty() && vs.size()%3==0,"native triangle stream");
        for(int i=0;i<vs.size();i+=3) {
            var a=vs.get(i);var b=vs.get(i+1);var c=vs.get(i+2);
            int u=Math.clamp((int)((a.u+b.u+c.u)/3*atlas.getWidth()),0,atlas.getWidth()-1);
            int v=Math.clamp((int)((a.v+b.v+c.v)/3*atlas.getHeight()),0,atlas.getHeight()-1);
            if((atlas.getRGB(u,v)>>>24)==0)continue;
            min=Math.min(min,Math.min(a.y,Math.min(b.y,c.y)));
            max=Math.max(max,Math.max(a.y,Math.max(b.y,c.y)));
        }
        return new double[]{min,max};
    }
    public static void main(String[] args)throws Exception {
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        try(var product=new JarFile(args[0]);var epic=new JarFile(args[1]);
            var biped=open(epic,"assets/epicfight/animmodels/entity/biped.json")) {
            var rig=new JsonAssetLoader(biped,ResourceLocation.parse("epicfight:animmodels/entity/biped.json")).loadArmature(Armature::new);
            rig.setPose(new Pose());
            for(var role:Role.values()){
                var provider=TownsfolkLook.mesh(role);
                float scale=TownsfolkLook.meshScale(role);
                require(scale==switch(role){case CHILD -> .65f;case WOMAN -> 1f;case MAN, GUARD_TRAVELER -> 1.08f;},"role scale");
                var id=provider.registryName();require(id.toString().equals("jobless_reincarnation:entity/townsfolk/"+role.id()),"role mesh ID");
                try(var in=open(product,"assets/"+id.getNamespace()+"/animmodels/"+id.getPath()+".json")){
                    var mesh=provider.jsonLoader().apply(new JsonAssetLoader(in,id));
                    var ef=new Capture();var efStack=new PoseStack();efStack.scale(scale,scale,scale);
                    mesh.initialize();
                    // EF's high-level posed draw allocates OpenGL buffers even on its CPU path. Inspect the real
                    // skinning kernel independently, then emit the bind-pose triangles to a headless consumer.
                    String meshFile="assets/"+id.getNamespace()+"/animmodels/"+id.getPath()+".json";
                    com.google.gson.JsonObject verts;
                    try(var raw=open(product,meshFile)){
                        verts=com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(raw,java.nio.charset.StandardCharsets.UTF_8))
                                .getAsJsonObject().getAsJsonObject("vertices");
                        verifySkinning(mesh,rig,verts);
                    }
                    mesh.draw(efStack,ef,Mesh.DrawingFunction.NEW_ENTITY,15728880,1,1,1,1,0);
                    var nativeVertices=new Capture();var vanilla=new PoseStack();
                    vanilla.scale(-1,-1,1);vanilla.scale(scale,scale,scale);vanilla.translate(0,-1.501F,0);
                    TownsfolkBodyModel.drawAtFeet(vanilla,nativeVertices,15728880,0,-1,mesh,null);
                    require(ef.vertices.size()==nativeVertices.vertices.size(),"triangle count in both frames");
                    for(int i=0;i<ef.vertices.size();i++){
                        var a=ef.vertices.get(i);var b=nativeVertices.vertices.get(i);
                        require(Math.abs(a.x-b.x)+Math.abs(a.y-b.y)+Math.abs(a.z-b.z)<.00001 && a.u==b.u && a.v==b.v,"same world-space vertex and UV");
                    }
                    for(var variant:Variant.values()){
                        var skin=TownsfolkLook.skin(role,variant);
                        require(skin.getPath().equals("textures/entity/townsfolk/"+role.id()+"_"+variant.id()+".png"),"variant skin");
                        try(var image=open(product,"assets/"+skin.getNamespace()+"/"+skin.getPath())){
                            var atlas=ImageIO.read(image);require(atlas.getWidth()==256&&atlas.getHeight()==128,"atlas size");
                            var size=bounds(nativeVertices,atlas);
                            double expected=switch(role){
                                case MAN -> variant==Variant.A?1.9287504:1.93374972;
                                case GUARD_TRAVELER -> variant==Variant.A?1.9212498:1.9693746;
                                case WOMAN -> 1.7475;
                                case CHILD -> 1.2070175;
                            };
                            require(Math.abs(size[0])<.00001 && Math.abs(size[1]-expected)<.00002,"rest sole/top "+role+"/"+variant+" "+Arrays.toString(size));
                            double width=faceWidth(mesh,rig,verts,atlas,role,scale);
                            if(role==Role.CHILD) require(Math.abs(width-.3667222)<.00001,"child head-118 face width");
                            if(role==Role.MAN||role==Role.GUARD_TRAVELER) require(Math.abs(width-.44375)<.00001,"male head inverse compensation");
                            System.out.printf(Locale.ROOT,"%s/%s scale=%.2f foot=%.6f top=%.6f face=%.6f triangles=%d%n",role.id(),variant.id(),scale,size[0],size[1],width,ef.vertices.size()/3);
                        }
                    }
                }
            }
            System.out.println("PASS eight approved looks and four role meshes");
        }
    }
    private static double faceWidth(yesman.epicfight.client.mesh.HumanoidMesh mesh,Armature rig,com.google.gson.JsonObject verts,
                                    BufferedImage atlas,Role role,float scale){
        var indices=verts.getAsJsonObject("parts").getAsJsonObject("head").getAsJsonArray("array");
        var uv=verts.getAsJsonObject("uvs").getAsJsonArray("array");
        var bind=rig.getPoseAsTransformMatrix(new Pose(),true);
        var point=new org.joml.Vector4f();
        double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
        // Compare only visible triangles of the authored front-face island, excluding hats and hair.
        int left=role==Role.CHILD?144:192,top=role==Role.CHILD?0:96,side=role==Role.CHILD?16:32;
        for(int i=0;i<indices.size();i+=9){
            double u=0,v=0;
            for(int j=0;j<9;j+=3){
                int k=indices.get(i+j+1).getAsInt()*2;
                u+=uv.get(k).getAsDouble()*atlas.getWidth()/3;
                v+=uv.get(k+1).getAsDouble()*atlas.getHeight()/3;
            }
            if(u<=left||u>=left+side||v<=top||v>=top+side||(atlas.getRGB((int)u,(int)v)>>>24)==0)continue;
            for(int j=0;j<9;j+=3){
                mesh.getVertexPosition(indices.get(i+j).getAsInt(),point,bind);
                min=Math.min(min,point.x*scale);max=Math.max(max,point.x*scale);
            }
        }
        require(max>min,"front-face UV triangle sample");return max-min;
    }
    private static void verifySkinning(yesman.epicfight.client.mesh.HumanoidMesh mesh,Armature rig,com.google.gson.JsonObject vertices){
        var positions=vertices.getAsJsonObject("positions").getAsJsonArray("array");
        var indices=vertices.getAsJsonObject("parts").getAsJsonObject("head").getAsJsonArray("array");
        var head=new HashSet<Integer>();
        for(int i=0;i<indices.size();i+=3) head.add(indices.get(i).getAsInt());
        rig.setPose(new Pose());
        var bind=rig.getPoseAsTransformMatrix(new Pose(),true);
        var turn=new Pose();
        turn.putJointData("Head",yesman.epicfight.api.animation.JointTransform.rotation(new org.joml.Quaternionf().rotateY(.25f)));
        var look=rig.getPoseAsTransformMatrix(turn,true);
        var neutral=new org.joml.Vector4f();var posed=new org.joml.Vector4f();
        int moved=0;
        for(int i=0;i<positions.size()/3;i++){
            mesh.getVertexPosition(i,neutral,bind);mesh.getVertexPosition(i,posed,look);
            require(Math.abs(neutral.y-positions.get(i*3+2).getAsFloat())<.0003,"EF bind frame matches author Y-up conversion");
            if(neutral.distance(posed)>.0001f){require(head.contains(i),"head pose displaced the body");moved++;}
        }
        require(moved>0,"head responds to biped pose");
    }
    private TownsfolkRenderChecks(){}
}
