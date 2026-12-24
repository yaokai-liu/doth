package loi.doth.history.engine.generation;

import loi.doth.history.model.data.Dungeon;
import loi.doth.history.model.data.DungeonState;
import loi.doth.history.model.data.Polity;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class DungeonGenerator {
    private static final String[] DUNGEON_TYPES = {"Ancient Tomb", "Forgotten Temple", "Ruined Fortress", "Sunken Citadel", "Crystal Cave"};
    private static final String[] DIFFICULTIES = {"Easy", "Medium", "Hard", "Expert"};
    private static final int MAX_ERAS = 5;

    public static List<Dungeon> generateDungeons(long seed, Polity polity) {
        Random rand = new Random(seed);
        List<Dungeon> dungeons = new ArrayList<>();
        
        // Generate 1-3 dungeons per polity
        int count = 1 + rand.nextInt(3);
        for (int i = 0; i < count; i++) {
            String siteId = "S-" + rand.nextInt(10000);
            String nameKey = "dungeon_" + rand.nextInt(1000000);
            
            List<DungeonState> eraStates = new ArrayList<>();
            
            // Generate states for MAX_ERAS
            for (int era = 0; era < MAX_ERAS; era++) {
                // Determine owner for this era
                String ownerPolityId = polity.getNameKey();
                
                // Simple logic: if it's an old era, maybe someone else owned it
                if (era < 2 && rand.nextDouble() < 0.3) {
                    ownerPolityId = "Ancient-" + rand.nextInt(1000);
                }

                String dungeonType = DUNGEON_TYPES[rand.nextInt(DUNGEON_TYPES.length)];
                String description = "A " + dungeonType + " from the era of " + ownerPolityId + " (Era " + era + ")";
                String difficulty = DIFFICULTIES[rand.nextInt(DIFFICULTIES.length)];
                
                eraStates.add(new DungeonState(
                    era,
                    ownerPolityId,
                    description,
                    dungeonType,
                    difficulty
                ));
            }
            
            dungeons.add(new Dungeon(
                siteId,
                nameKey,
                eraStates
            ));
        }
        
        return dungeons;
    }
}