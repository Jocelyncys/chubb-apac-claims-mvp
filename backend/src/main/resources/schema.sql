CREATE TABLE IF NOT EXISTS claims (
  id UUID PRIMARY KEY,
  market VARCHAR(2) NOT NULL,
  currency VARCHAR(3) NOT NULL,
  line VARCHAR(12) NOT NULL,
  status VARCHAR(24) NOT NULL,
  estimated_amount DECIMAL(16,2) NOT NULL CHECK (estimated_amount > 0),
  claimant_ref VARCHAR(40) NOT NULL,
  assignee_ref VARCHAR(40),
  description VARCHAR(1000) NOT NULL,
  info_request VARCHAR(1000),
  info_response VARCHAR(1000),
  decision_reason VARCHAR(1000),
  attachment_name VARCHAR(120),
  attachment_content BLOB,
  version BIGINT NOT NULL,
  updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

ALTER TABLE claims ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(128);
CREATE UNIQUE INDEX IF NOT EXISTS claims_owner_idempotency ON claims (claimant_ref, idempotency_key);

CREATE TABLE IF NOT EXISTS claim_outbox (
  sequence_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  claim_id UUID NOT NULL,
  payload CLOB NOT NULL
);

CREATE TABLE IF NOT EXISTS claim_events (
  event_id UUID PRIMARY KEY,
  claim_id UUID NOT NULL,
  claim_version BIGINT NOT NULL,
  correlation_id UUID NOT NULL,
  event_type VARCHAR(40) NOT NULL,
  status VARCHAR(24) NOT NULL,
  actor_ref VARCHAR(40) NOT NULL,
  occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
  UNIQUE (claim_id, claim_version)
);

CREATE TABLE IF NOT EXISTS claim_exposure (
  claim_id UUID PRIMARY KEY,
  claim_version BIGINT NOT NULL,
  market VARCHAR(2) NOT NULL,
  currency VARCHAR(3) NOT NULL,
  estimated_amount DECIMAL(16,2) NOT NULL,
  is_open BOOLEAN NOT NULL
);
