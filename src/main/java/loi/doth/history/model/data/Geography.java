package loi.doth.history.model.data;

import java.util.ArrayList;
import java.util.List;

public class Geography {
    private final String regionId;
    private final String biomeType;
    private final List<String> resourceTags;
    private final List<String> terrainFeatures;
    private final List<String> polityOwners;

    public Geography(String regionId, String biomeType) {
        this.regionId = regionId;
        this.biomeType = biomeType;
        this.resourceTags = new ArrayList<>();
        this.terrainFeatures = new ArrayList<>();
        this.polityOwners = new ArrayList<>();
    }

    public String getRegionId() { return regionId; }
    public String getBiomeType() { return biomeType; }
    public List<String> getResourceTags() { return resourceTags; }
    public List<String> getTerrainFeatures() { return terrainFeatures; }
    public List<String> getPolityOwners() { return polityOwners; }
}
