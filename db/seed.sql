BEGIN;
SET LOCAL search_path = public;

DO $$
DECLARE
    tenant_key bigint;
    first_app bigint;
    second_app bigint;
    room_301 bigint;
    room_401 bigint;
    offer_key bigint;
    item_key bigint;
BEGIN
    IF EXISTS (SELECT 1 FROM tenant) OR EXISTS (SELECT 1 FROM premise) THEN
        RAISE NOTICE 'В базе уже есть данные. Загрузка пропущена.';
        RETURN;
    END IF;

    INSERT INTO premise (number, floor, area, base_monthly_rate, operational_status)
    VALUES ('201', 2, 50, 1200, 'available'),
           ('301', 3, 60, 900, 'available'),
           ('202', 2, 45, 1000, 'maintenance'),
           ('401', 4, 55, 1100, 'available'),
           ('501', 5, 90, 1250, 'available');

    SELECT id INTO room_301 FROM premise WHERE number = '301';
    SELECT id INTO room_401 FROM premise WHERE number = '401';

    INSERT INTO tenant (name, inn, contact_person, phone, email)
    VALUES ('ООО Пример', '7700000001', 'Иван Иванов', '+79000000001', 'office@example.ru')
    RETURNING id INTO tenant_key;

    INSERT INTO application (tenant_id, created_at, activity_type, min_area, max_area, preferred_floor,
                             max_monthly_budget, rental_start_date, rental_end_date)
    VALUES (tenant_key, '2026-11-02 10:00', 'Разработка программного обеспечения',
            40, 70, 2, 80000, '2026-12-01', '2026-12-31')
    RETURNING id INTO first_app;

    INSERT INTO reservation (application_id, premise_id, created_at, rental_start_date, rental_end_date, expires_at)
    VALUES (first_app, room_301, '2026-11-02 10:00', '2026-12-01', '2026-12-31', '2026-11-05 10:00');

    INSERT INTO tenant (name, inn, contact_person, phone)
    VALUES ('ООО Вектор', '7700000002', 'Анна Петрова', '+79000000002')
    RETURNING id INTO tenant_key;

    INSERT INTO application (tenant_id, created_at, activity_type, min_area, max_area,
                             max_monthly_budget, rental_start_date, rental_end_date, status)
    VALUES (tenant_key, '2026-11-10 09:00', 'Проектирование', 50, 60,
            70000, '2026-12-01', '2026-12-31', 'contract_signed')
    RETURNING id INTO second_app;

    INSERT INTO commercial_offer (application_id, created_at, valid_until)
    VALUES (second_app, '2026-11-10 11:00', '2026-11-24 11:00')
    RETURNING id INTO offer_key;

    INSERT INTO commercial_offer_item (commercial_offer_id, premise_id, monthly_rate, rental_start_date, rental_end_date)
    VALUES (offer_key, room_401, 1050, '2026-12-01', '2026-12-31')
    RETURNING id INTO item_key;

    INSERT INTO lease_contract (commercial_offer_item_id, number, created_at, signed_at, status)
    VALUES (item_key, 'АР-401', '2026-11-11 10:00', '2026-11-12 10:00', 'signed');
END;
$$;

COMMIT;
