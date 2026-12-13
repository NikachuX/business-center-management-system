package model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class CommercialOffer {
    private final long id;
    private final Application application;
    private final LocalDateTime createdAt;
    private final LocalDateTime validUntil;
    private final String status = "formed";
    private final List<OfferItem> items;

    public record Position(long id, Premise premise, BigDecimal monthlyRate, RentalPeriod period) {}

    public CommercialOffer(long id, Application application, LocalDateTime createdAt, int validDays,
                           long firstItemId, List<Premise> selected, Map<Long, BigDecimal> rates) {
        this(id, application, createdAt, createdAt.plusDays(validDays),
                positions(firstItemId, application.requirements().period(), selected, rates));
    }

    private static List<Position> positions(long firstItemId, RentalPeriod period,
                                            List<Premise> selected, Map<Long, BigDecimal> rates) {
        List<Position> result = new ArrayList<>();
        long itemId = firstItemId;
        for (Premise premise : selected) {
            result.add(new Position(itemId++, premise, rates.get(premise.id()), period));
        }
        return result;
    }

    public CommercialOffer(long id, Application application, LocalDateTime createdAt,
                           LocalDateTime validUntil, List<Position> selected) {
        this.id = id;
        this.application = application;
        this.createdAt = createdAt;
        this.validUntil = validUntil;
        if (selected.isEmpty()) {
            throw new IllegalArgumentException("Предложение должно содержать хотя бы одну позицию");
        }
        Set<Long> seenPremises = new HashSet<>();
        List<OfferItem> positions = new ArrayList<>();
        for (Position position : selected) {
            Premise premise = position.premise();
            if (!seenPremises.add(premise.id())) {
                throw new IllegalArgumentException("Помещение " + premise.number() + " указано повторно");
            }
            positions.add(new OfferItem(position.id(), this, premise, position.monthlyRate(), position.period()));
        }
        items = List.copyOf(positions);
    }

    public long id() { return id; }
    public Application application() { return application; }
    public LocalDateTime createdAt() { return createdAt; }
    public LocalDateTime validUntil() { return validUntil; }
    public String status() { return status; }
    public List<OfferItem> items() { return items; }

    public BigDecimal totalCost() {
        BigDecimal total = BigDecimal.ZERO;
        for (OfferItem item : items) {
            total = total.add(item.totalCost());
        }
        return total;
    }
}
