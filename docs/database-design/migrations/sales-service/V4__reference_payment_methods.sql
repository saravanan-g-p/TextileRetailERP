-- =====================================================================
-- sales-service  ·  V4__reference_payment_methods.sql   (BR-POS-04)
-- =====================================================================
INSERT INTO payment_method (code, name, is_cash, requires_reference, allows_refund, sort_order) VALUES
 ('CASH','Cash',TRUE,FALSE,TRUE,1),
 ('CARD','Card (standalone terminal)',FALSE,TRUE,TRUE,2),
 ('UPI','UPI',FALSE,TRUE,TRUE,3),
 ('CREDIT_NOTE','Credit note',FALSE,TRUE,FALSE,4);
