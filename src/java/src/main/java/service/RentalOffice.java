package service;

import model.*;
import repository.*;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

public final class RentalOffice {
    public record Demo(Application application, List<Candidate> candidates, Reservation reservation,
                       CommercialOffer offer, LeaseContract contract, List<Candidate> remaining) {}

    private final Jdbc db;
    private final ApplicationRepository applications;
    private final PremiseRepository premises;
    private final OfferRepository offers;
    private final ContractRepository contracts;
    private final Clock clock;

    public RentalOffice(Connection connection, Clock clock) {
        this.clock = clock;
        db = new Jdbc(connection);
        applications = new ApplicationRepository(db);
        premises = new PremiseRepository(db);
        offers = new OfferRepository(db);
        contracts = new ContractRepository(db, offers);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    public Application registerApplication(TenantData tenant, RentalRequest request) throws SQLException {
        RegistrationValidator.check(tenant, request);
        return db.transaction(() -> applications.create(tenant, request, now()));
    }

    private Application openApplication(long id) throws SQLException {
        Application app = applications.lock(id);
        if (!"new".equals(app.status())) {
            throw new IllegalArgumentException("По заявке уже заключён договор");
        }
        return app;
    }

    private List<Occupancy> busy(RentalPeriod period, LocalDateTime time) throws SQLException {
        List<Occupancy> intervals = new ArrayList<>(premises.active(period, time));
        intervals.addAll(contracts.signed(period));
        intervals.removeIf(interval -> !interval.blocksAt(time));
        return intervals;
    }

    public List<Candidate> findAvailablePremises(long applicationId) throws SQLException {
        return findAvailablePremises(applications.get(applicationId), now());
    }

    private List<Candidate> findAvailablePremises(Application application, LocalDateTime now) throws SQLException {
        RentalPeriod requested = application.requirements().period();
        List<Occupancy> busy = busy(requested, now);
        List<Candidate> candidates = new ArrayList<>();
        for (Premise premise : premises.candidates(application.requirements())) {
            if (!application.accepts(premise)) {
                continue;
            }
            boolean occupied = busy.stream().anyMatch(period -> period.overlaps(premise, requested));
            if (!occupied) {
                candidates.add(new Candidate(premise, premise.monthlyCost(premise.baseMonthlyRate()),
                        application.matchesFloor(premise)));
            }
        }
        candidates.sort(Comparator.comparing(Candidate::floorMatch).reversed()
                .thenComparing(Candidate::monthlyCost).thenComparing(c -> c.premise().number()));
        return List.copyOf(candidates);
    }

    private void checkAvailability(Premise premise, RentalPeriod period, List<Occupancy> intervals,
                                   Long ownApplication) {
        if (!premise.isAvailable()) {
            throw new IllegalArgumentException("Помещение " + premise.number() + " недоступно для сдачи");
        }
        for (Occupancy interval : intervals) {
            if (!interval.overlaps(premise, period)) {
                continue;
            }
            if (interval instanceof Reservation reservation) {
                if (ownApplication != null && reservation.application().id() == ownApplication) {
                    continue;
                }
                throw new IllegalArgumentException("Конфликт с действующим резервом № " + reservation.id());
            }
            throw new IllegalArgumentException("Конфликт с заключённым договором аренды");
        }
    }

    public Reservation reservePremise(long applicationId, String number, Duration duration) throws SQLException {
        if (duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException("Срок действия резерва должен быть положительным");
        }
        return db.transaction(() -> {
            Application app = openApplication(applicationId);
            Premise p = premises.get(number);
            return reservePremise(app, p, now(), duration);
        });
    }

    private Reservation reservePremise(Application application, Premise premise, LocalDateTime now,
                                      Duration holdPeriod) throws SQLException {
        RentalPeriod requested = application.requirements().period();
        requested.checkOrder();
        checkAvailability(premise, requested, busy(requested, now), null);
        if (!application.accepts(premise)) {
            throw new IllegalArgumentException("Площадь или стоимость помещения не соответствует заявке");
        }
        return premises.reserve(application, premise, now, holdPeriod);
    }

    public CommercialOffer generateCommercialOffer(long applicationId, List<String> numbers, int validDays,
                                                   Map<String, BigDecimal> proposedRates) throws SQLException {
        if (numbers.isEmpty()) {
            throw new IllegalArgumentException("Не выбрано ни одного помещения");
        }
        if (validDays <= 0) {
            throw new IllegalArgumentException("Срок действия предложения должен быть положительным");
        }
        return db.transaction(() -> {
            Application application = openApplication(applicationId);
            LocalDateTime time = now();
            RentalPeriod period = application.requirements().period();
            List<Occupancy> intervals = busy(period, time);
            List<Premise> selected = new ArrayList<>();
            Set<Long> seen = new HashSet<>();
            Map<Long, BigDecimal> ratesById = new HashMap<>();
            for (String number : numbers) {
                Premise premise = premises.get(number);
                checkAvailability(premise, period, intervals, application.id());
                if (proposedRates.containsKey(number)) {
                    BigDecimal rate = proposedRates.get(number);
                    if (rate == null || rate.signum() <= 0 || rate.stripTrailingZeros().scale() > 2) {
                        throw new IllegalArgumentException("Ставка должна быть положительной, с точностью до копеек");
                    }
                    ratesById.put(premise.id(), rate);
                }
                if (!seen.add(premise.id())) {
                    throw new IllegalArgumentException("Помещение " + number + " указано повторно");
                }
                selected.add(premise);
            }
            RatePolicy policy = ratesById.isEmpty() ? new BaseRatePolicy() : new ProposedRatePolicy(ratesById);
            return generateCommercialOffer(application, selected, time, validDays, policy);
        });
    }

    private CommercialOffer generateCommercialOffer(Application application, List<Premise> selected,
                                                    LocalDateTime now, int validDays, RatePolicy policy)
            throws SQLException {
        Map<Long, BigDecimal> rates = new LinkedHashMap<>();
        for (Premise premise : selected) {
            rates.put(premise.id(), policy.monthlyRate(premise));
        }
        return offers.create(application, selected, rates, now, validDays);
    }

    public LeaseContract prepareContract(long itemId, String number) throws SQLException {
        if (number.isBlank()) {
            throw new IllegalArgumentException("Не указан номер договора");
        }
        return db.transaction(() -> {
            OfferItem item = offers.getItem(itemId);
            openApplication(item.offer().application().id());
            return contracts.prepare(item, number.strip(), now());
        });
    }

    public LeaseContract updatePremiseAndLease(long contractId) throws SQLException {
        return db.transaction(() -> {
            LeaseContract contract = contracts.get(contractId);
            if ("signed".equals(contract.status())) {
                throw new IllegalArgumentException("Договор уже подписан");
            }
            openApplication(contract.item().offer().application().id());
            return updatePremiseAndLease(contract, now());
        });
    }

    private LeaseContract updatePremiseAndLease(LeaseContract contract, LocalDateTime now) throws SQLException {
        Application application = contract.item().offer().application();
        checkAvailability(contract.premise(), contract.period(), busy(contract.period(), now),
                application.id());

        contract.sign(now);
        application.markContractSigned();
        contracts.saveSignature(contract);
        applications.saveStatus(application);
        for (Reservation reservation : premises.reservations(application.id())) {
            String previous = reservation.status();
            reservation.finishAfterSigning(contract);
            if (!previous.equals(reservation.status())) {
                premises.saveStatus(reservation);
            }
        }
        return contract;
    }

    public List<Application> applications() throws SQLException { return applications.list(); }
    public List<Premise> premises() throws SQLException { return premises.list(); }
    public List<Reservation> reservations(long id) throws SQLException { return premises.reservations(id); }
    public List<OfferItem> items(long id) throws SQLException { return offers.items(id); }
    public List<LeaseContract> contracts(long id) throws SQLException { return contracts.contracts(id); }

    public Demo runDemo() throws SQLException {
        return db.transaction(() -> {
            TenantData data = new TenantData("ООО Пример", "7700000001", "Иван Иванов",
                    "+79000000001", "office@example.ru");
            YearMonth month = YearMonth.now(clock).plusMonths(1);
            for (int i = 0; i < 12; i++, month = month.plusMonths(1)) {
                RentalRequest request = new RentalRequest("Разработка программного обеспечения",
                        BigDecimal.valueOf(40), BigDecimal.valueOf(70), 2, BigDecimal.valueOf(80000),
                        new RentalPeriod(month.atDay(1), month.atEndOfMonth()));
                Application preview = new Application(0, new Tenant(0, data), now(), request);
                List<Candidate> options = findAvailablePremises(preview, now());
                if (options.isEmpty()) {
                    continue;
                }
                Application app = registerApplication(data, request);
                String number = options.getFirst().premise().number();
                reservePremise(app.id(), number, Duration.ofDays(3));
                CommercialOffer offer = generateCommercialOffer(app.id(), List.of(number), 14, Map.of());
                LeaseContract draft = prepareContract(offer.items().getFirst().id(), "ДЕМО-" + app.id());
                LeaseContract signed = updatePremiseAndLease(draft.id());
                return new Demo(applications.get(app.id()), options,
                        reservations(app.id()).getFirst(), offer, signed, findAvailablePremises(app, now()));
            }
            throw new IllegalArgumentException("На ближайшие 12 месяцев нет подходящих помещений");
        });
    }
}
