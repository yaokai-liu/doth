package loi.doth.config;

import loi.doth.config.ConfigManager.ConfigSpec;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class ResourceConfig {
    public static final String FILE_NAME = "resource.cfg.json";
    public static final ConfigSpec<ResourceConfig> SPEC =
            ConfigManager.register(FILE_NAME, ResourceConfig.class, ResourceConfig::validate);

    public Integer schemaVersion = 1;
    public List<ResourceEntry> resources = List.of();

    /** 散布方式 */
    public enum ScatterMode {
        UNIFORM,        // 均匀点状散落
        CLUSTER,        // 团簇矿窝（围绕局地种子聚集）
        VEIN,           // 带状矿脉（沿板块边界或构造带延伸）
        STRATA          // 层状沉积（按高度/深度带连续铺展）
    }

    public static class ResourceEntry {
        public String id;
        /** 允许生成的群系及基础权重（键为 BiomeBand 名称，值 > 0） */
        public Map<String, Double> biomeWeights = Map.of();
        /** 成型时间范围（单位：创世轮 creationTick；maxFormationTick = -1 表示无上限） */
        public Integer minFormationTick = 0;
        public Integer maxFormationTick = -1;
        /** 允许的高度/深度范围（单位：千分之一归一化高程 [-1000, 1200]，负值为海下/深层） */
        public Integer minElevMilli = -1000;
        public Integer maxElevMilli = 1200;
        /** 埋藏深度范围（单位：米，相对于地表向下；0 表示露头/地表资源） */
        public Integer minDepthMeters = 0;
        public Integer maxDepthMeters = 64;
        /** 必须满足的伴生资源 ID 列表（在 companionRadiusChunks 内必须同时存在） */
        public List<String> requiredCompanions = List.of();
        public Integer companionRadiusChunks = 4;
        /** 规模大小（均值半径，单位：chunk）与上下浮动比例 [0, 1] */
        public Double meanScaleChunks = 6.0;
        public Double scaleSpreadRatio = 0.35;
        /** 散布方式与出现密度 [0, 1] */
        public ScatterMode scatterMode = ScatterMode.CLUSTER;
        public Double density = 0.5;
    }

    public static ResourceConfig loadStrict() {
        return ConfigManager.loadStrict(SPEC);
    }

    private static void validate(ResourceConfig cfg, Path path, String url) {
        ConfigManager.require(
                cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", url
        );
        ConfigManager.require(
                cfg.resources != null && !cfg.resources.isEmpty() && cfg.resources.size() <= Long.SIZE,
                FILE_NAME, path, "resources must contain between 1 and " + Long.SIZE + " entries.", url
        );

        Set<String> allIds = new LinkedHashSet<>();
        for (int i = 0; i < cfg.resources.size(); i++) {
            ResourceEntry r = cfg.resources.get(i);
            String normId = r != null && r.id != null ? r.id.trim().toUpperCase(Locale.ROOT) : "";
            ConfigManager.require(
                    !normId.isEmpty() && allIds.add(normId),
                    FILE_NAME, path, "resources[" + i + "] has blank or duplicate id.", url
            );
            ConfigManager.require(
                    r.biomeWeights != null && !r.biomeWeights.isEmpty(),
                    FILE_NAME, path, "resources[" + i + "] requires non-empty biomeWeights.", url
            );
            for (Map.Entry<String, Double> bw : r.biomeWeights.entrySet()) {
                Double w = bw.getValue();
                ConfigManager.require(
                        bw.getKey() != null && !bw.getKey().isBlank()
                                && w != null && Double.isFinite(w) && w > 0.0,
                        FILE_NAME, path, "resources[" + i + "] has invalid biomeWeights entry.", url
                );
            }
            ConfigManager.require(
                    r.minFormationTick != null && r.minFormationTick >= 0
                            && r.maxFormationTick != null
                            && (r.maxFormationTick == -1 || r.maxFormationTick >= r.minFormationTick),
                    FILE_NAME, path, "resources[" + i + "] has invalid formation tick bounds.", url
            );
            ConfigManager.require(
                    r.minElevMilli != null && r.maxElevMilli != null
                            && r.minElevMilli <= r.maxElevMilli,
                    FILE_NAME, path, "resources[" + i + "] has invalid elevation bounds.", url
            );
            ConfigManager.require(
                    r.minDepthMeters != null && r.maxDepthMeters != null
                            && r.minDepthMeters >= 0 && r.maxDepthMeters >= r.minDepthMeters,
                    FILE_NAME, path, "resources[" + i + "] has invalid depth bounds.", url
            );
            ConfigManager.require(
                    r.companionRadiusChunks != null && r.companionRadiusChunks >= 0
                            && r.meanScaleChunks != null && Double.isFinite(r.meanScaleChunks) && r.meanScaleChunks > 0.0
                            && r.scaleSpreadRatio != null && Double.isFinite(r.scaleSpreadRatio)
                            && r.scaleSpreadRatio >= 0.0 && r.scaleSpreadRatio <= 1.0
                            && r.scatterMode != null
                            && r.density != null && Double.isFinite(r.density)
                            && r.density >= 0.0 && r.density <= 1.0,
                    FILE_NAME, path, "resources[" + i + "] has invalid scale, scatterMode or density.", url
            );
        }

        // 二次遍历：校验所有 requiredCompanions 引用的资源 ID 真实存在且不自引用
        for (int i = 0; i < cfg.resources.size(); i++) {
            ResourceEntry r = cfg.resources.get(i);
            String selfId = r.id.trim().toUpperCase(Locale.ROOT);
            if (r.requiredCompanions == null) {
                continue;
            }
            for (String comp : r.requiredCompanions) {
                String normComp = comp == null ? "" : comp.trim().toUpperCase(Locale.ROOT);
                ConfigManager.require(
                        !normComp.isEmpty() && !normComp.equals(selfId) && allIds.contains(normComp),
                        FILE_NAME, path,
                        "resources[" + i + "] references unknown or self companion: " + comp,
                        url
                );
            }
        }
    }
}
