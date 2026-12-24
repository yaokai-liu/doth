package loi.doth.history.engine.generation;

import loi.doth.history.engine.generation.config.PolityGenConfig;
import loi.doth.history.model.data.Culture;
import loi.doth.history.model.data.Geography;
import loi.doth.history.model.data.HistoryEvent;
import loi.doth.history.model.data.Polity;

import java.util.List;
import java.util.Random;

public class PolityGenerator {
    public static Polity generatePolity(long politySeed, List<Geography> regions, Culture culture) {
        PolityGenConfig config = PolityGenConfig.loadStrict();
        return generatePolity(politySeed, regions, culture, config);
    }

    public static Polity generatePolity(
            long politySeed,
            List<Geography> regions,
            Culture culture,
            PolityGenConfig config
    ) {
        Random rand = new Random(politySeed);

        String biomeType = config.fallbackBiomeType;
        if (regions != null && !regions.isEmpty()) {
            Geography ref = regions.get(rand.nextInt(regions.size()));
            biomeType = ref.getBiomeType();
        }
        String livelihood = config.resolveSubsistence(biomeType);

        String nameKey = "polity_" + rand.nextInt(1000000);
        String finalCultureName = culture.name();

        Polity polity = new Polity(nameKey, finalCultureName, biomeType, livelihood, biomeType, politySeed);

        int initialSpan = config.maxInitialRegions - config.minInitialRegions + 1;
        int initialSize = config.minInitialRegions + rand.nextInt(initialSpan);
        if (regions != null && !regions.isEmpty()) {
            for (int i = 0; i < initialSize; i++) {
                String regionId = regions.get(rand.nextInt(regions.size())).getRegionId();
                if (!polity.getTerritories().contains(regionId)) {
                    polity.getTerritories().add(regionId);
                }
            }
        }

        double collapseThreshold = config.collapseChance;
        double expansionThreshold = collapseThreshold + config.expansionChance;
        double migrationThreshold = expansionThreshold + config.migrationChance;

        for (int era = 0; era < config.eras; era++) {
            double chance = rand.nextDouble();
            String eventType = "Stability";
            String desc = "The kingdom remained stable during Era " + era;

            if (chance < collapseThreshold) {
                eventType = "Collapse";
                desc = "A catastrophic drought caused the collapse of " + polity.getNameKey() + " in Era " + era;
                if (!polity.getTerritories().isEmpty()) {
                    polity.getTerritories().removeFirst();
                }
            } else if (chance < expansionThreshold) {
                eventType = "Expansion";
                desc = polity.getNameKey() + " expanded its borders significantly in Era " + era;
                if (regions != null && !regions.isEmpty()) {
                    String newRegionId = regions.get(rand.nextInt(regions.size())).getRegionId();
                    if (!polity.getTerritories().contains(newRegionId)) {
                        polity.getTerritories().add(newRegionId);
                    }
                }
            } else if (chance < migrationThreshold) {
                eventType = "Migration";
                desc = "A large group of " + biomeType + " people migrated north in Era " + era;
            }

            polity.getHistory().add(new HistoryEvent(era, desc, eventType, "F-" + rand.nextInt(1000)));
        }

        return polity;
    }
}
