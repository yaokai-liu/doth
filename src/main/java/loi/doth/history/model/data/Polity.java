package loi.doth.history.model.data;

import java.util.ArrayList;
import java.util.List;

public class Polity {
    private final String nameKey;
    private String cultureName;
    private final String baseName;
    private final String livelihood;
    private final String biomeType;
    private final long seed;
    private final List<HistoryEvent> history;
    private final List<String> territories; // Chunk positions or grid IDs

    public Polity(String nameKey, String cultureName, String baseName, String livelihood, String biomeType, long seed) {
        this.nameKey = nameKey;
        this.cultureName = cultureName;
        this.baseName = baseName;
        this.livelihood = livelihood;
        this.biomeType = biomeType;
        this.seed = seed;
        this.history = new ArrayList<>();
        this.territories = new ArrayList<>();
    }

    public String getNameKey() { return nameKey; }
    public String getName() { return nameKey; }
    public String getCultureName() { return cultureName; }
    public void setCultureName(String cultureName) { this.cultureName = cultureName; }
    public String getBaseName() { return baseName; }
    public String getLivelihood() { return livelihood; }
    public String getBiomeType() { return biomeType; }
    public long getSeed() { return seed; }
    public List<HistoryEvent> getHistory() { return history; }
    public List<String> getTerritories() { return territories; }
}