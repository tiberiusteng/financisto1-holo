CREATE INDEX IF NOT EXISTS transaction_location_usage_idx ON transactions (location_id, is_template, datetime);
CREATE INDEX IF NOT EXISTS transaction_payee_usage_idx ON transactions (payee_id, is_template, datetime);
CREATE INDEX IF NOT EXISTS transaction_project_usage_idx ON transactions (project_id, is_template, datetime);
