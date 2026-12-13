-- PostgreSQL 18. Выполнить в пустой базе business_center в кодировке UTF-8.
-- Предложение и его позиции сохраняются в одной транзакции.
BEGIN;
SET LOCAL search_path = public;

CREATE TABLE tenant (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name            varchar(255) NOT NULL CHECK (btrim(name) <> ''),
    inn             varchar(12) NOT NULL UNIQUE CHECK (inn ~ '^([0-9]{10}|[0-9]{12})$'),
    contact_person  varchar(150) NOT NULL CHECK (btrim(contact_person) <> ''),
    phone           varchar(30) NOT NULL CHECK (btrim(phone) <> ''),
    email           varchar(254)
);

CREATE TABLE premise (
    id                  bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    number              varchar(20) NOT NULL UNIQUE CHECK (btrim(number) <> ''),
    floor               integer NOT NULL,
    area                numeric(10,2) NOT NULL CHECK (area > 0 AND area <> 'NaN'),
    base_monthly_rate   numeric(12,2) NOT NULL CHECK (base_monthly_rate > 0 AND base_monthly_rate <> 'NaN'),
    operational_status  varchar(20) NOT NULL DEFAULT 'available'
        CHECK (operational_status IN ('available', 'maintenance'))
);

CREATE TABLE application (
    id                  bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id           bigint NOT NULL REFERENCES tenant(id) ON DELETE RESTRICT,
    created_at          timestamp NOT NULL DEFAULT localtimestamp,
    activity_type       varchar(255) NOT NULL CHECK (btrim(activity_type) <> ''),
    min_area            numeric(10,2) NOT NULL,
    max_area            numeric(10,2) NOT NULL,
    preferred_floor     integer,
    max_monthly_budget  numeric(14,2) NOT NULL,
    rental_start_date   date NOT NULL,
    rental_end_date     date NOT NULL,
    status              varchar(20) NOT NULL DEFAULT 'new'
        CHECK (status IN ('new', 'contract_signed')),
    CONSTRAINT application_area CHECK (min_area > 0 AND min_area <= max_area AND max_area <> 'NaN'),
    CONSTRAINT application_budget CHECK (max_monthly_budget > 0 AND max_monthly_budget <> 'NaN'),
    CONSTRAINT application_dates CHECK (rental_start_date <= rental_end_date)
);

CREATE TABLE reservation (
    id                  bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    application_id      bigint NOT NULL REFERENCES application(id) ON DELETE RESTRICT,
    premise_id          bigint NOT NULL REFERENCES premise(id) ON DELETE RESTRICT,
    created_at          timestamp NOT NULL DEFAULT localtimestamp,
    rental_start_date   date NOT NULL,
    rental_end_date     date NOT NULL,
    expires_at          timestamp NOT NULL,
    status              varchar(20) NOT NULL DEFAULT 'active'
        CHECK (status IN ('active', 'converted', 'cancelled')),
    CONSTRAINT reservation_dates CHECK (rental_start_date <= rental_end_date),
    CONSTRAINT reservation_duration CHECK (expires_at > created_at)
);

CREATE TABLE commercial_offer (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    application_id  bigint NOT NULL REFERENCES application(id) ON DELETE RESTRICT,
    created_at      timestamp NOT NULL DEFAULT localtimestamp,
    valid_until     timestamp NOT NULL,
    status          varchar(20) NOT NULL DEFAULT 'formed' CHECK (status = 'formed'),
    CONSTRAINT offer_duration CHECK (valid_until > created_at)
);

CREATE TABLE commercial_offer_item (
    id                   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    commercial_offer_id  bigint NOT NULL REFERENCES commercial_offer(id) ON DELETE CASCADE,
    premise_id           bigint NOT NULL REFERENCES premise(id) ON DELETE RESTRICT,
    monthly_rate         numeric(12,2) NOT NULL CHECK (monthly_rate > 0 AND monthly_rate <> 'NaN'),
    rental_start_date    date NOT NULL,
    rental_end_date      date NOT NULL,
    CONSTRAINT item_dates CHECK (rental_start_date <= rental_end_date),
    CONSTRAINT one_premise_per_offer UNIQUE (commercial_offer_id, premise_id)
);

CREATE TABLE lease_contract (
    id                        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    commercial_offer_item_id  bigint NOT NULL UNIQUE REFERENCES commercial_offer_item(id) ON DELETE RESTRICT,
    number                    varchar(40) NOT NULL UNIQUE CHECK (btrim(number) <> ''),
    created_at                timestamp NOT NULL DEFAULT localtimestamp,
    signed_at                 timestamp,
    status                    varchar(20) NOT NULL DEFAULT 'draft' CHECK (status IN ('draft', 'signed')),
    CONSTRAINT contract_signature CHECK (
        (status = 'draft' AND signed_at IS NULL) OR
        (status = 'signed' AND signed_at IS NOT NULL AND signed_at >= created_at)
    )
);

-- Подбор помещений и поиск занятых интервалов.
CREATE INDEX premise_search_idx ON premise (operational_status, area);
CREATE INDEX reservation_active_idx ON reservation (premise_id, expires_at)
    WHERE status = 'active';
CREATE INDEX item_period_idx ON commercial_offer_item (premise_id, rental_start_date, rental_end_date);

-- Поиск документов арендатора и обработка резервов одной заявки.
CREATE INDEX application_tenant_idx ON application (tenant_id);
CREATE INDEX reservation_application_idx ON reservation (application_id);
CREATE INDEX offer_application_idx ON commercial_offer (application_id);

-- У сформированного предложения должна остаться хотя бы одна позиция.
-- Проверка отложена, так как первой вставляется строка самого предложения.
CREATE FUNCTION check_offer_items() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE
    offer_id bigint;
BEGIN
    IF TG_TABLE_NAME = 'commercial_offer' THEN
        offer_id := NEW.id;
    ELSE
        offer_id := OLD.commercial_offer_id;
    END IF;
    PERFORM 1 FROM commercial_offer WHERE id = offer_id FOR NO KEY UPDATE;
    IF FOUND AND NOT EXISTS (
        SELECT 1 FROM commercial_offer_item WHERE commercial_offer_id = offer_id
    ) THEN
        RAISE EXCEPTION 'В предложении % нет позиций', offer_id USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER offer_has_items
AFTER INSERT OR UPDATE ON commercial_offer
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_offer_items();

CREATE CONSTRAINT TRIGGER offer_keeps_items
AFTER DELETE OR UPDATE ON commercial_offer_item
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_offer_items();

-- Для пересмотра условий формируется новое предложение.
CREATE FUNCTION protect_item() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW IS DISTINCT FROM OLD THEN
        RAISE EXCEPTION 'Изменение условий позиции % не допускается', OLD.id USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER preserve_offer_item BEFORE UPDATE ON commercial_offer_item
FOR EACH ROW EXECUTE FUNCTION protect_item();

-- Даты аренды включают обе границы. Срок резерва заканчивается в момент expires_at.
-- При READ COMMITTED блокировка строки помещения упорядочивает одновременные операции.
CREATE FUNCTION check_occupancy() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE
    room_id bigint;
    request_id bigint;
    date_from date;
    date_to date;
    operation_time timestamp;
    skip_reservation bigint;
    skip_contract bigint;
    room_status varchar(20);
BEGIN
    IF TG_TABLE_NAME = 'reservation' THEN
        IF NEW.status <> 'active' THEN RETURN NEW; END IF;
        room_id := NEW.premise_id;
        date_from := NEW.rental_start_date;
        date_to := NEW.rental_end_date;
        operation_time := NEW.created_at;
        skip_reservation := NEW.id;
    ELSE
        IF NEW.status <> 'signed' THEN RETURN NEW; END IF;
        SELECT i.premise_id, o.application_id, i.rental_start_date, i.rental_end_date
          INTO room_id, request_id, date_from, date_to
          FROM commercial_offer_item i
          JOIN commercial_offer o ON o.id = i.commercial_offer_id
         WHERE i.id = NEW.commercial_offer_item_id;
        IF NOT FOUND THEN RETURN NEW; END IF;  -- Отсутствующую позицию отклонит внешний ключ.
        operation_time := NEW.signed_at;
        skip_contract := NEW.id;
    END IF;

    SELECT operational_status INTO room_status FROM premise WHERE id = room_id FOR NO KEY UPDATE;
    IF room_status <> 'available' THEN
        RAISE EXCEPTION 'Помещение % недоступно для сдачи', room_id USING ERRCODE = '23514';
    END IF;

    -- При подписании допускается действующий резерв самой заявки.
    IF EXISTS (
        SELECT 1 FROM reservation r
         WHERE r.premise_id = room_id AND r.status = 'active'
           AND r.id IS DISTINCT FROM skip_reservation
           AND r.application_id IS DISTINCT FROM request_id
           AND r.expires_at > operation_time
           AND r.rental_start_date <= date_to AND r.rental_end_date >= date_from
    ) THEN
        RAISE EXCEPTION 'Помещение % уже зарезервировано', room_id USING ERRCODE = '23P01';
    END IF;

    IF EXISTS (
        SELECT 1 FROM commercial_offer_item i
        JOIN lease_contract c ON c.commercial_offer_item_id = i.id
         WHERE i.premise_id = room_id AND c.status = 'signed'
           AND c.id IS DISTINCT FROM skip_contract
           AND i.rental_start_date <= date_to AND i.rental_end_date >= date_from
    ) THEN
        RAISE EXCEPTION 'По помещению % уже заключён договор на данный период', room_id
            USING ERRCODE = '23P01';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER check_reservation BEFORE INSERT OR UPDATE ON reservation
FOR EACH ROW EXECUTE FUNCTION check_occupancy();

CREATE TRIGGER check_lease BEFORE INSERT OR UPDATE ON lease_contract
FOR EACH ROW EXECUTE FUNCTION check_occupancy();

COMMIT;
