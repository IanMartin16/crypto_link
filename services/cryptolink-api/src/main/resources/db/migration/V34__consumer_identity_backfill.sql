-- =========================================================
-- CryptoLink API v3
-- DEV-002: Consumer Identity Backfill
-- Strategy: Non-destructive transactional migration
-- PostgreSQL 17
-- =========================================================

SET LOCAL lock_timeout = '3s';
SET LOCAL statement_timeout = '30s';

-- =========================================================
-- 1. Prevent concurrent commercial writes
-- =========================================================

LOCK TABLE
    public.cryptolink_api_keys,
    public.cryptolink_fulfillments,
    public.cryptolink_consumers
IN SHARE ROW EXCLUSIVE MODE;

-- =========================================================
-- 2. Pre-migration integrity checks
-- =========================================================

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM public.cryptolink_api_keys
        WHERE api_key = ''
           OR api_key ~ '[[:space:][:cntrl:]]'
    ) THEN
        RAISE EXCEPTION
            'Backfill aborted: invalid API key format';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.cryptolink_api_keys
        WHERE consumer_id IS NOT NULL
           OR credential_id IS NOT NULL
           OR key_hash IS NOT NULL
           OR key_prefix IS NOT NULL
    ) THEN
        RAISE EXCEPTION
            'Backfill aborted: credentials already migrated';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.cryptolink_fulfillments
        WHERE consumer_id IS NOT NULL
    ) THEN
        RAISE EXCEPTION
            'Backfill aborted: fulfillments already migrated';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.cryptolink_consumers
    ) THEN
        RAISE EXCEPTION
            'Backfill aborted: consumers already exist';
    END IF;

    IF octet_length(
        sha256(convert_to('cryptolink-test', 'UTF8'))
    ) <> 32 THEN
        RAISE EXCEPTION
            'Backfill aborted: invalid SHA-256 length';
    END IF;
END $$;

-- =========================================================
-- 3. Build temporary identity mapping
-- =========================================================

CREATE TEMP TABLE cl_consumer_backfill
ON COMMIT DROP
AS
SELECT
    gen_random_uuid() AS consumer_id,
    gen_random_uuid() AS credential_id,

    sha256(
        convert_to(api_key, 'UTF8')
    ) AS key_hash,

    LEFT(api_key, 7) AS key_prefix,

    CASE
        WHEN UPPER(BTRIM(plan)) IN (
            'FREE', 'BUSINESS', 'PRO'
        )
        THEN UPPER(BTRIM(plan))
        ELSE NULL
    END AS normalized_plan,

    created_at

FROM public.cryptolink_api_keys;

ALTER TABLE pg_temp.cl_consumer_backfill
    ADD PRIMARY KEY (key_hash);

-- =========================================================
-- 4. Create provisional consumer identities
-- =========================================================

INSERT INTO public.cryptolink_consumers (
    id,
    consumer_type,
    email,
    plan,
    status,
    created_at,
    updated_at
)
SELECT
    consumer_id,
    'UNCLASSIFIED',
    NULL,
    normalized_plan,
    'PENDING_REVIEW',
    created_at,
    NOW()
FROM pg_temp.cl_consumer_backfill;

-- =========================================================
-- 5. Associate existing credentials
-- =========================================================

UPDATE public.cryptolink_api_keys k
SET
    credential_id = m.credential_id,
    consumer_id = m.consumer_id,
    key_hash = m.key_hash,
    key_prefix = m.key_prefix
FROM pg_temp.cl_consumer_backfill m
WHERE sha256(
    convert_to(k.api_key, 'UTF8')
) = m.key_hash;

-- =========================================================
-- 6. Associate existing commercial fulfillments
-- =========================================================

UPDATE public.cryptolink_fulfillments f
SET consumer_id = k.consumer_id
FROM public.cryptolink_api_keys k
WHERE f.api_key = k.api_key
  AND f.consumer_id IS NULL;

-- =========================================================
-- 7. Post-migration integrity checks
-- =========================================================

DO $$
DECLARE
    v_keys BIGINT;
    v_consumers BIGINT;
    v_distinct_consumers BIGINT;
BEGIN
    SELECT COUNT(*)
    INTO v_keys
    FROM public.cryptolink_api_keys;

    SELECT COUNT(*)
    INTO v_consumers
    FROM public.cryptolink_consumers;

    SELECT COUNT(DISTINCT consumer_id)
    INTO v_distinct_consumers
    FROM public.cryptolink_api_keys;

    IF v_keys <> v_consumers
       OR v_keys <> v_distinct_consumers THEN
        RAISE EXCEPTION
            'Backfill failed: consumer count mismatch';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.cryptolink_api_keys
        WHERE consumer_id IS NULL
           OR credential_id IS NULL
           OR key_hash IS NULL
           OR key_prefix IS NULL
    ) THEN
        RAISE EXCEPTION
            'Backfill failed: incomplete credential mapping';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.cryptolink_api_keys
        WHERE key_hash IS DISTINCT FROM
            sha256(convert_to(api_key, 'UTF8'))
    ) THEN
        RAISE EXCEPTION
            'Backfill failed: credential hash mismatch';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.cryptolink_fulfillments f
        JOIN public.cryptolink_api_keys k
            ON f.api_key = k.api_key
        WHERE f.consumer_id IS DISTINCT FROM k.consumer_id
    ) THEN
        RAISE EXCEPTION
            'Backfill failed: fulfillment mapping mismatch';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.cryptolink_fulfillments f
        LEFT JOIN public.cryptolink_api_keys k
            ON f.api_key = k.api_key
        WHERE k.api_key IS NULL
          AND f.consumer_id IS NOT NULL
    ) THEN
        RAISE EXCEPTION
            'Backfill failed: invalid orphan association';
    END IF;

    RAISE NOTICE
        'Consumer backfill successful: % credentials, % consumers',
        v_keys, v_consumers;
END $$;

-- =========================================================
-- End of DEV-002
-- =========================================================