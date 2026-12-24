package loi.doth.history.engine.generation;

import loi.doth.history.engine.generation.config.DungeonGenConfig;
import loi.doth.history.model.data.Dungeon;
import loi.doth.history.model.data.DungeonState;
import loi.doth.history.model.data.Polity;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class DungeonGenerator {
    public static List<Dungeon> generateDungeons(long seed, Polity polity) {
        DungeonGenConfig config = DungeonGenConfig.loadStrict();
        return generateDungeons(seed, polity, config);
    }

    public static List<Dungeon> generateDungeons(
            long seed,
            Polity polity,
            DungeonGenConfig config
    ) {
        Random rand = new Random(seed);
        List<Dungeon> dungeons = new ArrayList<>();

        int countSpan = config.maxDungeons - config.minDungeons + 1;
        int count = config.minDungeons + rand.nextInt(countSpan);

        for (int i = 0; i < count; i++) {
            String siteId = "S-" + rand.nextInt(10000);
            String nameKey = "dungeon_" + rand.nextInt(1000000);

            List<DungeonState> eraStates = new ArrayList<>();

            for (int era = 0; era < config.eras; era++) {
                String ownerPolityId = polity.getNameKey();

                if (era < config.ancientEraCutoff && rand.nextDouble() < config.ancientOwnerChance) {
                    ownerPolityId = "Ancient-" + rand.nextInt(1000);
                }

                String dungeonType = config.dungeonTypes.get(rand.nextInt(config.dungeonTypes.size()));
                String description = "A " + dungeonType + " from the era of " + ownerPolityId + " (Era " + era + ")";
                String difficulty = config.difficulties.get(rand.nextInt(config.difficulties.size()));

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
