-- Currency of money amounts. Life Simulator stored amounts as plain numbers and the browser always showed them as US
-- dollars, so "save 20,000 EGP" was displayed as "$20,000". Two nullable ISO 4217 codes fix that without touching any
-- amount: one per decision input sheet (set from what the user wrote, or edited in the table) and one per account (chosen
-- in Settings, used by the planning pages). NULL means "not named": amounts are then shown without a currency. Nothing is
-- ever converted. Idempotent and backward compatible: existing rows get NULL, no data changes.

ALTER TABLE decision_inputs ADD COLUMN IF NOT EXISTS currency_code varchar(3);
ALTER TABLE decision_inputs DROP CONSTRAINT IF EXISTS decision_inputs_currency_chk;
ALTER TABLE decision_inputs ADD CONSTRAINT decision_inputs_currency_chk
    CHECK (currency_code IS NULL OR currency_code ~ '^[A-Z]{3}$');

ALTER TABLE user_preferences ADD COLUMN IF NOT EXISTS currency_code varchar(3);
ALTER TABLE user_preferences DROP CONSTRAINT IF EXISTS user_preferences_currency_chk;
ALTER TABLE user_preferences ADD CONSTRAINT user_preferences_currency_chk
    CHECK (currency_code IS NULL OR currency_code ~ '^[A-Z]{3}$');
