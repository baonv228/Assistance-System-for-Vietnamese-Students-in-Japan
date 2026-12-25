-- V45: "Bảng lương tháng (ước tính)" of Sổ làm thêm: the monthly payslip estimate after withholding tax, resident tax
-- and payroll-deducted insurance (contract docs/contribution/so-lam-them-hop-dong-luong-sau-thue.md §4, decision Q-01 A).
--
-- No new table (the user forbade new tables): every value belongs to exactly one existing row and is read and written
-- whole by the application, never filtered by one of its fields, so it is one JSON column on that row:
--   work_places.payroll_settings  = how this place pays and what it withholds (contract §4.1, PlacePayroll);
--   work_member_settings.tax_settings = the member's general tax settings (§4.2, MemberTax);
--   work_pay_records.deductions   = the deductions typed from a real payslip (§4.3, RecordedDeductions).
-- NULL = never saved. Every detail rule (enum names, ranges, sharing a payslip with another place) is checked in Java
-- (contract §6); the CHECKs only keep the values valid JSON. The rows already go away with their place / member
-- (FK cascades, "Xóa tài khoản"), so nothing else is needed.
--
-- Constraint names must not clash with the existing ones of these tables (ck_wp_dates, ck_wp_color, ck_wp_category of
-- V32; ck_wpr_values of V33); MySQL keeps CHECK names unique per schema.
--
-- The application keeps working on a database without V45: only the payroll features answer 503 WMSG-11
-- (feature/work/WorkPayrollSchema).

ALTER TABLE work_places
  ADD COLUMN payroll_settings JSON NULL,
  ADD CONSTRAINT ck_wp_payroll_json CHECK (payroll_settings IS NULL OR JSON_VALID(payroll_settings));

ALTER TABLE work_member_settings
  ADD COLUMN tax_settings JSON NULL,
  ADD CONSTRAINT ck_wms_tax_json CHECK (tax_settings IS NULL OR JSON_VALID(tax_settings));

ALTER TABLE work_pay_records
  ADD COLUMN deductions JSON NULL,
  ADD CONSTRAINT ck_wpr_deductions_json CHECK (deductions IS NULL OR JSON_VALID(deductions));
