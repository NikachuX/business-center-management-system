package service;

import model.RentalPeriod;
import model.RentalRequest;
import model.TenantData;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

final class RegistrationValidator {
    private RegistrationValidator() {}

    static void check(TenantData data, RentalRequest request) {
        List<String> errors = new ArrayList<>();
        requireField(errors, data.name(), "арендатора", "name");
        requireField(errors, data.inn(), "арендатора", "inn");
        requireField(errors, data.contactPerson(), "арендатора", "contact_person");
        requireField(errors, data.phone(), "арендатора", "phone");

        if (data.inn() != null && !data.inn().isBlank()
                && !data.inn().strip().matches("(?:\\d{10}|\\d{12})")) {
            errors.add("ИНН должен состоять из 10 или 12 цифр");
        }
        if (data.email() != null && !data.email().isBlank() && !data.email().matches("[^@\\s]+@[^@\\s.]+(?:\\.[^@\\s.]+)+")) {
            errors.add("некорректный email");
        }

        RentalPeriod period = request.period();
        requireField(errors, request.activityType(), "заявки", "activity_type");
        requireField(errors, request.minArea(), "заявки", "min_area");
        requireField(errors, request.maxArea(), "заявки", "max_area");
        requireField(errors, request.maxMonthlyBudget(), "заявки", "max_monthly_budget");
        requireField(errors, period == null ? null : period.start(), "заявки", "rental_start_date");
        requireField(errors, period == null ? null : period.end(), "заявки", "rental_end_date");
        requirePositive(errors, request.minArea(), "min_area");
        requirePositive(errors, request.maxArea(), "max_area");
        requirePositive(errors, request.maxMonthlyBudget(), "max_monthly_budget");
        if (errors.isEmpty()) {
            if (request.minArea().compareTo(request.maxArea()) > 0) {
                errors.add("минимальная площадь больше максимальной");
            }
            if (period.start().isAfter(period.end())) {
                errors.add("дата начала аренды позже даты окончания");
            }
        }
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", errors));
        }
    }

    private static void requireField(List<String> errors, Object value, String label, String field) {
        if (value == null || (value instanceof String text && text.isBlank())) {
            errors.add("не заполнено поле " + label + ": " + field);
        }
    }

    private static void requirePositive(List<String> errors, BigDecimal value, String field) {
        if (value != null && value.stripTrailingZeros().scale() > 2) {
            errors.add("поле " + field + " должно содержать не более двух знаков после запятой");
        }
        if (value != null && value.signum() <= 0) {
            errors.add("поле заявки " + field + " должно быть положительным");
        }
    }
}
