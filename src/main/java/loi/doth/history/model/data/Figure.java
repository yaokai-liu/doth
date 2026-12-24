package loi.doth.history.model.data;

public record Figure(
    String nameKey,
    String titleKey,
    String cultureName,
    String personality,
    int birth,
    int death,
    String fate,
    String polityName
) {}