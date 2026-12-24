package loi.doth.world.engine.generation;

import loi.doth.world.engine.generation.config.CultureGenConfig;
import loi.doth.world.engine.generation.config.DungeonGenConfig;
import loi.doth.world.engine.generation.config.PolityGenConfig;
import loi.doth.world.engine.generation.config.WorldSpaceConfig;
import loi.doth.world.model.data.Culture;
import loi.doth.world.model.data.Dungeon;
import loi.doth.world.model.data.DungeonState;
import loi.doth.world.model.data.Geography;
import loi.doth.world.model.data.HistoryEvent;
import loi.doth.world.model.data.Polity;
import loi.doth.world.model.data.WorldSpaceSnapshot;
import loi.doth.world.model.data.WorldSpaceSnapshot.BorderSegment;
import loi.doth.world.model.data.WorldSpaceSnapshot.Settlement;
import loi.doth.world.model.data.WorldSpaceSnapshot.SiteAnchor;
import loi.doth.world.model.data.WorldSpaceSnapshot.TerritoryField;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

public class WorldSpaceGenerator {
    private static final String WILDERNESS_ID = "__WILDERNESS__";

    @FunctionalInterface
    public interface BiomeSampler {
        String sampleBiome(double worldX, double worldY);
    }

    public record GeneratedWorldSpace(
            List<Culture> cultures,
            List<Polity> polities,
            List<Dungeon> dungeons,
            WorldSpaceSnapshot snapshot
    ) {
    }

    private record FieldAndBorders(
            TerritoryField field,
            List<BorderSegment> borders
    ) {
    }

    private static final class RegionNode {
        final Geography region;
        final double x;
        final double y;
        final double suitability;
        final double travelMultiplier;
        final List<RegionEdge> edges = new ArrayList<>();
        MutableSettlement settlement;

        RegionNode(Geography region, double x, double y, double suitability, double travelMultiplier) {
            this.region = region;
            this.x = x;
            this.y = y;
            this.suitability = suitability;
            this.travelMultiplier = travelMultiplier;
        }
    }

    private record RegionEdge(RegionNode a, RegionNode b, double cost) {
        RegionNode other(RegionNode self) {
            return self == a ? b : a;
        }
    }

    private static final class MutableSettlement {
        final String settlementId;
        final RegionNode node;
        String cultureId;
        String ownerPolityId;
        boolean active = true;

        MutableSettlement(String settlementId, RegionNode node, String cultureId, String ownerPolityId) {
            this.settlementId = settlementId;
            this.node = node;
            this.cultureId = cultureId;
            this.ownerPolityId = ownerPolityId;
        }
    }

    private static final class MutablePolity {
        final Polity polity;
        final List<MutableSettlement> settlements = new ArrayList<>();
        boolean extinct = false;

        MutablePolity(Polity polity) {
            this.polity = polity;
        }
    }

    public static GeneratedWorldSpace generate(long worldSeed, List<Geography> regions) {
        return generate(
                worldSeed,
                regions,
                WorldSpaceConfig.loadStrict(),
                CultureGenConfig.loadStrict(),
                PolityGenConfig.loadStrict(),
                DungeonGenConfig.loadStrict(),
                null
        );
    }

    public static GeneratedWorldSpace generate(
            long worldSeed,
            List<Geography> regions,
            WorldSpaceConfig spaceCfg,
            CultureGenConfig cultureCfg,
            PolityGenConfig polityCfg,
            DungeonGenConfig dungeonCfg
    ) {
        return generate(worldSeed, regions, spaceCfg, cultureCfg, polityCfg, dungeonCfg, null);
    }

    public static GeneratedWorldSpace generate(
            long worldSeed,
            List<Geography> regions,
            WorldSpaceConfig spaceCfg,
            CultureGenConfig cultureCfg,
            PolityGenConfig polityCfg,
            DungeonGenConfig dungeonCfg,
            BiomeSampler biomeSampler
    ) {
        Random rand = new Random(worldSeed);
        List<RegionNode> nodes = buildRegionNodes(rand, regions, spaceCfg);
        List<RegionEdge> edges = connectRegions(nodes, spaceCfg);

        List<Culture> cultures = new ArrayList<>();
        Map<String, Culture> culturesById = new LinkedHashMap<>();
        List<MutablePolity> polities = new ArrayList<>();
        Map<String, MutablePolity> politiesById = new LinkedHashMap<>();
        List<MutableSettlement> allSettlements = new ArrayList<>();
        List<Dungeon> dungeons = new ArrayList<>();
        List<SiteAnchor> anchors = new ArrayList<>();

        seedInitialSettlements(
                rand, nodes, spaceCfg, cultureCfg, polityCfg,
                cultures, culturesById, polities, politiesById, allSettlements
        );

        simulateEras(
                rand, nodes, edges, spaceCfg, cultureCfg, polityCfg, dungeonCfg,
                cultures, culturesById, polities, politiesById, allSettlements, dungeons, anchors
        );

        spawnWildernessNaturalSites(rand, nodes, spaceCfg, dungeonCfg, dungeons, anchors);

        List<Settlement> snapshotSettlements = allSettlements.stream()
                .map(s -> new Settlement(
                        s.settlementId,
                        s.node.region.getRegionId(),
                        s.node.x,
                        s.node.y,
                        s.cultureId,
                        s.ownerPolityId,
                        s.active
                ))
                .toList();

        FieldAndBorders fieldAndBorders = buildTerritoryFieldAndBorders(
                nodes, allSettlements, spaceCfg, biomeSampler
        );
        List<Polity> outPolities = polities.stream().map(mp -> mp.polity).toList();

        return new GeneratedWorldSpace(
                cultures,
                outPolities,
                dungeons,
                new WorldSpaceSnapshot(
                        spaceCfg.worldExtent,
                        fieldAndBorders.field(),
                        snapshotSettlements,
                        anchors,
                        fieldAndBorders.borders()
                )
        );
    }

    private static List<RegionNode> buildRegionNodes(
            Random rand,
            List<Geography> regions,
            WorldSpaceConfig cfg
    ) {
        List<RegionNode> nodes = new ArrayList<>();
        double margin = cfg.worldExtent * 0.06;
        double span = Math.max(1.0, cfg.worldExtent - margin * 2.0);
        for (Geography region : regions) {
            double x = margin + rand.nextDouble() * span;
            double y = margin + rand.nextDouble() * span;
            double suitability = cfg.resolveSuitability(
                    region.getBiomeType(),
                    region.getResourceTags(),
                    region.getTerrainFeatures()
            );
            double travelMultiplier = cfg.resolveTravelMultiplier(region.getTerrainFeatures());
            nodes.add(new RegionNode(region, x, y, suitability, travelMultiplier));
        }
        return nodes;
    }

    private static List<RegionEdge> connectRegions(List<RegionNode> nodes, WorldSpaceConfig cfg) {
        List<RegionEdge> created = new ArrayList<>();
        Map<String, RegionEdge> seen = new HashMap<>();

        for (RegionNode src : nodes) {
            List<RegionNode> candidates = nodes.stream()
                    .filter(other -> other != src)
                    .filter(other -> dist(src.x, src.y, other.x, other.y) <= cfg.connectivity.maxEdgeDistance)
                    .sorted(Comparator.comparingDouble(other -> dist(src.x, src.y, other.x, other.y)))
                    .limit(cfg.connectivity.maxNeighborsPerRegion)
                    .toList();

            for (RegionNode dst : candidates) {
                int aIdx = nodes.indexOf(src);
                int bIdx = nodes.indexOf(dst);
                String key = Math.min(aIdx, bIdx) + ":" + Math.max(aIdx, bIdx);
                if (seen.containsKey(key)) {
                    continue;
                }
                double avgMultiplier = (src.travelMultiplier + dst.travelMultiplier) * 0.5;
                double cost = dist(src.x, src.y, dst.x, dst.y) * cfg.connectivity.defaultTravelCost * avgMultiplier;
                RegionEdge edge = new RegionEdge(src, dst, cost);
                src.edges.add(edge);
                dst.edges.add(edge);
                seen.put(key, edge);
                created.add(edge);
            }
        }
        return created;
    }

    private static void seedInitialSettlements(
            Random rand,
            List<RegionNode> nodes,
            WorldSpaceConfig spaceCfg,
            CultureGenConfig cultureCfg,
            PolityGenConfig polityCfg,
            List<Culture> cultures,
            Map<String, Culture> culturesById,
            List<MutablePolity> polities,
            Map<String, MutablePolity> politiesById,
            List<MutableSettlement> allSettlements
    ) {
        int min = spaceCfg.settlements.minInitialSettlements;
        int max = spaceCfg.settlements.maxInitialSettlements;
        int target = min + rand.nextInt(max - min + 1);

        List<RegionNode> ranked = nodes.stream()
                .filter(n -> n.suitability >= spaceCfg.settlements.minSuitability)
                .sorted(Comparator.comparingDouble((RegionNode n) -> n.suitability).reversed())
                .toList();

        List<RegionNode> chosen = new ArrayList<>();
        for (RegionNode candidate : ranked) {
            if (chosen.size() >= target) {
                break;
            }
            boolean farEnough = chosen.stream()
                    .allMatch(existing -> dist(existing.x, existing.y, candidate.x, candidate.y)
                            >= spaceCfg.settlements.minSpacing);
            if (farEnough) {
                chosen.add(candidate);
            }
        }

        if (chosen.size() < min) {
            List<RegionNode> fallbackRanked = nodes.stream()
                    .filter(n -> !chosen.contains(n))
                    .filter(n -> !"Ocean".equalsIgnoreCase(n.region.getBiomeType()))
                    .sorted(Comparator.comparingDouble((RegionNode n) -> n.suitability).reversed())
                    .toList();
            for (RegionNode candidate : fallbackRanked) {
                if (chosen.size() >= min) {
                    break;
                }
                chosen.add(candidate);
            }
        }

        for (int i = 0; i < chosen.size(); i++) {
            RegionNode node = chosen.get(i);
            long localSeed = rand.nextLong();
            Culture culture = CultureGenerator.generateCulture(List.of(node.region), localSeed, cultureCfg);
            cultures.add(culture);
            culturesById.put(culture.name(), culture);

            String biome = node.region.getBiomeType();
            String livelihood = polityCfg.resolveSubsistence(biome);
            String polityKey = "polity_" + Math.abs(rand.nextInt(1_000_000));
            Polity polity = new Polity(polityKey, culture.name(), biome, livelihood, biome, localSeed);
            polity.getTerritories().add(node.region.getRegionId());

            MutableSettlement settlement = new MutableSettlement(
                    "ST-" + (i + 1), node, culture.name(), polityKey
            );
            node.settlement = settlement;
            allSettlements.add(settlement);

            MutablePolity mp = new MutablePolity(polity);
            mp.settlements.add(settlement);
            polities.add(mp);
            politiesById.put(polityKey, mp);
        }
    }

    private static void simulateEras(
            Random rand,
            List<RegionNode> nodes,
            List<RegionEdge> edges,
            WorldSpaceConfig spaceCfg,
            CultureGenConfig cultureCfg,
            PolityGenConfig polityCfg,
            DungeonGenConfig dungeonCfg,
            List<Culture> cultures,
            Map<String, Culture> culturesById,
            List<MutablePolity> polities,
            Map<String, MutablePolity> politiesById,
            List<MutableSettlement> allSettlements,
            List<Dungeon> dungeons,
            List<SiteAnchor> anchors
    ) {
        double collapseCutoff = polityCfg.collapseChance;
        double expansionCutoff = collapseCutoff + polityCfg.expansionChance;

        for (int era = 0; era < polityCfg.eras; era++) {
            for (MutablePolity mp : polities) {
                if (mp.extinct) {
                    continue;
                }
                List<MutableSettlement> active = mp.settlements.stream().filter(s -> s.active).toList();
                if (active.isEmpty()) {
                    mp.extinct = true;
                    continue;
                }

                double roll = rand.nextDouble();
                if (roll < collapseCutoff) {
                    MutableSettlement lost = active.get(rand.nextInt(active.size()));
                    lost.active = false;
                    lost.node.settlement = null;
                    mp.polity.getTerritories().remove(lost.node.region.getRegionId());

                    String eventId = "EV-" + era + "-" + rand.nextInt(10_000);
                    mp.polity.getHistory().add(new HistoryEvent(
                            era, "Settlement " + lost.settlementId + " collapsed in Era " + era, "Collapse", eventId
                    ));

                    if (rand.nextDouble() < spaceCfg.ruins.settlementCollapseRuinChance) {
                        addRuin(rand, era, mp.polity.getNameKey(), "SETTLEMENT_RUIN",
                                lost.node.x, lost.node.y, eventId, dungeonCfg, dungeons, anchors);
                    }

                    if (mp.settlements.stream().noneMatch(s -> s.active)) {
                        if (!tryMigrate(rand, era, mp, lost, nodes, spaceCfg, allSettlements, dungeonCfg, dungeons, anchors)) {
                            mp.extinct = true;
                            mp.polity.getHistory().add(new HistoryEvent(
                                    era, mp.polity.getNameKey() + " went extinct in Era " + era, "Extinction", eventId
                            ));
                        }
                    }
                } else if (roll < expansionCutoff) {
                    MutableSettlement origin = active.get(rand.nextInt(active.size()));
                    RegionEdge chosenEdge = pickUnclaimedNeighborEdge(rand, origin.node, spaceCfg);
                    if (chosenEdge != null) {
                        RegionNode target = chosenEdge.other(origin.node);
                        String cultureId = origin.cultureId;
                        if (chosenEdge.cost >= spaceCfg.interaction.cultureDivergenceCost) {
                            Culture branched = CultureGenerator.generateCulture(
                                    List.of(target.region), rand.nextLong(), cultureCfg
                            );
                            cultures.add(branched);
                            culturesById.put(branched.name(), branched);
                            cultureId = branched.name();
                        }
                        MutableSettlement created = new MutableSettlement(
                                "ST-" + (allSettlements.size() + 1), target, cultureId, mp.polity.getNameKey()
                        );
                        target.settlement = created;
                        allSettlements.add(created);
                        mp.settlements.add(created);
                        if (!mp.polity.getTerritories().contains(target.region.getRegionId())) {
                            mp.polity.getTerritories().add(target.region.getRegionId());
                        }
                        mp.polity.getHistory().add(new HistoryEvent(
                                era, mp.polity.getNameKey() + " settled " + target.region.getRegionId(),
                                "Expansion", "EV-" + era + "-" + rand.nextInt(10_000)
                        ));
                    }
                }
            }

            for (RegionEdge edge : edges) {
                MutableSettlement sa = edge.a().settlement;
                MutableSettlement sb = edge.b().settlement;
                if (sa == null || sb == null || !sa.active || !sb.active) {
                    continue;
                }
                if (sa.ownerPolityId.equals(sb.ownerPolityId)) {
                    continue;
                }
                MutablePolity pa = politiesById.get(sa.ownerPolityId);
                MutablePolity pb = politiesById.get(sb.ownerPolityId);
                if (pa == null || pb == null || pa.extinct || pb.extinct) {
                    continue;
                }

                double interact = rand.nextDouble();
                String eventId = "INT-" + era + "-" + rand.nextInt(10_000);
                if (interact < spaceCfg.interaction.exchangeChance) {
                    if (rand.nextBoolean()) {
                        sb.cultureId = sa.cultureId;
                    }
                    pa.polity.getHistory().add(new HistoryEvent(
                            era, "Cultural exchange with " + pb.polity.getNameKey(), "Exchange", eventId
                    ));
                    pb.polity.getHistory().add(new HistoryEvent(
                            era, "Cultural exchange with " + pa.polity.getNameKey(), "Exchange", eventId
                    ));
                } else if (interact < spaceCfg.interaction.exchangeChance + spaceCfg.interaction.conflictChance) {
                    MutablePolity winner = rand.nextBoolean() ? pa : pb;
                    MutablePolity loser = winner == pa ? pb : pa;
                    MutableSettlement prize = winner == pa ? sb : sa;

                    loser.settlements.remove(prize);
                    loser.polity.getTerritories().remove(prize.node.region.getRegionId());
                    prize.ownerPolityId = winner.polity.getNameKey();
                    winner.settlements.add(prize);
                    if (!winner.polity.getTerritories().contains(prize.node.region.getRegionId())) {
                        winner.polity.getTerritories().add(prize.node.region.getRegionId());
                    }

                    winner.polity.getHistory().add(new HistoryEvent(
                            era, "Won border conflict against " + loser.polity.getNameKey(), "Conflict", eventId
                    ));
                    loser.polity.getHistory().add(new HistoryEvent(
                            era, "Lost " + prize.settlementId + " to " + winner.polity.getNameKey(), "Conflict", eventId
                    ));

                    double midX = (edge.a().x + edge.b().x) * 0.5;
                    double midY = (edge.a().y + edge.b().y) * 0.5;
                    if (rand.nextDouble() < spaceCfg.ruins.wildernessBattlefieldChance
                            && hasRuinSpacing(midX, midY, anchors, spaceCfg.ruins.minWildernessRuinSpacing)) {
                        addRuin(rand, era, winner.polity.getNameKey(), "WILDERNESS_BATTLEFIELD",
                                midX, midY, eventId, dungeonCfg, dungeons, anchors);
                    }
                }
            }
        }
    }

    private static boolean tryMigrate(
            Random rand,
            int era,
            MutablePolity mp,
            MutableSettlement from,
            List<RegionNode> nodes,
            WorldSpaceConfig spaceCfg,
            List<MutableSettlement> allSettlements,
            DungeonGenConfig dungeonCfg,
            List<Dungeon> dungeons,
            List<SiteAnchor> anchors
    ) {
        if (rand.nextDouble() >= spaceCfg.interaction.migrationOnCollapseChance) {
            return false;
        }
        List<RegionNode> destinations = nodes.stream()
                .filter(n -> n.settlement == null && n.suitability >= spaceCfg.settlements.minSuitability)
                .sorted(Comparator.comparingDouble(n -> dist(from.node.x, from.node.y, n.x, n.y)))
                .toList();
        if (destinations.isEmpty()) {
            return false;
        }
        RegionNode target = destinations.getFirst();
        String eventId = "MIG-" + era + "-" + rand.nextInt(10_000);
        MutableSettlement rebuilt = new MutableSettlement(
                "ST-" + (allSettlements.size() + 1), target, from.cultureId, mp.polity.getNameKey()
        );
        target.settlement = rebuilt;
        allSettlements.add(rebuilt);
        mp.settlements.add(rebuilt);
        mp.polity.getTerritories().add(target.region.getRegionId());
        mp.polity.getHistory().add(new HistoryEvent(
                era, mp.polity.getNameKey() + " migrated to " + target.region.getRegionId(), "Migration", eventId
        ));

        double midX = (from.node.x + target.x) * 0.5;
        double midY = (from.node.y + target.y) * 0.5;
        if (rand.nextDouble() < spaceCfg.ruins.wildernessMigrationCampChance
                && hasRuinSpacing(midX, midY, anchors, spaceCfg.ruins.minWildernessRuinSpacing)) {
            addRuin(rand, era, mp.polity.getNameKey(), "WILDERNESS_MIGRATION",
                    midX, midY, eventId, dungeonCfg, dungeons, anchors);
        }
        return true;
    }

    private static RegionEdge pickUnclaimedNeighborEdge(
            Random rand,
            RegionNode origin,
            WorldSpaceConfig spaceCfg
    ) {
        List<RegionEdge> candidates = origin.edges.stream()
                .filter(e -> {
                    RegionNode other = e.other(origin);
                    return other.settlement == null && other.suitability >= spaceCfg.settlements.minSuitability * 0.7;
                })
                .toList();
        if (candidates.isEmpty()) {
            return null;
        }
        return candidates.get(rand.nextInt(candidates.size()));
    }

    private static void spawnWildernessNaturalSites(
            Random rand,
            List<RegionNode> nodes,
            WorldSpaceConfig spaceCfg,
            DungeonGenConfig dungeonCfg,
            List<Dungeon> dungeons,
            List<SiteAnchor> anchors
    ) {
        for (RegionNode node : nodes) {
            if (node.settlement != null) {
                continue;
            }
            if (rand.nextDouble() < spaceCfg.ruins.wildernessNaturalSiteChance
                    && hasRuinSpacing(node.x, node.y, anchors, spaceCfg.ruins.minWildernessRuinSpacing)) {
                addRuin(rand, 0, "Ancient-" + Math.abs(rand.nextInt(1000)), "WILDERNESS_NATURAL",
                        node.x, node.y, "NAT-" + node.region.getRegionId(), dungeonCfg, dungeons, anchors);
            }
        }
    }

    private static void addRuin(
            Random rand,
            int originEra,
            String ownerPolityId,
            String kind,
            double x,
            double y,
            String sourceEventId,
            DungeonGenConfig dungeonCfg,
            List<Dungeon> dungeons,
            List<SiteAnchor> anchors
    ) {
        String siteId = "S-" + Math.abs(rand.nextInt(10_000));
        String nameKey = "dungeon_" + Math.abs(rand.nextInt(1_000_000));
        List<DungeonState> states = new ArrayList<>();
        for (int era = originEra; era < dungeonCfg.eras; era++) {
            String type = dungeonCfg.dungeonTypes.get(rand.nextInt(dungeonCfg.dungeonTypes.size()));
            String diff = dungeonCfg.difficulties.get(rand.nextInt(dungeonCfg.difficulties.size()));
            String desc = "A " + type + " (" + kind + ") from Era " + era + " linked to " + ownerPolityId;
            states.add(new DungeonState(era, ownerPolityId, desc, type, diff));
        }
        dungeons.add(new Dungeon(siteId, nameKey, states));
        anchors.add(new SiteAnchor(siteId, kind, x, y, sourceEventId));
    }

    private static FieldAndBorders buildTerritoryFieldAndBorders(
            List<RegionNode> nodes,
            List<MutableSettlement> allSettlements,
            WorldSpaceConfig cfg,
            BiomeSampler biomeSampler
    ) {
        List<MutableSettlement> active = allSettlements.stream().filter(s -> s.active).toList();
        int n = cfg.borders.sampleGridResolution;
        double cell = cfg.worldExtent / n;
        double scale = Math.max(1.0, cfg.worldExtent * 0.25);

        String[] polityGrid = new String[n * n];
        String[] cultureGrid = new String[n * n];
        Float[] influenceGrid = new Float[n * n];

        for (int gx = 0; gx < n; gx++) {
            double px = (gx + 0.5) * cell;
            for (int gy = 0; gy < n; gy++) {
                double py = (gy + 0.5) * cell;
                int idx = gx * n + gy;

                MutableSettlement best = null;
                double bestInfluence = 0.0;
                for (MutableSettlement s : active) {
                    double effDist = terrainWeightedDistance(s.node.x, s.node.y, px, py, nodes, biomeSampler);
                    double normDist = effDist / scale;
                    double influence = cfg.borders.coreInfluenceStrength
                            / (1.0 + Math.pow(normDist, cfg.borders.distanceDecayPower));
                    if (influence > bestInfluence) {
                        bestInfluence = influence;
                        best = s;
                    }
                }
                if (best != null && bestInfluence >= cfg.borders.minClaimThreshold) {
                    polityGrid[idx] = best.ownerPolityId;
                    cultureGrid[idx] = best.cultureId;
                    influenceGrid[idx] = (float) bestInfluence;
                } else {
                    polityGrid[idx] = "";
                    cultureGrid[idx] = "";
                    influenceGrid[idx] = 0.0f;
                }
            }
        }

        List<BorderSegment> segments = new ArrayList<>();
        for (int gx = 0; gx < n; gx++) {
            for (int gy = 0; gy < n; gy++) {
                int idx = gx * n + gy;
                if (gx + 1 < n) {
                    int right = (gx + 1) * n + gy;
                    double ex = (gx + 1) * cell;
                    emitEdgeIfBoundary(
                            segments, cfg, ex, gy * cell, ex, (gy + 1) * cell,
                            polityGrid[idx].isEmpty() ? WILDERNESS_ID : polityGrid[idx],
                            polityGrid[right].isEmpty() ? WILDERNESS_ID : polityGrid[right],
                            cultureGrid[idx].isEmpty() ? WILDERNESS_ID : cultureGrid[idx],
                            cultureGrid[right].isEmpty() ? WILDERNESS_ID : cultureGrid[right]
                    );
                }
                if (gy + 1 < n) {
                    int down = gx * n + (gy + 1);
                    double ey = (gy + 1) * cell;
                    emitEdgeIfBoundary(
                            segments, cfg, gx * cell, ey, (gx + 1) * cell, ey,
                            polityGrid[idx].isEmpty() ? WILDERNESS_ID : polityGrid[idx],
                            polityGrid[down].isEmpty() ? WILDERNESS_ID : polityGrid[down],
                            cultureGrid[idx].isEmpty() ? WILDERNESS_ID : cultureGrid[idx],
                            cultureGrid[down].isEmpty() ? WILDERNESS_ID : cultureGrid[down]
                    );
                }
            }
        }

        TerritoryField field = new TerritoryField(
                n,
                List.of(polityGrid),
                List.of(cultureGrid),
                List.of(influenceGrid)
        );
        return new FieldAndBorders(field, segments);
    }

    private static double terrainWeightedDistance(
            double sx,
            double sy,
            double tx,
            double ty,
            List<RegionNode> nodes,
            BiomeSampler biomeSampler
    ) {
        double euclidean = Math.hypot(tx - sx, ty - sy);
        if (euclidean < 1e-3) {
            return 0.0;
        }
        int samples = 7;
        double sum = 0.0;
        for (int k = 1; k <= samples; k++) {
            double t = k / (samples + 0.5);
            double px = sx + (tx - sx) * t;
            double py = sy + (ty - sy) * t;
            String biome = biomeSampler != null
                    ? biomeSampler.sampleBiome(px, py)
                    : nearestRegionBiome(px, py, nodes);
            sum += resolveBiomeResistance(biome);
        }
        return euclidean * (sum / samples);
    }

    private static String nearestRegionBiome(double x, double y, List<RegionNode> nodes) {
        RegionNode closest = null;
        double bestDist = Double.MAX_VALUE;
        for (RegionNode node : nodes) {
            double d = dist(x, y, node.x, node.y);
            if (d < bestDist) {
                bestDist = d;
                closest = node;
            }
        }
        return closest != null ? closest.region.getBiomeType() : "";
    }

    private static double resolveBiomeResistance(String biomeName) {
        if (biomeName == null || biomeName.isBlank()) {
            return 1.0;
        }
        String lower = biomeName.toLowerCase(Locale.ROOT);
        if (lower.contains("river")) return 0.72;
        if (lower.contains("plains") || lower.contains("meadow")) return 0.85;
        if (lower.contains("savanna")) return 0.92;
        if (lower.contains("forest")) return 1.08;
        if (lower.contains("taiga")) return 1.18;
        if (lower.contains("jungle")) return 1.32;
        if (lower.contains("desert")) return 1.38;
        if (lower.contains("swamp")) return 1.48;
        if (lower.contains("tundra")) return 1.55;
        if (lower.contains("ice")) return 1.75;
        if (lower.contains("mountain")) return 1.95;
        if (lower.contains("peak")) return 2.1;
        if (lower.contains("ocean")) return 2.6;
        if (lower.contains("deep")) return 3.0;
        return 1.0;
    }

    private static void emitEdgeIfBoundary(
            List<BorderSegment> out,
            WorldSpaceConfig cfg,
            double x1,
            double y1,
            double x2,
            double y2,
            String polityA,
            String polityB,
            String cultureA,
            String cultureB
    ) {
        if (!polityA.equals(polityB)) {
            boolean touchesWild = WILDERNESS_ID.equals(polityA) || WILDERNESS_ID.equals(polityB);
            if (touchesWild) {
                if (cfg.borders.emitWildernessEdges) {
                    out.add(new BorderSegment("WILDERNESS_EDGE", x1, y1, x2, y2, polityA, polityB));
                }
            } else {
                out.add(new BorderSegment("POLITY_BORDER", x1, y1, x2, y2, polityA, polityB));
            }
        } else if (cfg.borders.emitCultureFrontiers
                && !WILDERNESS_ID.equals(polityA)
                && !cultureA.equals(cultureB)) {
            out.add(new BorderSegment("CULTURE_FRONTIER", x1, y1, x2, y2, cultureA, cultureB));
        }
    }

    private static boolean hasRuinSpacing(
            double x,
            double y,
            List<SiteAnchor> existing,
            double minSpacing
    ) {
        for (SiteAnchor anchor : existing) {
            if (dist(x, y, anchor.x(), anchor.y()) < minSpacing) {
                return false;
            }
        }
        return true;
    }

    private static double dist(double x1, double y1, double x2, double y2) {
        return Math.hypot(x2 - x1, y2 - y1);
    }
}
