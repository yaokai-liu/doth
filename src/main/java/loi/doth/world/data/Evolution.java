package loi.doth.world.data;

import loi.doth.world.data.Settlement.*;
import loi.doth.world.data.Road.*;

import java.util.List;
import java.util.Map;

public final class Evolution {

    private Evolution() {
    }

    /** 演化过程中产生的文化记录（含母文化血缘与活跃起始纪元） */
    public record EvolvedCulture(
            String cultureId,
            String parentCultureId,
            int originEra,
            Culture culture
    ) {
    }

    /** 演化过程中产生的历史人物记录（绑定诞生纪元与关联事件） */
    public record EvolvedFigure(
            int era,
            String polityId,
            String cultureId,
            String linkedEventType,
            Figure figure
    ) {
    }

    public record SettlementEvolutionResult(
            List<SettlementLifecycle> lifecycles,
            Map<String, EvolvedCulture> culturesById,
            List<EvolvedFigure> figures
    ) {
    }

    /** 窗口内 Settlement 与 Road 演化的汇总结果 */
    public record EvolutionBundle(
            List<SettlementLifecycle> lifecycles,
            Map<String, EvolvedCulture> culturesById,
            List<EvolvedFigure> figures,
            List<RoadSegment> roads,
            Map<Integer, List<RoadSegment>> roadsByEra
    ) {
        public List<RoadSegment> roadsAt(int era) {
            if (roadsByEra != null && !roadsByEra.isEmpty()) {
                return roadsByEra.getOrDefault(era, List.of());
            }
            return roads == null ? List.of() : roads;
        }
    }
}
