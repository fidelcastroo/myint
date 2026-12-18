-- =============================================================================
-- Myint VPN v2.4.5 - Public Servers, Batch Upsert RPCs & RLS Migration
-- Run this script once in the Supabase Dashboard -> SQL Editor.
-- =============================================================================

-- 1. Extend public.managed_servers for public server distribution & lifecycle
ALTER TABLE public.managed_servers
    ADD COLUMN IF NOT EXISTS is_public boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS sort_order integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS is_updated_badge boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS expiry_notified boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS used_bytes bigint NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS last_active_at timestamptz,
    ADD COLUMN IF NOT EXISTS updated_at timestamptz NOT NULL DEFAULT now();

ALTER TABLE public.managed_servers
    ALTER COLUMN target_email DROP NOT NULL;

CREATE INDEX IF NOT EXISTS idx_managed_servers_is_public
    ON public.managed_servers (is_public, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_managed_servers_target_email
    ON public.managed_servers (lower(trim(coalesce(target_email, ''))), updated_at DESC);

-- Normalize any pre-existing '__PUBLIC__' sentinel rows
UPDATE public.managed_servers
SET is_public = true,
    target_email = '__PUBLIC__'
WHERE upper(trim(coalesce(target_email, ''))) = '__PUBLIC__'
  AND is_public = false;

-- 2. Row-Level Security (RLS) on public.managed_servers
ALTER TABLE public.managed_servers ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS managed_servers_select_public ON public.managed_servers;
CREATE POLICY managed_servers_select_public
    ON public.managed_servers
    FOR SELECT
    TO anon, authenticated
    USING (
        is_public = true
        OR upper(trim(coalesce(target_email, ''))) = '__PUBLIC__'
    );

DROP POLICY IF EXISTS managed_servers_select_own_or_admin ON public.managed_servers;
CREATE POLICY managed_servers_select_own_or_admin
    ON public.managed_servers
    FOR SELECT
    TO authenticated
    USING (
        lower(trim(coalesce(target_email, ''))) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
        OR EXISTS (
            SELECT 1 FROM public.app_admins a
            WHERE lower(trim(a.email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
        )
    );

DROP POLICY IF EXISTS managed_servers_admin_insert ON public.managed_servers;
CREATE POLICY managed_servers_admin_insert
    ON public.managed_servers
    FOR INSERT
    TO authenticated
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.app_admins a
            WHERE (auth.uid() IS NOT NULL AND lower(trim(a.email)) = lower(trim(coalesce(auth.jwt() ->> 'email', ''))))
        )
    );

DROP POLICY IF EXISTS managed_servers_admin_update ON public.managed_servers;
CREATE POLICY managed_servers_admin_update
    ON public.managed_servers
    FOR UPDATE
    TO authenticated
    USING (
        EXISTS (
            SELECT 1 FROM public.app_admins a
            WHERE lower(trim(a.email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.app_admins a
            WHERE lower(trim(a.email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
        )
    );

DROP POLICY IF EXISTS managed_servers_admin_delete ON public.managed_servers;
CREATE POLICY managed_servers_admin_delete
    ON public.managed_servers
    FOR DELETE
    TO authenticated
    USING (
        EXISTS (
            SELECT 1 FROM public.app_admins a
            WHERE lower(trim(a.email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
        )
    );

-- 3. Ensure admin check helper exists (supports auth.uid(), JWT email, and AccountManager admin email)
CREATE OR REPLACE FUNCTION public._is_caller_admin(p_admin_email text DEFAULT NULL)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_jwt_email text := lower(trim(coalesce(auth.jwt() ->> 'email', '')));
    v_has_user_id_col boolean := false;
    v_matched boolean := false;
BEGIN
    IF current_user IN ('postgres', 'service_role', 'supabase_admin') THEN
        RETURN true;
    END IF;

    SELECT EXISTS (
        SELECT 1
        FROM information_schema.columns c
        WHERE c.table_schema = 'public'
          AND c.table_name = 'app_admins'
          AND c.column_name = 'user_id'
    ) INTO v_has_user_id_col;

    IF v_uid IS NOT NULL THEN
        IF v_has_user_id_col THEN
            EXECUTE 'SELECT EXISTS (SELECT 1 FROM public.app_admins WHERE user_id = $1)'
                INTO v_matched
                USING v_uid;
            IF v_matched THEN
                RETURN true;
            END IF;
        END IF;

        IF v_jwt_email <> '' THEN
            SELECT EXISTS (
                SELECT 1
                FROM public.app_admins a
                WHERE lower(trim(a.email)) = v_jwt_email
            ) INTO v_matched;
            IF v_matched THEN
                RETURN true;
            END IF;
        END IF;

        RETURN false;
    END IF;

    IF p_admin_email IS NOT NULL AND length(trim(p_admin_email)) > 0 THEN
        SELECT EXISTS (
            SELECT 1
            FROM public.app_admins a
            WHERE lower(trim(a.email)) = lower(trim(p_admin_email))
        ) INTO v_matched;
        RETURN coalesce(v_matched, false);
    END IF;

    RETURN false;
END;
$$;

REVOKE ALL ON FUNCTION public._is_caller_admin(text) FROM PUBLIC;

-- 4. SECURITY DEFINER RPC: public.admin_upsert_server(...)
CREATE OR REPLACE FUNCTION public.admin_upsert_server(
    p_target_email text,
    p_server_name text,
    p_vless_uri text,
    p_expires_at timestamptz,
    p_is_public boolean DEFAULT false,
    p_admin_email text DEFAULT NULL,
    p_sort_order integer DEFAULT 0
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
    v_existing_id uuid;
    v_now timestamptz := now();
BEGIN
    IF NOT public._is_caller_admin(p_admin_email) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;

    IF v_server_name = '' THEN
        RAISE EXCEPTION 'Sunucu adi bos olamaz' USING ERRCODE = '22023';
    END IF;
    IF v_uri = '' THEN
        RAISE EXCEPTION 'Sunucu baglantisi bos olamaz' USING ERRCODE = '22023';
    END IF;

    IF v_is_public THEN
        v_target := '__PUBLIC__';
        SELECT ms.id
        INTO v_existing_id
        FROM public.managed_servers ms
        WHERE (ms.is_public = true OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__')
          AND lower(trim(ms.server_name)) = lower(v_server_name)
        ORDER BY ms.updated_at DESC
        LIMIT 1;
    ELSE
        v_target := lower(trim(coalesce(p_target_email, '')));
        IF v_target = '' THEN
            RAISE EXCEPTION 'Hedef uye e-postasi gerekli' USING ERRCODE = '22023';
        END IF;
        SELECT ms.id
        INTO v_existing_id
        FROM public.managed_servers ms
        WHERE coalesce(ms.is_public, false) = false
          AND lower(trim(coalesce(ms.target_email, ''))) = v_target
          AND lower(trim(ms.server_name)) = lower(v_server_name)
        ORDER BY ms.updated_at DESC
        LIMIT 1;
    END IF;

    IF v_existing_id IS NOT NULL THEN
        UPDATE public.managed_servers
        SET target_email = v_target,
            is_public = v_is_public,
            server_name = v_server_name,
            vless_uri = v_uri,
            expires_at = p_expires_at,
            sort_order = coalesce(p_sort_order, 0),
            is_updated_badge = false,
            expiry_notified = false,
            updated_at = v_now
        WHERE id = v_existing_id;
        RETURN v_existing_id;
    ELSE
        INSERT INTO public.managed_servers (
            target_email,
            is_public,
            server_name,
            vless_uri,
            expires_at,
            sort_order,
            is_updated_badge,
            expiry_notified,
            updated_at
        )
        VALUES (
            v_target,
            v_is_public,
            v_server_name,
            v_uri,
            p_expires_at,
            coalesce(p_sort_order, 0),
            false,
            false,
            v_now
        )
        RETURNING id INTO v_existing_id;
        RETURN v_existing_id;
    END IF;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_upsert_server(text, text, text, timestamptz, boolean, text, integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_upsert_server(text, text, text, timestamptz, boolean, text, integer) TO anon, authenticated, service_role;

-- 5. SECURITY DEFINER RPC: public.admin_batch_upsert_servers(...)
--    p_servers format: [{"server_name": "...", "vless_uri": "...", "sort_order": 0}, ...]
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
    v_sort integer;
    v_idx integer := 0;
    v_saved_count integer := 0;
BEGIN
    IF NOT public._is_caller_admin(p_admin_email) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;

    IF p_servers IS NULL OR jsonb_typeof(p_servers) <> 'array' OR jsonb_array_length(p_servers) = 0 THEN
        RAISE EXCEPTION 'En az bir gecerli sunucu gerekli' USING ERRCODE = '22023';
    END IF;

    FOR v_item IN SELECT value FROM jsonb_array_elements(p_servers)
    LOOP
        v_uri := trim(coalesce(v_item ->> 'vless_uri', v_item ->> 'uri', ''));
        v_name := trim(coalesce(v_item ->> 'server_name', v_item ->> 'name', ''));
        v_sort := coalesce(NULLIF(v_item ->> 'sort_order', '')::integer, v_idx);

        IF v_uri <> '' THEN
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
                p_sort_order => v_sort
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

-- 6. Keep public.admin_get_members() excluding '__PUBLIC__' / is_public rows so
--    public servers never create a phantom member entry in the Members tab.
CREATE OR REPLACE FUNCTION public.admin_get_members(p_admin_email text DEFAULT NULL)
RETURNS TABLE (
    email text,
    display_name text,
    is_registered boolean,
    server_names text[],
    total_used_bytes bigint,
    last_active_at timestamptz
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
            lower(trim(u.email)) AS email,
            NULLIF(trim(coalesce(
                u.raw_user_meta_data ->> 'full_name',
                u.raw_user_meta_data ->> 'name',
                ''
            )), '') AS display_name,
            u.last_sign_in_at AS last_seen_at
        FROM auth.users u
        WHERE u.email IS NOT NULL AND length(trim(u.email)) > 0
    ),
    app_members AS (
        SELECT
            lower(trim(au.email)) AS email,
            NULLIF(trim(au.display_name), '') AS display_name,
            greatest(coalesce(au.used_bytes, 0), 0)::bigint AS used_bytes,
            au.last_seen_at AS last_seen_at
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
        UNION
        SELECT email FROM app_members
        UNION
        SELECT email FROM server_rows
        UNION
        SELECT email FROM usage_rows
    ),
    aggregated_servers AS (
        SELECT
            sr.email,
            array_agg(DISTINCT sr.server_name ORDER BY sr.server_name) AS server_names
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
        ae.email,
        coalesce(
            ap.display_name,
            am.display_name,
            split_part(ae.email, '@', 1)
        ) AS display_name,
        (am.email IS NOT NULL OR ap.email IS NOT NULL) AS is_registered,
        coalesce(ags.server_names, ARRAY[]::text[]) AS server_names,
        greatest(
            coalesce(agu.server_sum_bytes, 0),
            coalesce(ap.used_bytes, 0)
        )::bigint AS total_used_bytes,
        NULLIF(greatest(
            coalesce(agu.max_server_active_at, '-infinity'::timestamptz),
            coalesce(ap.last_seen_at, '-infinity'::timestamptz),
            coalesce(am.last_seen_at, '-infinity'::timestamptz)
        ), '-infinity'::timestamptz) AS last_active_at
    FROM all_emails ae
    LEFT JOIN auth_members am ON am.email = ae.email
    LEFT JOIN app_members ap ON ap.email = ae.email
    LEFT JOIN aggregated_servers ags ON ags.email = ae.email
    LEFT JOIN aggregated_usage agu ON agu.email = ae.email
    ORDER BY
        is_registered DESC,
        last_active_at DESC NULLS LAST,
        ae.email ASC;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_get_members(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_get_members(text) TO anon, authenticated, service_role;
