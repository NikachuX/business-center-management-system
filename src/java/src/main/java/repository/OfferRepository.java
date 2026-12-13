package repository;

import model.*;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.*;

public final class OfferRepository {
    private static final String SELECT = "SELECT " + ApplicationRepository.COLUMNS + """
            , p.*, o.id AS offer_id, o.created_at AS offer_created, o.valid_until,
              i.id AS item_id, i.monthly_rate, i.rental_start_date, i.rental_end_date
            FROM commercial_offer o
            JOIN application a ON a.id = o.application_id
            JOIN tenant t ON t.id = a.tenant_id
            JOIN commercial_offer_item i ON i.commercial_offer_id = o.id
            JOIN premise p ON p.id = i.premise_id
            """;
    private final Jdbc db;

    public OfferRepository(Jdbc db) {
        this.db = db;
    }

    private record Row(long id, Application application, LocalDateTime created, LocalDateTime until,
                       CommercialOffer.Position position) {}

    private static Row read(ResultSet row) throws SQLException {
        CommercialOffer.Position position = new CommercialOffer.Position(row.getLong("item_id"),
                PremiseRepository.read(row), row.getBigDecimal("monthly_rate"), PremiseRepository.period(row));
        return new Row(row.getLong("offer_id"), ApplicationRepository.read(row),
                row.getObject("offer_created", LocalDateTime.class),
                row.getObject("valid_until", LocalDateTime.class), position);
    }

    private List<OfferItem> load(String condition, Object parameter) throws SQLException {
        List<Row> rows = db.query(SELECT + condition + " ORDER BY i.id", OfferRepository::read, parameter);
        Map<Long, List<Row>> groups = new LinkedHashMap<>();
        for (Row row : rows) {
            groups.computeIfAbsent(row.id(), key -> new ArrayList<>()).add(row);
        }
        List<OfferItem> items = new ArrayList<>();
        for (List<Row> group : groups.values()) {
            Row first = group.getFirst();
            CommercialOffer offer = new CommercialOffer(first.id(), first.application(), first.created(),
                    first.until(), group.stream().map(Row::position).toList());
            items.addAll(offer.items());
        }
        items.sort(Comparator.comparingLong(OfferItem::id));
        return items;
    }

    public List<OfferItem> items(long applicationId) throws SQLException {
        return load(" WHERE o.application_id = ?", applicationId);
    }

    Map<Long, OfferItem> byItemIds(Long[] ids) throws SQLException {
        Map<Long, OfferItem> result = new HashMap<>();
        if (ids.length > 0) {
            List<OfferItem> items = load("""
                    WHERE o.id IN (
                        SELECT commercial_offer_id FROM commercial_offer_item WHERE id = ANY (?)
                    )
                    """, ids);
            for (OfferItem item : items) {
                result.put(item.id(), item);
            }
        }
        return result;
    }

    public OfferItem getItem(long id) throws SQLException {
        OfferItem item = byItemIds(new Long[]{id}).get(id);
        if (item == null) {
            throw new IllegalArgumentException("Позиция предложения не найдена");
        }
        return item;
    }

    public CommercialOffer create(Application app, List<Premise> selected, Map<Long, BigDecimal> rates,
                                  LocalDateTime now, int validDays) throws SQLException {
        LocalDateTime until = now.plusDays(validDays);
        long id = db.insert("""
                INSERT INTO commercial_offer (application_id, created_at, valid_until)
                VALUES (?, ?, ?) RETURNING id
                """, app.id(), now, until);
        RentalPeriod period = app.requirements().period();
        List<CommercialOffer.Position> positions = new ArrayList<>();
        for (Premise p : selected) {
            BigDecimal rate = rates.get(p.id());
            long itemId = db.insert("""
                    INSERT INTO commercial_offer_item (commercial_offer_id, premise_id, monthly_rate,
                                                       rental_start_date, rental_end_date)
                    VALUES (?, ?, ?, ?, ?) RETURNING id
                    """, id, p.id(), rate, period.start(), period.end());
            positions.add(new CommercialOffer.Position(itemId, p, rate, period));
        }
        return new CommercialOffer(id, app, now, until, positions);
    }
}
