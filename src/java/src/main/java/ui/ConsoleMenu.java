package ui;

import model.*;
import service.RentalOffice;

import java.io.BufferedReader;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class ConsoleMenu {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm:ss");
    private static final String MENU = """

            Управление коммерческой недвижимостью бизнес-центра
            1. Зарегистрировать заявку
            2. Подобрать свободные помещения
            3. Зарезервировать помещение
            4. Сформировать коммерческое предложение
            5. Подготовить договор
            6. Зафиксировать подписание договора
            7. Просмотреть заявки и документы
            8. Просмотреть помещения
            9. Запустить демонстрационный сценарий с сохранением в БД
            0. Выход
            """;
    private final BufferedReader input = new BufferedReader(new InputStreamReader(System.in));
    private final RentalOffice office;

    public ConsoleMenu(RentalOffice office) {
        this.office = office;
    }

    public static String message(SQLException error) {
        String state = Objects.toString(error.getSQLState(), "");
        return switch (state) {
            case "28P01", "28000" -> "Проверьте DB_USER и DB_PASSWORD";
            case "3D000" -> "База данных не найдена. Проверьте DB_NAME";
            case "42P01" -> "Таблица не найдена. Выполните db/schema.sql в выбранной базе";
            case "23505" -> "Повторяющийся номер или по выбранной позиции уже существует договор";
            case "23503" -> "Связанная запись не найдена";
            case "23514" -> "Нарушено ограничение на значения полей или состояние помещения";
            case "23P01" -> "Помещение уже занято на выбранный период";
            case "22001", "22003" -> "Превышена допустимая длина строки или величина числа";
            case "42501" -> "Недостаточно прав для работы с базой";
            default -> state.startsWith("08") ? "Нет соединения с PostgreSQL. Проверьте сервер и параметры .env"
                    : "Ошибка PostgreSQL, код " + state;
        };
    }

    public void run() throws IOException, SQLException {
        while (true) {
            System.out.print(MENU);
            try {
                switch (ask("Выберите действие")) {
                    case "0" -> { return; }
                    case "1" -> register();
                    case "2" -> showCandidates(office.findAvailablePremises(id("заявки")));
                    case "3" -> showReservation(office.reservePremise(id("заявки"), ask("Номер помещения"),
                            Duration.ofHours(Integer.parseInt(ask("Срок резерва в часах")))));
                    case "4" -> offer();
                    case "5" -> showContract(office.prepareContract(id("позиции предложения"), ask("Номер договора")));
                    case "6" -> showContract(office.updatePremiseAndLease(id("договора")));
                    case "7" -> documents();
                    case "8" -> rooms();
                    case "9" -> demo();
                    default -> System.out.println("Выберите пункт от 0 до 9");
                }
            } catch (NumberFormatException e) {
                System.out.println("Ошибка: некорректное число");
            } catch (DateTimeException | ArithmeticException e) {
                System.out.println("Ошибка: проверьте даты и длительность");
            } catch (IllegalArgumentException e) {
                System.out.println("Ошибка: " + e.getMessage());
            } catch (SQLException e) {
                if (Objects.toString(e.getSQLState(), "").startsWith("08")) {
                    throw e;
                }
                System.out.println("Ошибка: " + message(e));
            }
        }
    }

    private String ask(String label) throws IOException {
        System.out.print(label + ": ");
        System.out.flush();
        String text = System.console() == null ? input.readLine() : System.console().readLine();
        if (text == null) {
            throw new EOFException();
        }
        return text.strip();
    }

    private long id(String what) throws IOException {
        return Long.parseLong(ask("ID " + what));
    }

    private BigDecimal decimal(String value) {
        return new BigDecimal(value.replace(',', '.'));
    }

    private void register() throws IOException, SQLException {
        String name = ask("Арендатор");
        String inn = ask("ИНН");
        String contact = ask("Контактное лицо");
        String phone = ask("Телефон");
        String email = ask("Электронная почта (можно пропустить)");
        TenantData tenant = new TenantData(name, inn, contact, phone, email.isBlank() ? null : email);
        String type = ask("Вид деятельности");
        BigDecimal min = decimal(ask("Минимальная площадь, м²"));
        BigDecimal max = decimal(ask("Максимальная площадь, м²"));
        String floor = ask("Предпочтительный этаж (можно пропустить)");
        BigDecimal budget = decimal(ask("Бюджет в месяц, руб."));
        LocalDate start = LocalDate.parse(ask("Начало аренды (ГГГГ-ММ-ДД)"));
        LocalDate end = LocalDate.parse(ask("Окончание аренды (ГГГГ-ММ-ДД)"));
        RentalRequest request = new RentalRequest(type, min, max, floor.isBlank() ? null : Integer.valueOf(floor),
                budget, new RentalPeriod(start, end));
        showApplication(office.registerApplication(tenant, request));
    }

    private void offer() throws IOException, SQLException {
        long app = id("заявки");
        List<String> numbers = Arrays.stream(ask("Номера помещений через запятую").split(","))
                .map(String::strip).filter(s -> !s.isEmpty()).toList();
        Map<String, BigDecimal> rates = new HashMap<>();
        for (String number : numbers) {
            String value = ask("Ставка для " + number + " за м² (Enter для базовой)");
            if (!value.isBlank()) {
                rates.put(number, decimal(value));
            }
        }
        int days = Integer.parseInt(ask("Срок действия предложения в днях"));
        showOffer(office.generateCommercialOffer(app, numbers, days, rates));
    }

    private void documents() throws SQLException {
        List<Application> apps = office.applications();
        if (apps.isEmpty()) {
            System.out.println("Заявок нет");
        }
        for (Application app : apps) {
            showApplication(app);
            for (Reservation r : office.reservations(app.id())) {
                showReservation(r);
            }
            for (OfferItem item : office.items(app.id())) {
                showItem(item);
            }
            for (LeaseContract c : office.contracts(app.id())) {
                showContract(c);
            }
        }
    }

    private void rooms() throws SQLException {
        List<Premise> rooms = office.premises();
        if (rooms.isEmpty()) {
            System.out.println("Помещений нет. Выполните db/seed.sql");
        }
        for (Premise p : rooms) {
            System.out.printf("%s | этаж %d | %s м² | %s руб./м² | %s%n",
                    p.number(), p.floor(), p.area(), p.baseMonthlyRate(), p.operationalStatus());
        }
    }

    private void demo() throws SQLException {
        RentalOffice.Demo result = office.runDemo();
        System.out.println("Подбор до резервирования");
        showCandidates(result.candidates());
        showOffer(result.offer());
        showApplication(result.application());
        showReservation(result.reservation());
        showContract(result.contract());
        System.out.println("Свободные помещения после подписания");
        showCandidates(result.remaining());
    }

    private static void showApplication(Application app) {
        RentalPeriod period = app.requirements().period();
        System.out.printf("Заявка ID %d | %s | %s по %s | %s%n", app.id(), app.tenant().data().name(),
                period.start(), period.end(), app.status());
    }

    private static void showCandidates(List<Candidate> options) {
        if (options.isEmpty()) {
            System.out.println("Подходящих помещений нет");
        }
        for (Candidate c : options) {
            System.out.printf(Locale.ROOT, "Помещение %s | этаж %d | %.2f руб./мес.%n",
                    c.premise().number(), c.premise().floor(), c.monthlyCost());
        }
    }

    private static void showReservation(Reservation r) {
        String status = "active".equals(r.status()) && !r.blocksAt(LocalDateTime.now()) ? "истёк" : r.status();
        System.out.printf("  Резерв ID %d | помещение %s | до %s | %s%n",
                r.id(), r.premise().number(), r.expiresAt().format(TIME), status);
    }

    private static void showOffer(CommercialOffer offer) {
        System.out.printf("Предложение ID %d | действует до %s%n", offer.id(), offer.validUntil().format(TIME));
        offer.items().forEach(ConsoleMenu::showItem);
    }

    private static void showItem(OfferItem item) {
        System.out.printf(Locale.ROOT, "  Предложение ID %d | позиция ID %d | помещение %s | %.2f руб./мес. | %d мес. | %.2f руб.%n",
                item.offer().id(), item.id(), item.premise().number(), item.monthlyCost(), item.months(), item.totalCost());
    }

    private static void showContract(LeaseContract c) {
        System.out.printf("  Договор ID %d | %s | помещение %s | %s%s%n", c.id(), c.number(),
                c.premise().number(), c.status(), c.signedAt() == null ? "" : " | " + c.signedAt().format(TIME));
    }
}
