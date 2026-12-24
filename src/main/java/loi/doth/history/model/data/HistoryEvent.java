package loi.doth.history.model.data;

public class HistoryEvent {
    private final int era;
    private final String description;
    private final String eventType; // "Expansion", "Collapse", "Migration", "Cataclysm"
    private String associatedFigureId;

    public HistoryEvent(int era, String description, String eventType, String associatedFigureId) {
        this.era = era;
        this.description = description;
        this.eventType = eventType;
        this.associatedFigureId = associatedFigureId;
    }

    public int getEra() { return era; }
    public String getDescription() { return description; }
    public String getEventType() { return eventType; }
    public String getAssociatedFigureId() { return associatedFigureId; }
    public void setAssociatedFigureId(String associatedFigureId) { this.associatedFigureId = associatedFigureId; }
}
