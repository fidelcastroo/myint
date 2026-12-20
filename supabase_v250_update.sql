-- =============================================================================
-- Myint v2.5.0 Incremental Supabase Migration (idempotent)
-- =============================================================================
-- Preserves existing app_admins table, forced_update_exemptions, forced update
-- RPC guards (IF v_email = '' THEN RETURN; END IF;), quota_bytes = -1 sentinel,
-- and sha256(convert_to(..., 'UTF8')) usage in cloud backup RPCs.
-- Run in Supabase SQL Editor after supabase_v247_update.sql.
-- =============================================================================

-- 1. Optional ISO 3166-1 alpha-2 country flag code for managed_servers
ALTER TABLE public.managed_servers
    ADD COLUMN IF NOT EXISTS country_code text NULL;

-- 2. Canonical URI helper: strips all whitespace and #fragment remarks
CREATE OR REPLACE FUNCTION public._canonical_server_uri(p_uri text)
RETURNS text
LANGUAGE sql
IMMUTABLE
AS $$
    SELECT regexp_replace(split_part(trim(coalesce(p_uri, '')), '#', 1), '\s+', '', 'g');
$$;

-- 3. Safe dedup: ONLY removes true duplicates (same is_public, target_email,
--    and canonical URI). Keeps different-URI servers that share the same name.
WITH ranked_servers AS (
    SELECT
        ms.id,
        row_number() OVER (
            PARTITION BY
                (coalesce(ms.is_public, false) OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__'),
                CASE
                    WHEN coalesce(ms.is_public, false) OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__'
                        THEN '__PUBLIC__'
                    ELSE lower(trim(coalesce(ms.target_email, '')))
                END,
                public._canonical_server_uri(coalesce(ms.raw_uri, ms.vless_uri, ''))
            ORDER BY ms.updated_at DESC NULLS LAST, ms.id DESC
        ) AS rn
    FROM public.managed_servers ms
    WHERE public._canonical_server_uri(coalesce(ms.raw_uri, ms.vless_uri, '')) <> ''
)
DELETE FROM public.managed_servers ms
USING ranked_servers rs
WHERE ms.id = rs.id
  AND rs.rn > 1;

-- 4. Clean up artificial email-prefix display_name rows in app_users
UPDATE public.app_users au
SET display_name = NULL
WHERE au.display_name IS NOT NULL
  AND lower(trim(au.display_name)) = lower(split_part(trim(coalesce(au.email, '')), '@', 1));

-- 5. Updated admin_upsert_server: strict canonical URI match + country_code
--    Drop legacy 7-param signature to avoid PostgREST overload ambiguity.
DROP FUNCTION IF EXISTS public.admin_upsert_server(text, text, text, timestamptz, boolean, text, integer);
DROP FUNCTION IF EXISTS public.admin_upsert_server(text, text, text, timestamptz, boolean, text, integer, text);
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

    -- Match strictly on canonical URI + is_public + target_email (NO name collision)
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
            expiry_notified = false,
            updated_at = v_now
        WHERE id = v_existing_id;
        RETURN v_existing_id;
    ELSE
        INSERT INTO public.managed_servers (
            target_email, is_public, server_name, vless_uri, raw_uri,
            expires_at, sort_order, country_code, is_updated_badge, expiry_notified, updated_at
        )
        VALUES (
            v_target, v_is_public, v_server_name, v_uri, v_uri,
            p_expires_at, coalesce(p_sort_order, 0), v_country, false, false, v_now
        )
        RETURNING id INTO v_existing_id;
        RETURN v_existing_id;
    END IF;
END;
$$;
REVOKE ALL ON FUNCTION public.admin_upsert_server(text, text, text, timestamptz, boolean, text, integer, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_upsert_server(text, text, text, timestamptz, boolean, text, integer, text) TO anon, authenticated, service_role;

-- 6. Updated admin_batch_upsert_servers: canonical dedup + country_code
CREATE OR REPLACE FUNCTION public.admin_batch_upsert_servers(
    p_target_email text,
    p_is_public boolean,
    p_expires_at timestamptz,
    p_servers jsonb,
    p_admin_email text DEFAULT NULL
)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_item jsonb;
    v_name text;
    v_uri text;
    v_canonical text;
    v_country text;
    v_sort integer;
    v_idx integer := 0;
    v_saved_count integer := 0;
    v_seen_uris text[] := ARRAY[]::text[];
BEGIN
    IF NOT public._is_caller_admin(p_admin_email) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;
    IF p_servers IS NULL OR jsonb_typeof(p_servers) <> 'array' OR jsonb_array_length(p_servers) = 0 THEN
        RAISE EXCEPTION 'En az bir gecerli sunucu gerekli' USING ERRCODE = '22023';
    END IF;

    FOR v_item IN SELECT value FROM jsonb_array_elements(p_servers)
    LOOP
        v_uri := trim(coalesce(v_item ->> 'raw_uri', v_item ->> 'vless_uri', v_item ->> 'uri', ''));
        v_canonical := public._canonical_server_uri(v_uri);
        v_name := trim(coalesce(v_item ->> 'server_name', v_item ->> 'name', ''));
        v_country := NULLIF(upper(trim(coalesce(v_item ->> 'country_code', ''))), '');
        v_sort := coalesce(NULLIF(v_item ->> 'sort_order', '')::integer, v_idx);

        IF v_canonical <> '' AND NOT (v_canonical = ANY(v_seen_uris)) THEN
            v_seen_uris := array_append(v_seen_uris, v_canonical);
            IF v_name = '' THEN
                v_name := 'Sunucu ' || (v_idx + 1)::text;
            END IF;

            PERFORM public.admin_upsert_server(
                p_target_email => p_target_email,
                p_server_name => v_name,
                p_vless_uri => v_uri,
                p_expires_at => p_expires_at,
                p_is_public => p_is_public,
                p_admin_email => p_admin_email,
                p_sort_order => v_sort,
                p_country_code => v_country
            );
            v_saved_count := v_saved_count + 1;
        END IF;

        v_idx := v_idx + 1;
    END LOOP;

    RETURN v_saved_count;
END;
$$;
REVOKE ALL ON FUNCTION public.admin_batch_upsert_servers(text, boolean, timestamptz, jsonb, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_batch_upsert_servers(text, boolean, timestamptz, jsonb, text) TO anon, authenticated, service_role;

-- 7. Updated get_user_managed_servers: includes country_code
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
    expiry_notified boolean,
    is_public boolean,
    sort_order integer,
    country_code text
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
        ms.is_updated_badge,
        ms.expiry_notified,
        (ms.is_public OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__') AS is_public,
        ms.sort_order,
        ms.country_code
    FROM public.managed_servers ms
    WHERE ms.is_public = true
       OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__'
       OR (v_email <> '' AND lower(trim(coalesce(ms.target_email, ''))) = v_email)
    ORDER BY
        (ms.is_public OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__') ASC,
        ms.sort_order ASC,
        ms.updated_at DESC;
END;
$$;
REVOKE ALL ON FUNCTION public.get_user_managed_servers(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_user_managed_servers(text) TO anon, authenticated, service_role;

-- 8. Single server edit RPC (name + optional country_code)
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
        updated_at = now()
    WHERE id = p_server_id;
END;
$$;
REVOKE ALL ON FUNCTION public.admin_update_server_meta(uuid, text, text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_update_server_meta(uuid, text, text, text) TO anon, authenticated, service_role;

-- 9. Bulk edit RPC for a user or public group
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
                    updated_at = now()
                WHERE ms.id = v_item_id;
                v_updated := v_updated + 1;
            END IF;
        END LOOP;
    END IF;

    RETURN v_updated;
END;
$$;
REVOKE ALL ON FUNCTION public.admin_bulk_update_user_servers(text, boolean, text, boolean, text, jsonb, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_bulk_update_user_servers(text, boolean, text, boolean, text, jsonb, text) TO anon, authenticated, service_role;

-- 10. User-editable real display name (rejects email-prefix fabrications)
CREATE OR REPLACE FUNCTION public.update_user_display_name(
    p_display_name text,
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
    v_name text := trim(coalesce(p_display_name, ''));
    v_now timestamptz := now();
BEGIN
    IF v_uid IS NOT NULL THEN
        v_email := lower(trim(coalesce(auth.jwt() ->> 'email', p_email, '')));
    ELSE
        v_email := lower(trim(coalesce(p_email, '')));
    END IF;

    IF v_email = '' OR v_name = '' THEN
        RETURN;
    END IF;
    IF lower(v_name) = lower(split_part(v_email, '@', 1)) OR lower(v_name) = v_email THEN
        RAISE EXCEPTION 'Lutfen e-posta on eki yerine gercek ad soyad girin' USING ERRCODE = '22023';
    END IF;

    UPDATE public.app_users au
    SET display_name = v_name,
        user_id = coalesce(au.user_id, v_uid::text),
        last_seen_at = v_now
    WHERE lower(trim(au.email)) = v_email;

    IF NOT FOUND THEN
        INSERT INTO public.app_users (email, user_id, display_name, last_seen_at, created_at)
        VALUES (v_email, v_uid::text, v_name, v_now, v_now)
        ON CONFLICT (email) DO UPDATE
        SET display_name = EXCLUDED.display_name,
            user_id = coalesce(public.app_users.user_id, EXCLUDED.user_id),
            last_seen_at = v_now;
    END IF;
END;
$$;
REVOKE ALL ON FUNCTION public.update_user_display_name(text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.update_user_display_name(text, text) TO anon, authenticated, service_role;

-- 11. Remove split_part fallback in admin_set_user_quota (preserve -1 unlimited)
CREATE OR REPLACE FUNCTION public.admin_set_user_quota(
    p_admin_email text DEFAULT NULL,
    p_target_email text DEFAULT NULL,
    p_quota_gb numeric DEFAULT NULL
)
RETURNS bigint
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_email text := lower(trim(coalesce(p_target_email, '')));
    v_quota_bytes bigint;
    v_now timestamptz := now();
BEGIN
    IF NOT public._is_caller_admin(p_admin_email) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;
    IF v_email = '' THEN
        RAISE EXCEPTION 'Hedef uye e-postasi gerekli' USING ERRCODE = '22023';
    END IF;

    IF p_quota_gb IS NULL OR p_quota_gb = 0 THEN
        v_quota_bytes := NULL;
    ELSIF p_quota_gb < 0 THEN
        v_quota_bytes := -1;
    ELSIF p_quota_gb > 1000000 THEN
        RAISE EXCEPTION 'Kota ust siniri asildi (maksimum 1000000 GB)' USING ERRCODE = '22023';
    ELSE
        v_quota_bytes := round(p_quota_gb * 1073741824.0)::bigint;
    END IF;

    UPDATE public.app_users au
    SET quota_bytes = v_quota_bytes
    WHERE lower(trim(au.email)) = v_email;

    IF NOT FOUND THEN
        INSERT INTO public.app_users (email, display_name, quota_bytes, last_seen_at, created_at)
        VALUES (v_email, NULL, v_quota_bytes, v_now, v_now)
        ON CONFLICT (email) DO UPDATE
        SET quota_bytes = EXCLUDED.quota_bytes;
    END IF;

    RETURN v_quota_bytes;
END;
$$;
REVOKE ALL ON FUNCTION public.admin_set_user_quota(text, text, numeric) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_set_user_quota(text, text, numeric) TO anon, authenticated, service_role;

-- 12. Remove split_part fallback in admin_get_members
CREATE OR REPLACE FUNCTION public.admin_get_members(p_admin_email text DEFAULT NULL)
RETURNS TABLE (
    user_id text,
    email text,
    display_name text,
    is_registered boolean,
    server_names text[],
    total_bytes_used bigint,
    bytes_downloaded bigint,
    bytes_uploaded bigint,
    quota_bytes bigint,
    active_servers_count bigint,
    last_seen_at timestamptz,
    created_at timestamptz
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
BEGIN
    IF NOT public._is_caller_admin(p_admin_email) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;

    RETURN QUERY
    WITH auth_members AS (
        SELECT
            u.id::text AS uid,
            lower(trim(u.email)) AS email,
            NULLIF(trim(coalesce(
                u.raw_user_meta_data ->> 'full_name',
                u.raw_user_meta_data ->> 'name',
                ''
            )), '') AS display_name,
            u.last_sign_in_at AS last_seen_at,
            u.created_at AS created_at
        FROM auth.users u
        WHERE u.email IS NOT NULL AND length(trim(u.email)) > 0
    ),
    app_members AS (
        SELECT
            NULLIF(trim(au.user_id), '') AS uid,
            lower(trim(au.email)) AS email,
            CASE
                WHEN NULLIF(trim(au.display_name), '') IS NULL THEN NULL
                WHEN lower(trim(au.display_name)) = lower(split_part(trim(au.email), '@', 1)) THEN NULL
                ELSE trim(au.display_name)
            END AS display_name,
            greatest(
                coalesce(au.total_bytes_used, 0),
                coalesce(au.used_bytes, 0),
                coalesce(au.bytes_downloaded, 0) + coalesce(au.bytes_uploaded, 0)
            )::bigint AS total_bytes_used,
            greatest(coalesce(au.bytes_downloaded, 0), 0)::bigint AS bytes_downloaded,
            greatest(coalesce(au.bytes_uploaded, 0), 0)::bigint AS bytes_uploaded,
            CASE
                WHEN au.quota_bytes = -1 THEN -1::bigint
                WHEN au.quota_bytes IS NOT NULL AND au.quota_bytes > 0 THEN au.quota_bytes
                ELSE NULL::bigint
            END AS quota_bytes,
            au.last_seen_at AS last_seen_at,
            au.created_at AS created_at
        FROM public.app_users au
        WHERE au.email IS NOT NULL
          AND length(trim(au.email)) > 0
          AND upper(trim(au.email)) <> '__PUBLIC__'
    ),
    server_rows AS (
        SELECT
            lower(trim(ms.target_email)) AS email,
            trim(ms.server_name) AS server_name,
            greatest(coalesce(ms.used_bytes, 0), 0)::bigint AS used_bytes,
            ms.expires_at AS expires_at,
            ms.last_active_at AS last_active_at
        FROM public.managed_servers ms
        WHERE coalesce(ms.is_public, false) = false
          AND ms.target_email IS NOT NULL
          AND length(trim(ms.target_email)) > 0
          AND upper(trim(ms.target_email)) <> '__PUBLIC__'
          AND ms.server_name IS NOT NULL
          AND length(trim(ms.server_name)) > 0
    ),
    usage_rows AS (
        SELECT
            lower(trim(mu.email)) AS email,
            trim(mu.server_name) AS server_name,
            greatest(coalesce(mu.used_bytes, 0), 0)::bigint AS used_bytes,
            mu.last_active_at AS last_active_at
        FROM public.member_usage mu
        WHERE mu.email IS NOT NULL
          AND length(trim(mu.email)) > 0
          AND upper(trim(mu.email)) <> '__PUBLIC__'
    ),
    per_server_usage AS (
        SELECT
            coalesce(s.email, u.email) AS email,
            coalesce(s.server_name, u.server_name) AS server_name,
            greatest(coalesce(s.used_bytes, 0), coalesce(u.used_bytes, 0))::bigint AS used_bytes,
            NULLIF(greatest(
                coalesce(s.last_active_at, '-infinity'::timestamptz),
                coalesce(u.last_active_at, '-infinity'::timestamptz)
            ), '-infinity'::timestamptz) AS last_active_at
        FROM server_rows s
        FULL OUTER JOIN usage_rows u
            ON s.email = u.email
           AND lower(s.server_name) = lower(u.server_name)
    ),
    all_emails AS (
        SELECT email FROM auth_members
        UNION SELECT email FROM app_members
        UNION SELECT email FROM server_rows
        UNION SELECT email FROM usage_rows
    ),
    aggregated_servers AS (
        SELECT
            sr.email,
            array_agg(DISTINCT sr.server_name ORDER BY sr.server_name) AS server_names,
            count(*) FILTER (WHERE sr.expires_at IS NULL OR sr.expires_at > now())::bigint AS active_servers_count
        FROM server_rows sr
        GROUP BY sr.email
    ),
    aggregated_usage AS (
        SELECT
            psu.email,
            coalesce(sum(psu.used_bytes), 0)::bigint AS server_sum_bytes,
            max(psu.last_active_at) AS max_server_active_at
        FROM per_server_usage psu
        GROUP BY psu.email
    )
    SELECT
        coalesce(ap.uid, am.uid, ae.email) AS user_id,
        ae.email,
        coalesce(ap.display_name, am.display_name, '') AS display_name,
        (am.email IS NOT NULL OR ap.email IS NOT NULL) AS is_registered,
        coalesce(ags.server_names, ARRAY[]::text[]) AS server_names,
        greatest(coalesce(agu.server_sum_bytes, 0), coalesce(ap.total_bytes_used, 0))::bigint AS total_bytes_used,
        coalesce(ap.bytes_downloaded, 0)::bigint AS bytes_downloaded,
        coalesce(ap.bytes_uploaded, 0)::bigint AS bytes_uploaded,
        ap.quota_bytes,
        coalesce(ags.active_servers_count, 0)::bigint AS active_servers_count,
        NULLIF(greatest(
            coalesce(agu.max_server_active_at, '-infinity'::timestamptz),
            coalesce(ap.last_seen_at, '-infinity'::timestamptz),
            coalesce(am.last_seen_at, '-infinity'::timestamptz)
        ), '-infinity'::timestamptz) AS last_seen_at,
        coalesce(ap.created_at, am.created_at, now()) AS created_at
    FROM all_emails ae
    LEFT JOIN auth_members am ON am.email = ae.email
    LEFT JOIN app_members ap ON ap.email = ae.email
    LEFT JOIN aggregated_servers ags ON ags.email = ae.email
    LEFT JOIN aggregated_usage agu ON agu.email = ae.email
    ORDER BY last_seen_at DESC NULLS LAST, ae.email ASC;
END;
$$;
REVOKE ALL ON FUNCTION public.admin_get_members(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_get_members(text) TO anon, authenticated, service_role;

-- 13. Remove split_part fallback in increment_user_traffic
CREATE OR REPLACE FUNCTION public.increment_user_traffic(
    p_download_bytes bigint,
    p_upload_bytes bigint,
    p_email text DEFAULT NULL,
    p_server_name text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_email text;
    v_dl bigint := greatest(coalesce(p_download_bytes, 0), 0);
    v_ul bigint := greatest(coalesce(p_upload_bytes, 0), 0);
    v_total bigint := v_dl + v_ul;
    v_server text := NULLIF(trim(coalesce(p_server_name, '')), '');
    v_now timestamptz := now();
BEGIN
    IF v_uid IS NOT NULL THEN
        v_email := lower(trim(coalesce(auth.jwt() ->> 'email', p_email, '')));
    ELSE
        v_email := lower(trim(coalesce(p_email, '')));
    END IF;
    IF v_email = '' OR v_total <= 0 THEN
        RETURN;
    END IF;

    IF v_server IS NOT NULL THEN
        INSERT INTO public.member_usage (email, server_name, used_bytes, last_active_at, updated_at)
        VALUES (v_email, v_server, v_total, v_now, v_now)
        ON CONFLICT (email, server_name) DO UPDATE
        SET used_bytes = greatest(coalesce(public.member_usage.used_bytes, 0), 0) + v_total,
            last_active_at = v_now,
            updated_at = v_now;

        UPDATE public.managed_servers ms
        SET used_bytes = greatest(coalesce(ms.used_bytes, 0), 0) + v_total,
            last_active_at = v_now
        WHERE lower(trim(coalesce(ms.target_email, ''))) = v_email
          AND lower(trim(ms.server_name)) = lower(v_server);
    END IF;

    UPDATE public.app_users au
    SET user_id = coalesce(au.user_id, v_uid::text),
        bytes_downloaded = greatest(coalesce(au.bytes_downloaded, 0), 0) + v_dl,
        bytes_uploaded = greatest(coalesce(au.bytes_uploaded, 0), 0) + v_ul,
        total_bytes_used = greatest(coalesce(au.total_bytes_used, 0), coalesce(au.used_bytes, 0), 0) + v_total,
        used_bytes = greatest(coalesce(au.used_bytes, 0), coalesce(au.total_bytes_used, 0), 0) + v_total,
        active_server_name = coalesce(v_server, au.active_server_name),
        last_seen_at = v_now
    WHERE lower(trim(au.email)) = v_email;

    IF NOT FOUND THEN
        INSERT INTO public.app_users (
            email, user_id, display_name, used_bytes, bytes_downloaded, bytes_uploaded,
            total_bytes_used, active_server_name, last_seen_at, created_at
        )
        VALUES (v_email, v_uid::text, NULL, v_total, v_dl, v_ul, v_total, v_server, v_now, v_now)
        ON CONFLICT (email) DO UPDATE
        SET user_id = coalesce(public.app_users.user_id, EXCLUDED.user_id),
            bytes_downloaded = greatest(coalesce(public.app_users.bytes_downloaded, 0), 0) + v_dl,
            bytes_uploaded = greatest(coalesce(public.app_users.bytes_uploaded, 0), 0) + v_ul,
            total_bytes_used = greatest(coalesce(public.app_users.total_bytes_used, 0), coalesce(public.app_users.used_bytes, 0), 0) + v_total,
            used_bytes = greatest(coalesce(public.app_users.used_bytes, 0), coalesce(public.app_users.total_bytes_used, 0), 0) + v_total,
            active_server_name = coalesce(v_server, public.app_users.active_server_name),
            last_seen_at = v_now;
    END IF;
END;
$$;
REVOKE ALL ON FUNCTION public.increment_user_traffic(bigint, bigint, text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.increment_user_traffic(bigint, bigint, text, text) TO anon, authenticated, service_role;

NOTIFY pgrst, 'reload schema';
