package loi.doth.history.engine.generation;

import loi.doth.history.engine.generation.PhonologyGenerator.Phonology;
import loi.doth.history.engine.generation.config.FigureGenConfig;
import loi.doth.history.model.data.Culture;
import loi.doth.history.model.data.Figure;
import loi.doth.history.model.data.HistoryEvent;
import loi.doth.history.model.data.Polity;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class FigureGenerator {
    public static List<Figure> generateFigures(Polity polity, Culture culture) {
        FigureGenConfig config = FigureGenConfig.loadStrict();
        return generateFigures(polity, culture, config);
    }

    public static List<Figure> generateFigures(
            Polity polity,
            Culture culture,
            FigureGenConfig config
    ) {
        Random rand = new Random(polity.getSeed());
        List<Figure> figures = new ArrayList<>();

        Phonology phonology = culture.phonology();

        int countSpan = config.maxFigures - config.minFigures + 1;
        int count = config.minFigures + rand.nextInt(countSpan);
        int lifespanSpan = config.maxLifespanEras - config.minLifespanEras + 1;

        for (int i = 0; i < count; i++) {
            String nameKey = PhonologyGenerator
                    .generateWord(phonology, rand.nextLong(), config.nameSyllables)
                    .latin();
            String titleKey = PhonologyGenerator
                    .generateWord(phonology, rand.nextLong() + 1, config.titleSyllables)
                    .latin();
            String personality = config.personalities.get(rand.nextInt(config.personalities.size()));
            String fate = config.fates.get(rand.nextInt(config.fates.size()));

            int birth = rand.nextInt(config.maxBirthEraExclusive);
            int death = birth + config.minLifespanEras + rand.nextInt(lifespanSpan);

            figures.add(new Figure(
                    nameKey,
                    titleKey,
                    culture.name(),
                    personality,
                    birth,
                    death,
                    fate,
                    polity.getNameKey()
            ));
        }

        if (!polity.getHistory().isEmpty() && !figures.isEmpty()) {
            int figureIdx = rand.nextInt(figures.size());
            Figure f = figures.get(figureIdx);
            int eventIdx = rand.nextInt(polity.getHistory().size());
            HistoryEvent event = polity.getHistory().get(eventIdx);
            event.setAssociatedFigureId(f.nameKey());
        }

        return figures;
    }
}
