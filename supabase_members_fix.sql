-- =============================================================================
-- Myint VPN - Supabase Members, Server Assignment & Usage Tracking Fix
-- Run this script once in the Supabase Dashboard -> SQL Editor.
-- =============================================================================

-- 1. Ensure usage tracking columns exist on public.managed_servers
ALTER TABLE public.managed_servers
    ADD COLUMN IF NOT EXISTS used_bytes bigint NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS last_active_at timestamptz;

-- 2. Ensure public.app_users exists for registered client profiles
CREATE TABLE IF NOT EXISTS public.app_users (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    email text NOT NULL UNIQUE,
    display_name text NOT NULL DEFAULT '',
    used_bytes bigint NOT NULL DEFAULT 0,
    active_server_name text,
    last_seen_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.app_users ENABLE ROW LEVEL SECURITY;

-- 3. Dedicated per-(email, server_name) usage table so usage on renamed or
--    personal servers is also retained and aggregated without double counting.
CREATE TABLE IF NOT EXISTS public.member_usage (
    email text NOT NULL,
    server_name text NOT NULL,
    used_bytes bigint NOT NULL DEFAULT 0,
    last_active_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (email, server_name)
);

ALTER TABLE public.member_usage ENABLE ROW LEVEL SECURITY;

-- 4. RLS policies for public.member_usage & public.app_users
--    Authenticated users (via Supabase Auth JWT) can access/update their own rows;
--    admins in public.app_admins can read all rows.
--    Note: Clients using AccountManager + anon key write via SECURITY DEFINER RPC
--    public.report_member_usage() and read members via public.admin_get_members().
DROP POLICY IF EXISTS member_usage_self_select ON public.member_usage;
CREATE POLICY member_usage_self_select
    ON public.member_usage
    FOR SELECT
    TO authenticated
    USING (
        lower(trim(email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
        OR EXISTS (
            SELECT 1 FROM public.app_admins a
            WHERE lower(trim(a.email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
        )
    );

DROP POLICY IF EXISTS member_usage_self_insert ON public.member_usage;
CREATE POLICY member_usage_self_insert
    ON public.member_usage
    FOR INSERT
    TO authenticated
    WITH CHECK (
        lower(trim(email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
    );

DROP POLICY IF EXISTS member_usage_self_update ON public.member_usage;
CREATE POLICY member_usage_self_update
    ON public.member_usage
    FOR UPDATE
    TO authenticated
    USING (
        lower(trim(email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
    )
    WITH CHECK (
        lower(trim(email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
    );

DROP POLICY IF EXISTS app_users_self_select ON public.app_users;
CREATE POLICY app_users_self_select
    ON public.app_users
    FOR SELECT
    TO authenticated
    USING (
        lower(trim(email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
        OR EXISTS (
            SELECT 1 FROM public.app_admins a
            WHERE lower(trim(a.email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
        )
    );

DROP POLICY IF EXISTS app_users_self_insert ON public.app_users;
CREATE POLICY app_users_self_insert
    ON public.app_users
    FOR INSERT
    TO authenticated
    WITH CHECK (
        lower(trim(email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
    );

DROP POLICY IF EXISTS app_users_self_update ON public.app_users;
CREATE POLICY app_users_self_update
    ON public.app_users
    FOR UPDATE
    TO authenticated
    USING (
        lower(trim(email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
    )
    WITH CHECK (
        lower(trim(email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
    );

-- 5. Internal helper to verify admin permissions via auth.uid(), JWT email, or
--    (for anon-key Google AccountManager clients without JWT) p_admin_email against public.app_admins.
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
    -- Allow direct SQL Editor / backend admin runs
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

    -- When authenticated via Supabase Auth JWT, enforce auth.uid() / JWT email strictly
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

    -- Fallback for anon-key client sessions that authenticate via Google AccountManager
    -- (matches public.check_is_admin(p_email); migrate client to Supabase Auth JWT for strict auth.uid() enforcement)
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

-- 6. SECURITY DEFINER RPC: public.admin_get_members()
--    Combines auth.users, public.app_users, public.managed_servers, and public.member_usage
--    so assigned members appear immediately even before logging in.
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
        WHERE au.email IS NOT NULL AND length(trim(au.email)) > 0
    ),
    server_rows AS (
        SELECT
            lower(trim(ms.target_email)) AS email,
            trim(ms.server_name) AS server_name,
            greatest(coalesce(ms.used_bytes, 0), 0)::bigint AS used_bytes,
            ms.last_active_at AS last_active_at
        FROM public.managed_servers ms
        WHERE ms.target_email IS NOT NULL
          AND length(trim(ms.target_email)) > 0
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
        WHERE mu.email IS NOT NULL AND length(trim(mu.email)) > 0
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

-- 7. SECURITY DEFINER RPC: public.report_member_usage(p_server_name, p_delta_bytes, p_email)
--    Records incremental upload+download traffic bytes from connected Android clients.
CREATE OR REPLACE FUNCTION public.report_member_usage(
    p_server_name text,
    p_delta_bytes bigint,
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
    v_server text := NULLIF(trim(coalesce(p_server_name, '')), '');
    v_delta bigint := greatest(coalesce(p_delta_bytes, 0), 0);
    v_now timestamptz := now();
BEGIN
    IF v_uid IS NOT NULL THEN
        v_email := lower(trim(coalesce(auth.jwt() ->> 'email', '')));
    ELSE
        v_email := lower(trim(coalesce(p_email, '')));
    END IF;

    IF v_email = '' THEN
        RETURN;
    END IF;

    IF v_server IS NOT NULL THEN
        INSERT INTO public.member_usage (email, server_name, used_bytes, last_active_at, updated_at)
        VALUES (v_email, v_server, v_delta, v_now, v_now)
        ON CONFLICT (email, server_name) DO UPDATE
        SET used_bytes = greatest(coalesce(public.member_usage.used_bytes, 0), 0) + v_delta,
            last_active_at = v_now,
            updated_at = v_now;

        UPDATE public.managed_servers ms
        SET used_bytes = greatest(coalesce(ms.used_bytes, 0), 0) + v_delta,
            last_active_at = v_now
        WHERE lower(trim(ms.target_email)) = v_email
          AND lower(trim(ms.server_name)) = lower(v_server);
    END IF;

    INSERT INTO public.app_users (email, display_name, used_bytes, active_server_name, last_seen_at)
    VALUES (
        v_email,
        split_part(v_email, '@', 1),
        v_delta,
        v_server,
        v_now
    )
    ON CONFLICT (email) DO UPDATE
    SET used_bytes = greatest(coalesce(public.app_users.used_bytes, 0), 0) + v_delta,
        active_server_name = coalesce(v_server, public.app_users.active_server_name),
        last_seen_at = v_now;
END;
$$;

REVOKE ALL ON FUNCTION public.report_member_usage(text, bigint, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.report_member_usage(text, bigint, text) TO anon, authenticated, service_role;
