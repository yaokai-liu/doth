package loi.doth.world.engine.generation;

import loi.doth.config.MonumentGenConfig;
import loi.doth.world.data.Monument;
import loi.doth.world.data.MonumentState;
import loi.doth.world.data.Polity;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class MonumentGenerator {

    public static List<Monument> generateMonuments(
            long seed,
            Polity polity,
            MonumentGenConfig config
    ) {
        Random rand = new Random(seed);
        List<Monument> monuments = new ArrayList<>();

        int countSpan = config.maxMonuments - config.minMonuments + 1;
        int count = config.minMonuments + rand.nextInt(countSpan);

        for (int i = 0; i < count; i++) {
            String siteId = "S-" + rand.nextInt(10000);
            String nameKey = "monument_" + rand.nextInt(1000000);

            List<MonumentState> eraStates = new ArrayList<>();

            for (int era = 0; era < config.eras; era++) {
                String ownerPolityId = polity.getNameKey();

                if (era < config.ancientEraCutoff && rand.nextDouble() < config.ancientOwnerChance) {
                    ownerPolityId = "Ancient-" + rand.nextInt(1000);
                }

                String monumentType = config.monumentTypes.get(rand.nextInt(config.monumentTypes.size()));
                String description = "A " + monumentType + " from the era of " + ownerPolityId + " (Era " + era + ")";
                String difficulty = config.difficulties.get(rand.nextInt(config.difficulties.size()));

                eraStates.add(new MonumentState(
                        era,
                        ownerPolityId,
                        description,
                        monumentType,
                        difficulty
                ));
            }

            monuments.add(new Monument(
                    siteId,
                    nameKey,
                    eraStates
            ));
        }

        return monuments;
    }
}
