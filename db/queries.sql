SELECT a.id AS application_id, t.id AS tenant_id, t.name, t.inn, a.activity_type,
       a.min_area, a.max_area, a.preferred_floor, a.max_monthly_budget,
       a.rental_start_date, a.rental_end_date, a.status
FROM application a JOIN tenant t ON t.id = a.tenant_id
ORDER BY a.id;

WITH rooms AS (
    SELECT a.id AS application_id, p.id AS premise_id, p.number, p.floor,
           a.preferred_floor IS NULL OR a.preferred_floor = p.floor AS floor_match,
           round(p.area * p.base_monthly_rate, 2) AS monthly_cost,
           CASE
               WHEN p.operational_status <> 'available' THEN 'maintenance'
               WHEN p.area NOT BETWEEN a.min_area AND a.max_area THEN 'area'
               WHEN p.area * p.base_monthly_rate > a.max_monthly_budget THEN 'budget'
               WHEN EXISTS (
                   SELECT FROM commercial_offer_item i
                   JOIN lease_contract c ON c.commercial_offer_item_id = i.id
                   WHERE i.premise_id = p.id AND c.status = 'signed'
                     AND i.rental_start_date <= a.rental_end_date AND i.rental_end_date >= a.rental_start_date
               ) THEN 'leased'
               WHEN EXISTS (
                   SELECT FROM reservation r
                   WHERE r.premise_id = p.id AND r.status = 'active' AND r.expires_at > localtimestamp
                     AND r.rental_start_date <= a.rental_end_date AND r.rental_end_date >= a.rental_start_date
               ) THEN 'reserved'
               ELSE 'available'
           END AS availability
    FROM application a CROSS JOIN premise p
)
SELECT * FROM rooms
ORDER BY application_id, (availability = 'available') DESC, floor_match DESC, monthly_cost, number;

SELECT r.id AS reservation_id, r.application_id, p.number, r.created_at, r.expires_at,
       r.rental_start_date, r.rental_end_date, r.status,
       r.status = 'active' AND r.expires_at > localtimestamp AS is_active
FROM reservation r JOIN premise p ON p.id = r.premise_id
ORDER BY r.id;

WITH prices AS (
    SELECT o.application_id, o.id AS offer_id, o.status, o.created_at, o.valid_until, i.id AS item_id,
           p.number, p.area, i.monthly_rate, i.rental_start_date, i.rental_end_date,
           p.area * i.monthly_rate AS cost,
           greatest(1, (extract(year FROM i.rental_end_date + 1) - extract(year FROM i.rental_start_date)) * 12
               + extract(month FROM i.rental_end_date + 1) - extract(month FROM i.rental_start_date)
               + CASE WHEN extract(day FROM i.rental_end_date + 1) > extract(day FROM i.rental_start_date)
                      THEN 1 ELSE 0 END) AS months
    FROM commercial_offer o JOIN commercial_offer_item i ON i.commercial_offer_id = o.id
    JOIN premise p ON p.id = i.premise_id
)
SELECT application_id, offer_id, item_id, status, created_at, valid_until, number, area, monthly_rate,
       rental_start_date, rental_end_date, months, round(cost, 2) AS monthly_cost,
       round(cost * months, 2) AS total_cost
FROM prices ORDER BY offer_id, item_id;

SELECT c.id AS contract_id, c.number AS contract_number, c.status AS contract_status, c.signed_at,
       a.id AS application_id, a.status AS application_status, t.name, p.number AS room_number,
       i.rental_start_date, i.rental_end_date, i.monthly_rate,
       r.id AS reservation_id, rp.number AS reserved_room, r.status AS reservation_status
FROM lease_contract c
JOIN commercial_offer_item i ON i.id = c.commercial_offer_item_id
JOIN commercial_offer o ON o.id = i.commercial_offer_id
JOIN application a ON a.id = o.application_id
JOIN tenant t ON t.id = a.tenant_id
JOIN premise p ON p.id = i.premise_id
LEFT JOIN reservation r ON r.application_id = a.id
LEFT JOIN premise rp ON rp.id = r.premise_id
ORDER BY c.id, r.id;
