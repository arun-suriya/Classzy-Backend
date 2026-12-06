-- Subscription payments can carry the invoice they settle and the date that invoice was raised.
ALTER TABLE payments ADD COLUMN invoice_no   VARCHAR(40);
ALTER TABLE payments ADD COLUMN invoice_date DATE;
CREATE INDEX ix_payments_invoice_no ON payments (invoice_no);

-- Back-fill payments that were recorded through "Mark as Paid" on an invoice.
UPDATE payments p SET invoice_no = i.invoice_no, invoice_date = i.issue_date
  FROM invoices i WHERE i.payment_id = p.id;
