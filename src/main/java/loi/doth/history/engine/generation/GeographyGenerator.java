package loi.doth.history.engine.generation;

import loi.doth.history.model.data.Geography;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class GeographyGenerator {
    private static final String[] BIOMES = {"Tundra", "Taiga", "Forest", "Plains", "Desert", "Swamp", "Ocean", "Mountains"};
    private static final String[] RESOURCE_TAGS = {"Iron", "Coal", "Copper", "Gold", "Timber", "Stone", "Water", "Salt", "Sulfur", "Mana-Crystals"};
    private static final String[] TERRAIN_FEATURES = {"Coastline", "River Valley", "Mountain Pass", "Basin", "Plateau", "Cavern System", "Hot Springs", "Dense Canopy"};

    public static List<Geography> generateGeography(long seed) {
        Random rand = new Random(seed);
        List<Geography> regions = new ArrayList<>();
        
        int regionCount = 10;
        for (int i = 0; i < regionCount; i++) {
            String biome = BIOMES[rand.nextInt(BIOMES.length)];
            
            String rootId = "geo-" + rand.nextInt(10000);
            String regionNameKey = "doth.history.geo." + rootId;
            
            Geography region = new Geography(regionNameKey, biome);
            
            // Assign resources
            int resourceCount = 1 + rand.nextInt(4);
            for (int j = 0; j < resourceCount; j++) {
                region.getResourceTags().add(RESOURCE_TAGS[rand.nextInt(RESOURCE_TAGS.length)]);
            }
            
            // Assign features
            region.getTerrainFeatures().add(TERRAIN_FEATURES[rand.nextInt(TERRAIN_FEATURES.length)]);
            regions.add(region);
        }
        
        return regions;
    }
}