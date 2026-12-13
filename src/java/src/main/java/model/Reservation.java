package model;

import java.time.Duration;
import java.time.LocalDateTime;

public final class Reservation extends Occupancy {
    private final long id;
    private final Application application;
    private final Premise premise;
    private final LocalDateTime createdAt;
    private final RentalPeriod period;
    private final LocalDateTime expiresAt;
    private String status = "active";

    public Reservation(long id, Application application, Premise premise,
                       LocalDateTime createdAt, Duration holdPeriod) {
        this(id, application, premise, createdAt, application.requirements().period(),
                createdAt.plus(holdPeriod), "active");
    }

    public Reservation(long id, Application application, Premise premise, LocalDateTime createdAt,
                       RentalPeriod period, LocalDateTime expiresAt, String status) {
        this.id = id;
        this.application = application;
        this.premise = premise;
        this.createdAt = createdAt;
        this.period = period;
        this.expiresAt = expiresAt;
        this.status = status;
    }

    public long id() { return id; }
    public Application application() { return application; }
    public LocalDateTime createdAt() { return createdAt; }
    public LocalDateTime expiresAt() { return expiresAt; }
    public String status() { return status; }

    @Override
    public Premise premise() { return premise; }

    @Override
    public RentalPeriod period() { return period; }

    @Override
    public boolean blocksAt(LocalDateTime now) {
        return "active".equals(status) && expiresAt.isAfter(now);
    }

    public void finishAfterSigning(LeaseContract contract) {
        LocalDateTime signedAt = contract.signedAt();
        if (signedAt != null && application.id() == contract.item().offer().application().id()
                && blocksAt(signedAt)) {
            status = premise.id() == contract.premise().id() ? "converted" : "cancelled";
        }
    }
}
