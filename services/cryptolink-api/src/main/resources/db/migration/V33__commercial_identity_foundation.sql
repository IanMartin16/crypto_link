-- =========================================================
-- CryptoLink API v3
-- DEV-001: Commercial Identity Foundation
-- Strategy: Additive migration
-- PostgreSQL 17
-- =========================================================

SET LOCAL lock_timeout = '3s';
SET LOCAL statement_timeout = '30s';

-- =========================================================
-- 1. Consumer identity
-- =========================================================

CREATE TABLE public.cryptolink_consumers (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    consumer_type TEXT NOT NULL
        DEFAULT 'UNCLASSIFIED',

    email TEXT,

    plan TEXT,

    status TEXT NOT NULL
        DEFAULT 'PENDING_REVIEW',

    created_at TIMESTAMPTZ NOT NULL
        DEFAULT NOW(),

    updated_at TIMESTAMPTZ NOT NULL
        DEFAULT NOW(),

    CONSTRAINT ck_consumers_type
        CHECK (
            consumer_type IN (
                'EXTERNAL',
                'INTERNAL',
                'DEVELOPMENT',
                'UNCLASSIFIED'
            )
        ),

    CONSTRAINT ck_consumers_plan
        CHECK (
            plan IN ('FREE', 'BUSINESS', 'PRO')
        ),

    CONSTRAINT ck_consumers_status
        CHECK (
            status IN (
                'ACTIVE',
                'SUSPENDED',
                'DISABLED',
                'PENDING_REVIEW'
            )
        ),

    CONSTRAINT ck_consumers_active_identity
        CHECK (
            status <> 'ACTIVE'
            OR (
                consumer_type <> 'UNCLASSIFIED'
                AND (
                    consumer_type <> 'EXTERNAL'
                    OR plan IS NOT NULL
                )
            )
        )
);

-- =========================================================
-- 2. Extend API key management
-- =========================================================

ALTER TABLE public.cryptolink_api_keys
    ADD COLUMN credential_id UUID,
    ADD COLUMN consumer_id UUID,
    ADD COLUMN key_hash BYTEA,
    ADD COLUMN key_prefix TEXT,
    ADD COLUMN revoked_at TIMESTAMPTZ;

ALTER TABLE public.cryptolink_api_keys
    ADD CONSTRAINT fk_api_keys_consumer
        FOREIGN KEY (consumer_id)
        REFERENCES public.cryptolink_consumers(id),

    ADD CONSTRAINT uq_api_keys_credential_id
        UNIQUE (credential_id),

    ADD CONSTRAINT uq_api_keys_hash
        UNIQUE (key_hash),

    ADD CONSTRAINT ck_api_keys_hash_length
        CHECK (octet_length(key_hash) = 32);

CREATE INDEX idx_api_keys_consumer_id
    ON public.cryptolink_api_keys (consumer_id);

-- =========================================================
-- 3. Extend commercial fulfillment
-- =========================================================

ALTER TABLE public.cryptolink_fulfillments
    ADD COLUMN consumer_id UUID;

ALTER TABLE public.cryptolink_fulfillments
    ADD CONSTRAINT fk_fulfillments_consumer
        FOREIGN KEY (consumer_id)
        REFERENCES public.cryptolink_consumers(id);

CREATE INDEX idx_fulfillments_consumer_id
    ON public.cryptolink_fulfillments (consumer_id);

-- =========================================================
-- End of commercial identity foundation
-- =========================================================