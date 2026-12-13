package repository;

import model.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class ApplicationRepository {
    static final String COLUMNS = """
            a.id AS app_id, a.tenant_id, a.created_at AS app_created, a.activity_type,
            a.min_area, a.max_area, a.preferred_floor, a.max_monthly_budget,
            a.rental_start_date AS app_start, a.rental_end_date AS app_end, a.status AS app_status,
            t.name, t.inn, t.contact_person, t.phone, t.email
            """;
    private static final String SELECT = "SELECT " + COLUMNS +
            " FROM application a JOIN tenant t ON t.id = a.tenant_id";
    private final Jdbc db;

    public ApplicationRepository(Jdbc db) {
        this.db = db;
    }

    static Application read(ResultSet row) throws SQLException {
        TenantData data = new TenantData(row.getString("name"), row.getString("inn"),
                row.getString("contact_person"), row.getString("phone"), row.getString("email"));
        Tenant tenant = new Tenant(row.getLong("tenant_id"), data);
        RentalPeriod period = new RentalPeriod(row.getObject("app_start", LocalDate.class),
                row.getObject("app_end", LocalDate.class));
        RentalRequest request = new RentalRequest(row.getString("activity_type"),
                row.getBigDecimal("min_area"), row.getBigDecimal("max_area"),
                row.getObject("preferred_floor", Integer.class), row.getBigDecimal("max_monthly_budget"), period);
        return new Application(row.getLong("app_id"), tenant, row.getObject("app_created", LocalDateTime.class),
                request, row.getString("app_status"));
    }

    public Application get(long id) throws SQLException {
        return db.one(SELECT + " WHERE a.id = ?", ApplicationRepository::read, "Заявка не найдена", id);
    }

    public Application lock(long id) throws SQLException {
        return db.one(SELECT + " WHERE a.id = ? FOR UPDATE OF a", ApplicationRepository::read,
                "Заявка не найдена", id);
    }

    public List<Application> list() throws SQLException {
        return db.query(SELECT + " ORDER BY a.id", ApplicationRepository::read);
    }

    public Application create(TenantData data, RentalRequest request, LocalDateTime now) throws SQLException {
        String inn = data.inn().strip();
        db.update("""
                INSERT INTO tenant (name, inn, contact_person, phone, email) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (inn) DO NOTHING
                """, data.name().strip(), inn, data.contactPerson().strip(), data.phone().strip(), data.email());
        long id = db.insert("""
                INSERT INTO application (tenant_id, created_at, activity_type, min_area, max_area,
                                         preferred_floor, max_monthly_budget, rental_start_date, rental_end_date)
                SELECT id, ?, ?, ?, ?, ?, ?, ?, ? FROM tenant WHERE inn = ? RETURNING id
                """, now, request.activityType().strip(), request.minArea(), request.maxArea(),
                request.preferredFloor(), request.maxMonthlyBudget(), request.period().start(),
                request.period().end(), inn);
        return get(id);
    }

    public void saveStatus(Application application) throws SQLException {
        if (db.update("UPDATE application SET status = ? WHERE id = ? AND status = 'new'",
                application.status(), application.id()) != 1) {
            throw new IllegalArgumentException("По заявке уже заключён договор");
        }
    }
}
