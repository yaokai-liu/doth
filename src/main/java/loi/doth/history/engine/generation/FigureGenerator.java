package loi.doth.history.engine.generation;

import loi.doth.history.model.data.Figure;
import loi.doth.history.model.data.Polity;
import loi.doth.history.model.data.Culture;
import loi.doth.history.model.data.HistoryEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class FigureGenerator {
    private static final String[] PERSONALITIES = {"Brave", "Cunning", "Stoic", "Mad", "Wise", "Merciless", "Kind"};
    private static final String[] FATES = {"Died in Battle", "Vanished", "Exiled", "Ascended", "Forgotten", "Assassinated"};

    public static List<Figure> generateFigures(Polity polity, Culture culture) {
        Random rand = new Random(polity.getSeed());
        List<Figure> figures = new ArrayList<>();
        
        loi.doth.history.engine.generation.PhonologyGenerator.Phonology phonology = culture.phonology();
        
        // Generate 3-5 figures per polity
        int count = 3 + rand.nextInt(3);
        for (int i = 0; i < count; i++) {
            String nameKey = loi.doth.history.engine.generation.PhonologyGenerator.generateWord(phonology, rand.nextLong(), 2).latin();
            String titleKey = loi.doth.history.engine.generation.PhonologyGenerator.generateWord(phonology, rand.nextLong() + 1, 2).latin();
            String personality = PERSONALITIES[rand.nextInt(PERSONALITIES.length)];
            String fate = FATES[rand.nextInt(FATES.length)];
            
            int birth = rand.nextInt(5);
            int death = birth + 1 + rand.nextInt(4);
            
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
        
        // Link some figures to history events
        if (!polity.getHistory().isEmpty() && !figures.isEmpty()) {
            int figureIdx = rand.nextInt(figures.size());
            Figure f = figures.get(figureIdx);
            int eventIdx = rand.nextInt(polity.getHistory().size());
            HistoryEvent event = polity.getHistory().get(eventIdx);
            event.setAssociatedFigureId(f.nameKey()); // Record accessor is nameKey()
        }
        
        return figures;
    }
}