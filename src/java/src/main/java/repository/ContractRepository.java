package repository;

import model.LeaseContract;
import model.OfferItem;
import model.RentalPeriod;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class ContractRepository {
    private final Jdbc db;
    private final OfferRepository offers;

    public ContractRepository(Jdbc db, OfferRepository offers) {
        this.db = db;
        this.offers = offers;
    }

    private record Row(long id, long itemId, String number, LocalDateTime createdAt,
                       LocalDateTime signedAt, String status) {}

    private List<LeaseContract> load(String sql, Object... args) throws SQLException {
        List<Row> rows = db.query(sql, row -> new Row(row.getLong("id"), row.getLong("commercial_offer_item_id"),
                row.getString("number"), row.getObject("created_at", LocalDateTime.class),
                row.getObject("signed_at", LocalDateTime.class), row.getString("status")), args);
        Long[] ids = rows.stream().map(Row::itemId).toArray(Long[]::new);
        Map<Long, OfferItem> items = offers.byItemIds(ids);
        List<LeaseContract> result = new ArrayList<>();
        for (Row row : rows) {
            OfferItem item = items.get(row.itemId());
            if (item == null) {
                throw new IllegalArgumentException("Позиция предложения не найдена");
            }
            result.add(new LeaseContract(row.id(), item, row.number(), row.createdAt(), row.signedAt(), row.status()));
        }
        return result;
    }

    public List<LeaseContract> contracts(long applicationId) throws SQLException {
        return load("""
                SELECT c.* FROM lease_contract c
                JOIN commercial_offer_item i ON i.id = c.commercial_offer_item_id
                JOIN commercial_offer o ON o.id = i.commercial_offer_id
                WHERE o.application_id = ? ORDER BY c.id
                """, applicationId);
    }

    public List<LeaseContract> signed(RentalPeriod period) throws SQLException {
        return load("""
                SELECT c.* FROM lease_contract c
                JOIN commercial_offer_item i ON i.id = c.commercial_offer_item_id
                WHERE c.status = 'signed' AND i.rental_start_date <= ? AND i.rental_end_date >= ?
                """, period.end(), period.start());
    }

    public LeaseContract prepare(OfferItem item, String number, LocalDateTime now) throws SQLException {
        long id = db.insert("""
                INSERT INTO lease_contract (commercial_offer_item_id, number, created_at)
                VALUES (?, ?, ?) RETURNING id
                """, item.id(), number, now);
        return new LeaseContract(id, item, number, now);
    }

    public LeaseContract get(long id) throws SQLException {
        List<LeaseContract> result = load("SELECT * FROM lease_contract WHERE id = ?", id);
        if (result.isEmpty()) {
            throw new IllegalArgumentException("Договор не найден");
        }
        return result.getFirst();
    }

    public void saveSignature(LeaseContract contract) throws SQLException {
        if (db.update("""
                UPDATE lease_contract SET signed_at = ?, status = ?
                WHERE id = ? AND status = 'draft'
                """, contract.signedAt(), contract.status(), contract.id()) != 1) {
            throw new IllegalArgumentException("Договор уже подписан");
        }
    }
}
