package repository;

import model.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class PremiseRepository {
    private static final String RESERVATIONS = "SELECT " + ApplicationRepository.COLUMNS + """
            , p.*, r.id AS reservation_id, r.rental_start_date,
                   r.rental_end_date, r.created_at, r.expires_at, r.status
            FROM reservation r JOIN premise p ON p.id = r.premise_id
            JOIN application a ON a.id = r.application_id
            JOIN tenant t ON t.id = a.tenant_id
            """;

    private final Jdbc db;

    public PremiseRepository(Jdbc db) {
        this.db = db;
    }

    static Premise read(ResultSet row) throws SQLException {
        return new Premise(row.getLong("id"), row.getString("number"), row.getInt("floor"),
                row.getBigDecimal("area"), row.getBigDecimal("base_monthly_rate"),
                row.getString("operational_status"));
    }

    static RentalPeriod period(ResultSet row) throws SQLException {
        return new RentalPeriod(row.getObject("rental_start_date", LocalDate.class),
                row.getObject("rental_end_date", LocalDate.class));
    }

    public List<Premise> list() throws SQLException {
        return db.query("SELECT * FROM premise ORDER BY id", PremiseRepository::read);
    }

    public List<Premise> candidates(RentalRequest request) throws SQLException {
        return db.query("""
                SELECT * FROM premise WHERE operational_status = 'available'
                AND area BETWEEN ? AND ? ORDER BY id
                """, PremiseRepository::read, request.minArea(), request.maxArea());
    }

    public Premise get(String number) throws SQLException {
        return db.one("SELECT * FROM premise WHERE number = ?", PremiseRepository::read,
                "Помещение не найдено: " + number, number);
    }

    private static Reservation readReservation(ResultSet row) throws SQLException {
        return new Reservation(row.getLong("reservation_id"), ApplicationRepository.read(row),
                read(row), row.getObject("created_at", LocalDateTime.class), period(row),
                row.getObject("expires_at", LocalDateTime.class), row.getString("status"));
    }

    public List<Reservation> reservations(long applicationId) throws SQLException {
        return db.query(RESERVATIONS + " WHERE r.application_id = ? ORDER BY r.id",
                PremiseRepository::readReservation, applicationId);
    }

    public List<Reservation> active(RentalPeriod period, LocalDateTime now) throws SQLException {
        return db.query(RESERVATIONS + """
                WHERE r.status = 'active' AND r.expires_at > ?
                  AND r.rental_start_date <= ? AND r.rental_end_date >= ?
                """, PremiseRepository::readReservation,
                now, period.end(), period.start());
    }

    public Reservation reserve(Application application, Premise premise, LocalDateTime now,
                               Duration holdPeriod) throws SQLException {
        RentalPeriod period = application.requirements().period();
        long id = db.insert("""
                INSERT INTO reservation (application_id, premise_id, created_at, rental_start_date,
                                         rental_end_date, expires_at)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id
                """, application.id(), premise.id(), now, period.start(), period.end(), now.plus(holdPeriod));
        return new Reservation(id, application, premise, now, holdPeriod);
    }

    public void saveStatus(Reservation reservation) throws SQLException {
        if (db.update("UPDATE reservation SET status = ? WHERE id = ? AND status = 'active'",
                reservation.status(), reservation.id()) != 1) {
            throw new IllegalArgumentException("Статус резерва уже изменён");
        }
    }
}
