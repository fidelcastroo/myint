-- Myint v2.5.2 idempotent schema & RPC migration
-- Run once in Supabase SQL Editor. Preserves app_admins, forced_update_exemptions,
-- display_name defaults (''), quota_bytes = -1 (unlimited), and existing data.

CREATE TABLE IF NOT EXISTS public.member_usage (
    email text PRIMARY KEY,
    total_bytes_used bigint NOT NULL DEFAULT 0,
    bytes_downloaded bigint NOT NULL DEFAULT 0,
    bytes_uploaded bigint NOT NULL DEFAULT 0,
    active_server_name text NOT NULL DEFAULT '',
    last_seen_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.managed_servers
    DROP CONSTRAINT IF EXISTS managed_servers_target_email_server_name_key;

ALTER TABLE public.managed_servers
    ADD COLUMN IF NOT EXISTS country_code text,
    ADD COLUMN IF NOT EXISTS quota_bytes bigint NULL,
    ADD COLUMN IF NOT EXISTS quota_label text NULL,
    ADD COLUMN IF NOT EXISTS updated_badge_at timestamptz NULL;

CREATE TABLE IF NOT EXISTS public.server_user_usage (
    server_id uuid NOT NULL REFERENCES public.managed_servers(id) ON DELETE CASCADE,
    email text NOT NULL,
    used_bytes bigint NOT NULL DEFAULT 0,
    last_active_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (server_id, email)
);

CREATE INDEX IF NOT EXISTS idx_server_user_usage_email
    ON public.server_user_usage (lower(email));

ALTER TABLE public.server_user_usage ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS server_user_usage_select_own ON public.server_user_usage;
CREATE POLICY server_user_usage_select_own
    ON public.server_user_usage
    FOR SELECT
    TO authenticated
    USING (lower(trim(email)) = lower(trim(coalesce(auth.jwt() ->> 'email', ''))));

GRANT SELECT ON public.server_user_usage TO authenticated;

-- Per-server quota assignment (personal & public).
-- p_quota_gb: NULL/0 removes quota, -1 sets unlimited, >0 sets GB quota.
CREATE OR REPLACE FUNCTION public.admin_set_server_quota(
    p_server_id uuid,
    p_quota_gb numeric DEFAULT NULL,
    p_quota_label text DEFAULT NULL,
    p_admin_email text DEFAULT NULL
)
RETURNS bigint
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_bytes bigint;
    v_label text := NULLIF(upper(trim(coalesce(p_quota_label, ''))), '');
BEGIN
    IF NOT public._is_caller_admin(p_admin_email) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;
    IF p_server_id IS NULL THEN
        RAISE EXCEPTION 'Gecerli sunucu kimligi gerekli' USING ERRCODE = '22023';
    END IF;

    IF p_quota_gb IS NULL OR p_quota_gb = 0 THEN
        v_bytes := NULL;
        v_label := NULL;
    ELSIF p_quota_gb = -1 THEN
        v_bytes := -1;
        v_label := NULL;
    ELSIF p_quota_gb > 0 AND p_quota_gb <= 1000000 THEN
        v_bytes := round(p_quota_gb * 1073741824.0)::bigint;
    ELSE
        RAISE EXCEPTION 'Gecersiz kota degeri' USING ERRCODE = '22023';
    END IF;

    UPDATE public.managed_servers
    SET quota_bytes = v_bytes,
        quota_label = v_label,
        updated_at = now()
    WHERE id = p_server_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Sunucu bulunamadi' USING ERRCODE = 'P0002';
    END IF;

    RETURN v_bytes;
END;
$$;

-- Independent per-server traffic counter (never mixes personal/public quotas).
CREATE OR REPLACE FUNCTION public.increment_server_traffic(
    p_server_id uuid,
    p_download_bytes bigint,
    p_upload_bytes bigint,
    p_email text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_email text;
    v_delta bigint := greatest(coalesce(p_download_bytes, 0), 0)
        + greatest(coalesce(p_upload_bytes, 0), 0);
BEGIN
    IF p_server_id IS NULL OR v_delta <= 0 THEN
        RETURN;
    END IF;

    IF v_uid IS NOT NULL THEN
        v_email := lower(trim(coalesce(auth.jwt() ->> 'email', p_email, '')));
    ELSE
        v_email := lower(trim(coalesce(p_email, '')));
    END IF;

    IF v_email = '' THEN
        RETURN;
    END IF;

    INSERT INTO public.server_user_usage (server_id, email, used_bytes, last_active_at, updated_at)
    VALUES (p_server_id, v_email, v_delta, now(), now())
    ON CONFLICT (server_id, email) DO UPDATE
    SET used_bytes = public.server_user_usage.used_bytes + EXCLUDED.used_bytes,
        last_active_at = now(),
        updated_at = now();
END;
$$;

-- Preserve existing quota_bytes/quota_label on upsert.
CREATE OR REPLACE FUNCTION public.admin_upsert_server(
    p_target_email text,
    p_server_name text,
    p_vless_uri text,
    p_expires_at timestamptz,
    p_is_public boolean DEFAULT false,
    p_admin_email text DEFAULT NULL,
    p_sort_order integer DEFAULT 0,
    p_country_code text DEFAULT NULL
)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_is_public boolean := coalesce(p_is_public, false)
        OR upper(trim(coalesce(p_target_email, ''))) = '__PUBLIC__';
    v_target text;
    v_server_name text := trim(coalesce(p_server_name, ''));
    v_uri text := trim(coalesce(p_vless_uri, ''));
    v_canonical text := public._canonical_server_uri(v_uri);
    v_country text := NULLIF(upper(trim(coalesce(p_country_code, ''))), '');
    v_existing_id uuid;
    v_now timestamptz := now();
BEGIN
    IF NOT public._is_caller_admin(p_admin_email) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;
    IF v_server_name = '' THEN
        RAISE EXCEPTION 'Sunucu adi bos olamaz' USING ERRCODE = '22023';
    END IF;
    IF v_canonical = '' THEN
        RAISE EXCEPTION 'Sunucu baglantisi bos olamaz' USING ERRCODE = '22023';
    END IF;
    IF v_country IS NOT NULL AND v_country !~ '^[A-Z]{2}$' THEN
        v_country := NULL;
    END IF;

    IF v_is_public THEN
        v_target := '__PUBLIC__';
    ELSE
        v_target := lower(trim(coalesce(p_target_email, '')));
        IF v_target = '' THEN
            RAISE EXCEPTION 'Hedef uye e-postasi gerekli' USING ERRCODE = '22023';
        END IF;
    END IF;

    SELECT ms.id
    INTO v_existing_id
    FROM public.managed_servers ms
    WHERE (coalesce(ms.is_public, false) OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__') = v_is_public
      AND CASE
            WHEN coalesce(ms.is_public, false) OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__'
                THEN '__PUBLIC__'
            ELSE lower(trim(coalesce(ms.target_email, '')))
          END = v_target
      AND public._canonical_server_uri(coalesce(ms.raw_uri, ms.vless_uri, '')) = v_canonical
    ORDER BY ms.updated_at DESC NULLS LAST, ms.id DESC
    LIMIT 1;

    IF v_existing_id IS NOT NULL THEN
        DELETE FROM public.managed_servers ms
        WHERE ms.id <> v_existing_id
          AND (coalesce(ms.is_public, false) OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__') = v_is_public
          AND CASE
                WHEN coalesce(ms.is_public, false) OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__'
                    THEN '__PUBLIC__'
                ELSE lower(trim(coalesce(ms.target_email, '')))
              END = v_target
          AND public._canonical_server_uri(coalesce(ms.raw_uri, ms.vless_uri, '')) = v_canonical;

        UPDATE public.managed_servers
        SET target_email = v_target,
            is_public = v_is_public,
            server_name = v_server_name,
            vless_uri = v_uri,
            raw_uri = v_uri,
            expires_at = p_expires_at,
            sort_order = coalesce(p_sort_order, 0),
            country_code = CASE WHEN p_country_code IS NULL THEN country_code ELSE v_country END,
            is_updated_badge = false,
            updated_badge_at = NULL,
            expiry_notified = false,
            updated_at = v_now
        WHERE id = v_existing_id;
        RETURN v_existing_id;
    ELSE
        INSERT INTO public.managed_servers (
            target_email, is_public, server_name, vless_uri, raw_uri,
            expires_at, sort_order, country_code, is_updated_badge, updated_badge_at,
            expiry_notified, updated_at
        )
        VALUES (
            v_target, v_is_public, v_server_name, v_uri, v_uri,
            p_expires_at, coalesce(p_sort_order, 0), v_country, false, NULL,
            false, v_now
        )
        RETURNING id INTO v_existing_id;
        RETURN v_existing_id;
    END IF;
END;
$$;

-- Stamp updated_badge_at and preserve quota_bytes/quota_label on meta update.
CREATE OR REPLACE FUNCTION public.admin_update_server_meta(
    p_server_id uuid,
    p_server_name text,
    p_country_code text DEFAULT NULL,
    p_admin_email text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_name text := trim(coalesce(p_server_name, ''));
    v_country text := NULLIF(upper(trim(coalesce(p_country_code, ''))), '');
BEGIN
    IF NOT public._is_caller_admin(p_admin_email) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;
    IF p_server_id IS NULL OR v_name = '' THEN
        RAISE EXCEPTION 'Gecerli sunucu bilgisi gerekli' USING ERRCODE = '22023';
    END IF;
    IF v_country IS NOT NULL AND v_country !~ '^[A-Z]{2}$' THEN
        v_country := NULL;
    END IF;

    UPDATE public.managed_servers
    SET server_name = v_name,
        country_code = v_country,
        is_updated_badge = true,
        updated_badge_at = now(),
        updated_at = now()
    WHERE id = p_server_id;
END;
$$;

-- Stamp updated_badge_at and preserve quota_bytes/quota_label on bulk update.
CREATE OR REPLACE FUNCTION public.admin_bulk_update_user_servers(
    p_target_email text,
    p_is_public boolean DEFAULT false,
    p_server_name text DEFAULT NULL,
    p_apply_country boolean DEFAULT false,
    p_country_code text DEFAULT NULL,
    p_items jsonb DEFAULT '[]'::jsonb,
    p_admin_email text DEFAULT NULL
)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_is_public boolean := coalesce(p_is_public, false)
        OR upper(trim(coalesce(p_target_email, ''))) = '__PUBLIC__';
    v_target text := CASE WHEN v_is_public THEN '__PUBLIC__' ELSE lower(trim(coalesce(p_target_email, ''))) END;
    v_base_name text := NULLIF(trim(coalesce(p_server_name, '')), '');
    v_country text := NULLIF(upper(trim(coalesce(p_country_code, ''))), '');
    v_updated integer := 0;
    v_item jsonb;
    v_item_id uuid;
    v_item_name text;
    v_item_country text;
BEGIN
    IF NOT public._is_caller_admin(p_admin_email) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;
    IF NOT v_is_public AND v_target = '' THEN
        RAISE EXCEPTION 'Hedef uye e-postasi gerekli' USING ERRCODE = '22023';
    END IF;
    IF v_country IS NOT NULL AND v_country !~ '^[A-Z]{2}$' THEN
        v_country := NULL;
    END IF;

    IF v_base_name IS NOT NULL OR coalesce(p_apply_country, false) THEN
        UPDATE public.managed_servers ms
        SET server_name = coalesce(v_base_name, ms.server_name),
            country_code = CASE WHEN coalesce(p_apply_country, false) THEN v_country ELSE ms.country_code END,
            is_updated_badge = true,
            updated_badge_at = now(),
            updated_at = now()
        WHERE (coalesce(ms.is_public, false) OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__') = v_is_public
          AND CASE
                WHEN coalesce(ms.is_public, false) OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__'
                    THEN '__PUBLIC__'
                ELSE lower(trim(coalesce(ms.target_email, '')))
              END = v_target;
        GET DIAGNOSTICS v_updated = ROW_COUNT;
    END IF;

    IF v_base_name IS NULL AND p_items IS NOT NULL AND jsonb_typeof(p_items) = 'array' THEN
        FOR v_item IN SELECT value FROM jsonb_array_elements(p_items)
        LOOP
            v_item_id := NULLIF(trim(coalesce(v_item ->> 'id', '')), '')::uuid;
            v_item_name := NULLIF(trim(coalesce(v_item ->> 'server_name', '')), '');
            v_item_country := NULLIF(upper(trim(coalesce(v_item ->> 'country_code', ''))), '');
            IF v_item_country IS NOT NULL AND v_item_country !~ '^[A-Z]{2}$' THEN
                v_item_country := NULL;
            END IF;
            IF v_item_id IS NOT NULL AND v_item_name IS NOT NULL THEN
                UPDATE public.managed_servers ms
                SET server_name = v_item_name,
                    country_code = CASE WHEN v_item ? 'country_code' THEN v_item_country ELSE ms.country_code END,
                    is_updated_badge = true,
                    updated_badge_at = now(),
                    updated_at = now()
                WHERE ms.id = v_item_id;
                v_updated := v_updated + 1;
            END IF;
        END LOOP;
    END IF;

    RETURN v_updated;
END;
$$;

-- Return per-server quota, label, updated_badge_at, server_used_bytes, and 24h-gated badge.
DROP FUNCTION IF EXISTS public.get_user_managed_servers(text);
CREATE OR REPLACE FUNCTION public.get_user_managed_servers(p_email text DEFAULT NULL)
RETURNS TABLE (
    id uuid,
    updated_at timestamptz,
    target_email text,
    server_name text,
    vless_uri text,
    raw_uri text,
    expires_at timestamptz,
    is_updated_badge boolean,
    updated_badge_at timestamptz,
    expiry_notified boolean,
    is_public boolean,
    sort_order integer,
    country_code text,
    quota_bytes bigint,
    quota_label text,
    server_used_bytes bigint
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_email text;
BEGIN
    IF v_uid IS NOT NULL THEN
        v_email := lower(trim(coalesce(auth.jwt() ->> 'email', p_email, '')));
    ELSE
        v_email := lower(trim(coalesce(p_email, '')));
    END IF;

    RETURN QUERY
    SELECT
        ms.id,
        ms.updated_at,
        ms.target_email,
        ms.server_name,
        ms.vless_uri,
        coalesce(NULLIF(trim(ms.raw_uri), ''), ms.vless_uri) AS raw_uri,
        ms.expires_at,
        (coalesce(ms.is_updated_badge, false) AND coalesce(ms.updated_badge_at, ms.updated_at) > (now() - interval '24 hours')) AS is_updated_badge,
        ms.updated_badge_at,
        ms.expiry_notified,
        (ms.is_public OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__') AS is_public,
        ms.sort_order,
        ms.country_code,
        ms.quota_bytes,
        ms.quota_label,
        coalesce(suu.used_bytes, 0)::bigint AS server_used_bytes
    FROM public.managed_servers ms
    LEFT JOIN public.server_user_usage suu
        ON suu.server_id = ms.id
       AND v_email <> ''
       AND lower(trim(suu.email)) = v_email
    WHERE ms.is_public = true
       OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__'
       OR (v_email <> '' AND lower(trim(coalesce(ms.target_email, ''))) = v_email)
    ORDER BY
        (ms.is_public OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__') ASC,
        ms.sort_order ASC,
        ms.updated_at DESC;
END;
$$;

GRANT EXECUTE ON FUNCTION public.admin_set_server_quota(uuid, numeric, text, text) TO authenticated, anon;
GRANT EXECUTE ON FUNCTION public.increment_server_traffic(uuid, bigint, bigint, text) TO authenticated, anon;
GRANT EXECUTE ON FUNCTION public.admin_upsert_server(text, text, text, timestamptz, boolean, text, integer, text) TO authenticated, anon;
GRANT EXECUTE ON FUNCTION public.admin_update_server_meta(uuid, text, text, text) TO authenticated, anon;
GRANT EXECUTE ON FUNCTION public.admin_bulk_update_user_servers(text, boolean, text, boolean, text, jsonb, text) TO authenticated, anon;
GRANT EXECUTE ON FUNCTION public.get_user_managed_servers(text) TO authenticated, anon;

NOTIFY pgrst, 'reload schema';
