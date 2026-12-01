-- =====================================================================
-- Concurrency check of the reservation locking pattern (DEC-T14).
-- Setup part: run once. Then start N clients in parallel that each CALL
-- tre_dbtest.try_reserve(...). Only as many succeed as stock allows.
-- The procedure mirrors what inventory-service will do in Java/JPA:
--   1) lock the balance row FOR UPDATE, 2) check available, 3) insert
--   reservation + bump reserved_qty, 4) commit.
-- =====================================================================
USE tre_inventory;
DELETE FROM stock_balance WHERE variant_id = 1 AND location_id = 4;
INSERT INTO stock_balance (variant_id, location_id, zone, on_hand_qty) VALUES (1, 4, 'SALEABLE', 10.000);

DROP PROCEDURE IF EXISTS tre_dbtest.try_reserve;
DELIMITER $$
CREATE PROCEDURE tre_dbtest.try_reserve(IN p_ref VARCHAR(60), IN p_qty DECIMAL(15,3), OUT p_result VARCHAR(20))
BEGIN
    DECLARE v_available DECIMAL(15,3);
    DECLARE v_balance_id BIGINT UNSIGNED;
    START TRANSACTION;
    SELECT id, available_qty INTO v_balance_id, v_available
      FROM tre_inventory.stock_balance
     WHERE variant_id = 1 AND location_id = 4 AND zone = 'SALEABLE'
       FOR UPDATE;
    DO SLEEP(0.05);  -- widen the race window on purpose
    IF v_available >= p_qty THEN
        INSERT INTO tre_inventory.stock_reservation (source_service, source_ref_type, source_ref_id, variant_id, location_id, quantity, expires_at, created_by)
        VALUES ('sales-service', 'POS_BILL_LINE', p_ref, 1, 4, p_qty, NOW(6) + INTERVAL 20 MINUTE, 'concurrency-test');
        UPDATE tre_inventory.stock_balance SET reserved_qty = reserved_qty + p_qty WHERE id = v_balance_id;
        COMMIT;
        SET p_result = 'RESERVED';
    ELSE
        ROLLBACK;
        SET p_result = 'INSUFFICIENT';
    END IF;
END$$
DELIMITER ;
