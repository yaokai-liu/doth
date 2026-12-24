package loi.doth.history.engine.generation;

import loi.doth.history.model.data.HistoryEvent;
import loi.doth.history.model.data.Polity;
import loi.doth.history.model.data.Geography;
import loi.doth.history.model.data.Culture;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class PolityGenerator {
    private static final int MAX_ERAS = 5;

    public static Polity generatePolity(long politySeed, List<Geography> regions, Culture culture) {
        Random rand = new Random(politySeed);
        
        // 从地理区域中采样生物群系作为基准
        String biomeType = "NEUTRAL";
        String livelihood = "Agrarian";
        if (regions != null && !regions.isEmpty()) {
            Geography ref = regions.get(rand.nextInt(regions.size()));
            biomeType = ref.getBiomeType();
            if (biomeType.contains("Ice") || biomeType.contains("Tundra")) livelihood = "Ice-Harvesters";
            else if (biomeType.contains("Desert")) livelihood = "Desert-Trade";
            else if (biomeType.contains("Ocean") || biomeType.contains("Swamp")) livelihood = "Maritime";
            else if (biomeType.contains("Mountain")) livelihood = "Deep-Miners";
        }
        
        // 核心逻辑：国家名称基于文化，但 ID 保持独立
        String nameKey = "polity_" + rand.nextInt(1000000);
        String finalCultureName = culture.name();
        
        // 创建 Polity 对象
        // 构造函数顺序: nameKey, cultureName, baseName, livelihood, biomeType, seed
        Polity polity = new Polity(nameKey, finalCultureName, biomeType, livelihood, biomeType, politySeed);
        
        // 初始领土分配
        int initialSize = 1 + rand.nextInt(2);
        if (regions != null && !regions.isEmpty()) {
            for (int i = 0; i < initialSize; i++) {
                String regionId = regions.get(rand.nextInt(regions.size())).getRegionId();
                if (!polity.getTerritories().contains(regionId)) {
                    polity.getTerritories().add(regionId);
                }
            }
        }
        
        // 模拟历史纪元
        for (int era = 0; era < MAX_ERAS; era++) {
            double chance = rand.nextDouble();
            String eventType = "Stability";
            String desc = "The kingdom remained stable during Era " + era;
            
            if (chance < 0.1) {
                eventType = "Collapse";
                desc = "A catastrophic drought caused the collapse of " + polity.getNameKey() + " in Era " + era;
                if (!polity.getTerritories().isEmpty()) {
                    polity.getTerritories().removeFirst();
                }
            } else if (chance < 0.3) {
                eventType = "Expansion";
                desc = polity.getNameKey() + " expanded its borders significantly in Era " + era;
                if (regions != null && !regions.isEmpty()) {
                    String newRegionId = regions.get(rand.nextInt(regions.size())).getRegionId();
                    if (!polity.getTerritories().contains(newRegionId)) {
                        polity.getTerritories().add(newRegionId);
                    }
                }
            } else if (chance < 0.4) {
                eventType = "Migration";
                desc = "A large group of " + biomeType + " people migrated north in Era " + era;
            }
            
            polity.getHistory().add(new HistoryEvent(era, desc, eventType, "F-" + rand.nextInt(1000)));
        }
        
        return polity;
    }
}