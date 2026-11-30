-- V6: Batch Harvest Targets, Expected Market Price, and Batch-Linked Expenses

ALTER TABLE fish_batches
    ADD COLUMN IF NOT EXISTS target_harvest_weight_grams DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS expected_market_price_per_kg NUMERIC(10, 2);

ALTER TABLE poultry_batches
    ADD COLUMN IF NOT EXISTS target_harvest_weight_grams DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS expected_market_price_per_kg NUMERIC(10, 2);

ALTER TABLE expense_records
    ADD COLUMN IF NOT EXISTS batch_id UUID;

CREATE INDEX IF NOT EXISTS idx_expense_records_batch_id
    ON expense_records(batch_id);
