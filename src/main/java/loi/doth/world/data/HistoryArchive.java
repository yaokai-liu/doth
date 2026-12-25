package loi.doth.world.data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

public class HistoryArchive {
    private final long worldSeed;
    private final Map<String, Long> subSeeds;
    private final List<Geography> regions;
    private final List<Polity> polities;
    private final List<Culture> cultures;
    private final List<Figure> figures;
    private final List<Monument> monuments;

    public HistoryArchive(long worldSeed) {
        this.worldSeed = worldSeed;
        this.subSeeds = new HashMap<>();
        this.regions = new ArrayList<>();
        this.polities = new ArrayList<>();
        this.cultures = new ArrayList<>();
        this.figures = new ArrayList<>();
        this.monuments = new ArrayList<>();
    }

    public long getWorldSeed() { return worldSeed; }
    public Map<String, Long> getSubSeeds() { return subSeeds; }
    public List<Geography> getRegions() { return regions; }
    public List<Polity> getPolities() { return polities; }
    public List<Culture> getCultures() { return cultures; }
    public List<Figure> getFigures() { return figures; }
    public List<Monument> getMonuments() { return monuments; }
}
