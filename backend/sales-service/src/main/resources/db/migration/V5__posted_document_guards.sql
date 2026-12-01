-- =====================================================================
-- sales-service  ·  V5__posted_document_guards.sql
-- A posted tax invoice is never edited or deleted (GST: corrections go
-- through credit notes / voids). The application user has DELETE for
-- draft tables, so these triggers are the database backstop for posted
-- documents. Only lifecycle columns may change:
--   sales_invoice      status, stock_status, void fields, version, updated_at
--   sales_invoice_line returned_qty (returns)
--   tender, credit_note_redemption, discount_override: insert-only
-- =====================================================================
DELIMITER $$
CREATE TRIGGER trg_sales_invoice_no_delete BEFORE DELETE ON sales_invoice
FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'sales_invoice cannot be deleted; void it or issue a credit note';
END$$
CREATE TRIGGER trg_sales_invoice_fixed BEFORE UPDATE ON sales_invoice
FOR EACH ROW BEGIN
    IF NOT (NEW.invoice_number <=> OLD.invoice_number AND NEW.fy_code <=> OLD.fy_code AND NEW.location_id <=> OLD.location_id
        AND NEW.seller_gstin <=> OLD.seller_gstin AND NEW.seller_state_code <=> OLD.seller_state_code
        AND NEW.terminal_id <=> OLD.terminal_id AND NEW.shift_id <=> OLD.shift_id AND NEW.bill_id <=> OLD.bill_id
        AND NEW.invoice_date <=> OLD.invoice_date AND NEW.invoiced_at <=> OLD.invoiced_at AND NEW.invoice_type <=> OLD.invoice_type
        AND NEW.customer_id <=> OLD.customer_id AND NEW.customer_name <=> OLD.customer_name AND NEW.customer_gstin <=> OLD.customer_gstin
        AND NEW.place_of_supply_state <=> OLD.place_of_supply_state AND NEW.supply_type <=> OLD.supply_type
        AND NEW.gross_amount <=> OLD.gross_amount AND NEW.line_discount_total <=> OLD.line_discount_total
        AND NEW.bill_discount_total <=> OLD.bill_discount_total AND NEW.taxable_total <=> OLD.taxable_total
        AND NEW.cgst_total <=> OLD.cgst_total AND NEW.sgst_total <=> OLD.sgst_total AND NEW.igst_total <=> OLD.igst_total
        AND NEW.cess_total <=> OLD.cess_total AND NEW.round_off <=> OLD.round_off AND NEW.net_total <=> OLD.net_total
        AND NEW.cashier_user_id <=> OLD.cashier_user_id AND NEW.created_at <=> OLD.created_at) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'posted sales_invoice content is fixed; only its status may change';
    END IF;
END$$
CREATE TRIGGER trg_sales_invoice_line_no_delete BEFORE DELETE ON sales_invoice_line
FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'sales_invoice_line cannot be deleted';
END$$
CREATE TRIGGER trg_sales_invoice_line_fixed BEFORE UPDATE ON sales_invoice_line
FOR EACH ROW BEGIN
    IF NOT (NEW.sales_invoice_id <=> OLD.sales_invoice_id AND NEW.line_no <=> OLD.line_no AND NEW.bill_line_id <=> OLD.bill_line_id
        AND NEW.variant_id <=> OLD.variant_id AND NEW.sku_code <=> OLD.sku_code AND NEW.description <=> OLD.description
        AND NEW.hsn_code <=> OLD.hsn_code AND NEW.roll_id <=> OLD.roll_id AND NEW.roll_barcode <=> OLD.roll_barcode
        AND NEW.uom_code <=> OLD.uom_code AND NEW.quantity <=> OLD.quantity AND NEW.unit_mrp <=> OLD.unit_mrp
        AND NEW.unit_price <=> OLD.unit_price AND NEW.gross_amount <=> OLD.gross_amount
        AND NEW.line_discount_amount <=> OLD.line_discount_amount AND NEW.bill_discount_share <=> OLD.bill_discount_share
        AND NEW.net_amount <=> OLD.net_amount AND NEW.taxable_value <=> OLD.taxable_value AND NEW.tax_rule_id <=> OLD.tax_rule_id
        AND NEW.gst_rate <=> OLD.gst_rate AND NEW.cgst_amount <=> OLD.cgst_amount AND NEW.sgst_amount <=> OLD.sgst_amount
        AND NEW.igst_amount <=> OLD.igst_amount AND NEW.cess_amount <=> OLD.cess_amount
        AND NEW.reservation_id <=> OLD.reservation_id AND NEW.discount_override_id <=> OLD.discount_override_id) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'posted sales_invoice_line content is fixed; only returned_qty may change';
    END IF;
END$$
CREATE TRIGGER trg_tender_no_update BEFORE UPDATE ON tender
FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'tender is insert-only';
END$$
CREATE TRIGGER trg_tender_no_delete BEFORE DELETE ON tender
FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'tender is insert-only';
END$$
CREATE TRIGGER trg_discount_override_no_update BEFORE UPDATE ON discount_override
FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'discount_override is insert-only';
END$$
CREATE TRIGGER trg_discount_override_no_delete BEFORE DELETE ON discount_override
FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'discount_override is insert-only';
END$$
CREATE TRIGGER trg_cn_redemption_no_update BEFORE UPDATE ON credit_note_redemption
FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'credit_note_redemption is insert-only';
END$$
CREATE TRIGGER trg_cn_redemption_no_delete BEFORE DELETE ON credit_note_redemption
FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'credit_note_redemption is insert-only';
END$$
DELIMITER ;
