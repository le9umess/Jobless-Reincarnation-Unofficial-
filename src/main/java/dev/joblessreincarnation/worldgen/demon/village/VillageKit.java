package dev.joblessreincarnation.worldgen.demon.village;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.Reader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Immutable, decoded on the server before island generation. No level or registry lookup. */
record VillageKit(Map<Character,String> palette, List<House> houses, List<Cell> field, List<List<Cell>> lamps) {
    record Point(int x, int y, int z) {}
    record Cell(int x, int y, int z, char material) {}
    record House(int rx, int rz, int door, List<Cell> shell, List<Cell> bank, List<Point> stand) {}

    static VillageKit read(Reader input) {
        JsonObject doc = JsonParser.parseReader(input).getAsJsonObject();
        if (doc.get("format").getAsInt() != 1) throw new IllegalArgumentException("Unknown Migurd kit");
        Map<Character,String> palette = new LinkedHashMap<>();
        doc.getAsJsonObject("palette").entrySet().forEach(e -> {
            if (e.getKey().length() != 1) throw new IllegalArgumentException("Invalid village symbol");
            palette.put(e.getKey().charAt(0), e.getValue().getAsString());
        });
        if (!"minecraft:air".equals(palette.get('.'))) throw new IllegalArgumentException("Missing carved air");
        JsonObject pieces = doc.getAsJsonObject("pieces");
        List<House> houses = new ArrayList<>();
        for (String name : List.of("house_large", "house_medium", "house_small")) {
            JsonObject piece = pieces.getAsJsonObject(name);
            JsonArray high = piece.getAsJsonArray("box").get(1).getAsJsonArray();
            int rx = number(high, 0), rz = number(high, 2), door = number(piece.getAsJsonArray("door"), 2);
            if (rx < 4 || rz < 4 || rx > 9 || rz > 8 || door < 1 || door >= rz)
                throw new IllegalArgumentException("Invalid shell bounds");
            for (var entry : piece.getAsJsonArray("variants")) {
                JsonObject variant = entry.getAsJsonObject();
                int hand = variant.get("mirror").getAsBoolean() ? -1 : 1;
                List<Cell> shell = unpack(piece, variant, hand, palette);
                List<Cell> bank = unpack(piece.getAsJsonArray("bank"), null, hand, palette);
                List<Point> stand = new ArrayList<>();
                for (var row : piece.getAsJsonArray("stand")) {
                    JsonArray r = row.getAsJsonArray();
                    for (int x = number(r,1); x <= number(r,2); x++)
                        stand.add(new Point(x*hand, 1, number(r,0)));
                }
                houses.add(new House(rx, rz, door, shell, bank, List.copyOf(stand)));
            }
        }
        List<Cell> field = new ArrayList<>();
        for (var v : pieces.getAsJsonObject("slope_field").getAsJsonArray("variants")
                .get(0).getAsJsonObject().getAsJsonArray("follow")) {
            JsonArray r = v.getAsJsonArray();
            if (number(r,2) != 0 || number(r,3) != 0) throw new IllegalArgumentException("Field must follow surface");
            String s = r.get(4).getAsString();
            for (int j = 0; j < s.length(); j++) field.add(new Cell(number(r,0),j,number(r,1),s.charAt(j)));
        }
        JsonObject light = pieces.getAsJsonObject("way_lamp");
        List<List<Cell>> lamps = new ArrayList<>();
        for (var v : light.getAsJsonArray("variants")) lamps.add(unpack(light,v.getAsJsonObject(),1,palette));
        if (houses.size()!=12 || lamps.size()!=2 || field.stream().filter(c -> c.y == 0).count()!=121)
            throw new IllegalArgumentException("Incomplete village kit");
        return new VillageKit(Map.copyOf(palette), List.copyOf(houses), List.copyOf(field), List.copyOf(lamps));
    }

    private static int number(JsonArray r,int i) { return r.get(i).getAsInt(); }

    private static List<Cell> unpack(JsonObject piece,JsonObject variant,int hand,Map<Character,String> palette) {
        return unpack(piece.getAsJsonArray("columns"),variant.getAsJsonArray("patch"),hand,palette);
    }

    private static List<Cell> unpack(JsonArray base,JsonArray delta,int hand,Map<Character,String> palette) {
        Map<Point,Character> map = new LinkedHashMap<>();
        decode(base,map,hand,palette);
        if (delta != null) decode(delta,map,hand,palette);
        List<Cell> result = new ArrayList<>();
        map.forEach((p,c) -> result.add(new Cell(p.x,p.y,p.z,c)));
        return List.copyOf(result);
    }

    private static void decode(JsonArray columns,Map<Point,Character> out,int hand,Map<Character,String> palette) {
        for (var col : columns) {
            JsonArray r = col.getAsJsonArray();
            int x = hand*number(r,0), z = number(r,1), base = number(r,2);
            String s = r.get(3).getAsString();
            for (int i = 0; i < s.length(); i++) {
                char code = s.charAt(i);
                if (code == '_') continue;
                if (!palette.containsKey(code) || Math.abs(x)>9 || Math.abs(z)>8 || base+i < -2 || base+i > 9)
                    throw new IllegalArgumentException("Invalid Migurd column");
                out.put(new Point(x,base+i,z),code);
            }
        }
    }
}
