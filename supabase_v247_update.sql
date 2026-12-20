-- =============================================================================
-- Myint VPN v2.4.7 - Complete Idempotent Migration SQL
-- Run this script once in the Supabase Dashboard -> SQL Editor.
-- Consolidates v2.4.6 schema/RPCs and adds:
--   1. public.public_server_usage + record_public_server_usage + admin_get_public_server_users
--   2. public.app_users.quota_bytes + admin_set_user_quota + updated admin_get_members
--   3. get_user_quota_status RPC for reliable quota/usage client sync
-- =============================================================================

-- =============================================================================
-- 1. public.managed_servers: Normalize columns, deduplicate, enforce uniqueness
-- =============================================================================
ALTER TABLE public.managed_servers
    ADD COLUMN IF NOT EXISTS raw_uri text,
    ADD COLUMN IF NOT EXISTS is_public boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS sort_order integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS is_updated_badge boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS expiry_notified boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS used_bytes bigint NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS last_active_at timestamptz,
    ADD COLUMN IF NOT EXISTS updated_at timestamptz NOT NULL DEFAULT now();

ALTER TABLE public.managed_servers
    ALTER COLUMN target_email DROP NOT NULL;

UPDATE public.managed_servers
SET is_public = (
        coalesce(is_public, false)
        OR upper(trim(coalesce(target_email, ''))) = '__PUBLIC__'
    ),
    target_email = CASE
        WHEN coalesce(is_public, false)
             OR upper(trim(coalesce(target_email, ''))) = '__PUBLIC__'
             OR NULLIF(trim(coalesce(target_email, '')), '') IS NULL
            THEN '__PUBLIC__'
        ELSE lower(trim(target_email))
    END,
    raw_uri = coalesce(NULLIF(trim(raw_uri), ''), NULLIF(trim(vless_uri), ''), ''),
    vless_uri = coalesce(NULLIF(trim(vless_uri), ''), NULLIF(trim(raw_uri), ''), '');

WITH ranked AS (
    SELECT
        id,
        ROW_NUMBER() OVER (
            PARTITION BY
                coalesce(lower(trim(target_email)), '__PUBLIC__'),
                coalesce(is_public, false),
                coalesce(NULLIF(trim(coalesce(raw_uri, vless_uri, '')), ''), id::text)
            ORDER BY updated_at DESC NULLS LAST, id DESC
        ) AS rn
    FROM public.managed_servers
)
DELETE FROM public.managed_servers ms
USING ranked r
WHERE ms.id = r.id
  AND r.rn > 1;

CREATE OR REPLACE FUNCTION public._sync_managed_server_fields()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    NEW.is_public := coalesce(NEW.is_public, false)
        OR upper(trim(coalesce(NEW.target_email, ''))) = '__PUBLIC__'
        OR NULLIF(trim(coalesce(NEW.target_email, '')), '') IS NULL;

    IF NEW.is_public THEN
        NEW.target_email := '__PUBLIC__';
    ELSE
        NEW.target_email := lower(trim(NEW.target_email));
    END IF;

    NEW.server_name := trim(coalesce(NEW.server_name, ''));
    NEW.raw_uri := coalesce(NULLIF(trim(NEW.raw_uri), ''), NULLIF(trim(NEW.vless_uri), ''), '');
    NEW.vless_uri := coalesce(NULLIF(trim(NEW.vless_uri), ''), NULLIF(trim(NEW.raw_uri), ''), '');
    NEW.updated_at := coalesce(NEW.updated_at, now());
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_managed_servers_sync_fields ON public.managed_servers;
CREATE TRIGGER trg_managed_servers_sync_fields
    BEFORE INSERT OR UPDATE ON public.managed_servers
    FOR EACH ROW
    EXECUTE FUNCTION public._sync_managed_server_fields();

DROP INDEX IF EXISTS uq_managed_servers_target_public_uri;
CREATE UNIQUE INDEX uq_managed_servers_target_public_uri
    ON public.managed_servers (
        coalesce(lower(trim(target_email)), '__PUBLIC__'),
        is_public,
        coalesce(NULLIF(trim(raw_uri), ''), '')
    )
    WHERE NULLIF(trim(raw_uri), '') IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_managed_servers_is_public
    ON public.managed_servers (is_public, sort_order ASC, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_managed_servers_target_email
    ON public.managed_servers (lower(trim(coalesce(target_email, ''))), updated_at DESC);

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
            WHERE auth.uid() IS NOT NULL
              AND lower(trim(a.email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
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

-- =============================================================================
-- 2. Admin Verification Helper
-- =============================================================================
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

-- =============================================================================
-- 3. Server Assignment & Delivery RPCs
-- =============================================================================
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
    ELSE
        v_target := lower(trim(coalesce(p_target_email, '')));
        IF v_target = '' THEN
            RAISE EXCEPTION 'Hedef uye e-postasi gerekli' USING ERRCODE = '22023';
        END IF;
    END IF;

    SELECT ms.id
    INTO v_existing_id
    FROM public.managed_servers ms
    WHERE coalesce(ms.is_public, false) = v_is_public
      AND coalesce(lower(trim(ms.target_email)), '__PUBLIC__') = CASE WHEN v_is_public THEN '__PUBLIC__' ELSE v_target END
      AND (
          trim(coalesce(ms.raw_uri, ms.vless_uri, '')) = v_uri
          OR lower(trim(ms.server_name)) = lower(v_server_name)
      )
    ORDER BY
        (trim(coalesce(ms.raw_uri, ms.vless_uri, '')) = v_uri) DESC,
        ms.updated_at DESC
    LIMIT 1;

    IF v_existing_id IS NOT NULL THEN
        DELETE FROM public.managed_servers ms
        WHERE ms.id <> v_existing_id
          AND coalesce(ms.is_public, false) = v_is_public
          AND coalesce(lower(trim(ms.target_email)), '__PUBLIC__') = CASE WHEN v_is_public THEN '__PUBLIC__' ELSE v_target END
          AND trim(coalesce(ms.raw_uri, ms.vless_uri, '')) = v_uri;

        UPDATE public.managed_servers
        SET target_email = v_target,
            is_public = v_is_public,
            server_name = v_server_name,
            vless_uri = v_uri,
            raw_uri = v_uri,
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
            raw_uri,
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
        v_name := trim(coalesce(v_item ->> 'server_name', v_item ->> 'name', ''));
        v_sort := coalesce(NULLIF(v_item ->> 'sort_order', '')::integer, v_idx);

        IF v_uri <> '' AND NOT (v_uri = ANY(v_seen_uris)) THEN
            v_seen_uris := array_append(v_seen_uris, v_uri);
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
    sort_order integer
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
        ms.sort_order
    FROM public.managed_servers ms
    WHERE ms.is_public = true
       OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__'
       OR (
           v_email <> ''
           AND lower(trim(coalesce(ms.target_email, ''))) = v_email
       )
    ORDER BY
        (ms.is_public OR upper(trim(coalesce(ms.target_email, ''))) = '__PUBLIC__') ASC,
        ms.sort_order ASC,
        ms.updated_at DESC;
END;
$$;

REVOKE ALL ON FUNCTION public.get_user_managed_servers(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_user_managed_servers(text) TO anon, authenticated, service_role;

-- =============================================================================
-- 4. Public Server User Email Tracking ("Kullananlar")
-- =============================================================================
CREATE TABLE IF NOT EXISTS public.public_server_usage (
    id bigserial PRIMARY KEY,
    server_id text NOT NULL,
    server_name text,
    user_email text NOT NULL,
    connect_count integer NOT NULL DEFAULT 1,
    last_connected_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(server_id, user_email)
);

CREATE INDEX IF NOT EXISTS idx_public_server_usage_server_last
    ON public.public_server_usage (server_id, last_connected_at DESC);

ALTER TABLE public.public_server_usage ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS public_server_usage_admin_select ON public.public_server_usage;
CREATE POLICY public_server_usage_admin_select
    ON public.public_server_usage
    FOR SELECT
    TO authenticated
    USING (
        EXISTS (
            SELECT 1 FROM public.app_admins a
            WHERE lower(trim(a.email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
        )
    );

DROP POLICY IF EXISTS public_server_usage_own_select ON public.public_server_usage;
CREATE POLICY public_server_usage_own_select
    ON public.public_server_usage
    FOR SELECT
    TO authenticated
    USING (
        lower(trim(user_email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
    );

CREATE OR REPLACE FUNCTION public.record_public_server_usage(
    p_server_id text,
    p_server_name text DEFAULT NULL,
    p_user_email text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_server_id text := trim(coalesce(p_server_id, ''));
    v_server_name text := NULLIF(trim(coalesce(p_server_name, '')), '');
    v_email text;
    v_now timestamptz := now();
BEGIN
    IF v_uid IS NOT NULL THEN
        v_email := lower(trim(coalesce(auth.jwt() ->> 'email', p_user_email, '')));
    ELSE
        v_email := lower(trim(coalesce(p_user_email, '')));
    END IF;

    IF v_server_id = '' OR v_email = '' THEN
        RETURN;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM public.managed_servers ms
        WHERE ms.id::text = v_server_id
          AND (
              coalesce(ms.is_public, false) = true
              OR lower(trim(coalesce(ms.target_email, ''))) = '__public__'
          )
    ) THEN
        RETURN;
    END IF;

    INSERT INTO public.public_server_usage (
        server_id,
        server_name,
        user_email,
        connect_count,
        last_connected_at
    )
    VALUES (
        v_server_id,
        v_server_name,
        v_email,
        1,
        v_now
    )
    ON CONFLICT (server_id, user_email) DO UPDATE
    SET connect_count = greatest(coalesce(public.public_server_usage.connect_count, 0), 0) + 1,
        server_name = coalesce(EXCLUDED.server_name, public.public_server_usage.server_name),
        last_connected_at = v_now;
END;
$$;

REVOKE ALL ON FUNCTION public.record_public_server_usage(text, text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.record_public_server_usage(text, text, text) TO anon, authenticated, service_role;

CREATE OR REPLACE FUNCTION public.admin_get_public_server_users(
    p_admin_email text DEFAULT NULL,
    p_server_id text DEFAULT ''
)
RETURNS TABLE (
    user_email text,
    connect_count integer,
    last_connected_at timestamptz
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_server_id text := trim(coalesce(p_server_id, ''));
BEGIN
    IF NOT public._is_caller_admin(p_admin_email) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;

    RETURN QUERY
    SELECT
        psu.user_email,
        psu.connect_count,
        psu.last_connected_at
    FROM public.public_server_usage psu
    WHERE psu.server_id = v_server_id
    ORDER BY psu.last_connected_at DESC;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_get_public_server_users(text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_get_public_server_users(text, text) TO anon, authenticated, service_role;

-- =============================================================================
-- 5. Cloud Backup & Restore Table + Helper RPCs
-- =============================================================================
CREATE TABLE IF NOT EXISTS public.user_cloud_backups (
    user_id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
    user_email text NOT NULL,
    backup_payload jsonb NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_user_cloud_backups_email
    ON public.user_cloud_backups (lower(trim(user_email)));

ALTER TABLE public.user_cloud_backups ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS user_cloud_backups_select_own ON public.user_cloud_backups;
CREATE POLICY user_cloud_backups_select_own
    ON public.user_cloud_backups
    FOR SELECT
    TO authenticated
    USING (
        auth.uid() = user_id
        OR lower(trim(coalesce(auth.jwt() ->> 'email', ''))) = lower(trim(user_email))
    );

DROP POLICY IF EXISTS user_cloud_backups_insert_own ON public.user_cloud_backups;
CREATE POLICY user_cloud_backups_insert_own
    ON public.user_cloud_backups
    FOR INSERT
    TO authenticated
    WITH CHECK (
        auth.uid() = user_id
        OR lower(trim(coalesce(auth.jwt() ->> 'email', ''))) = lower(trim(user_email))
    );

DROP POLICY IF EXISTS user_cloud_backups_update_own ON public.user_cloud_backups;
CREATE POLICY user_cloud_backups_update_own
    ON public.user_cloud_backups
    FOR UPDATE
    TO authenticated
    USING (
        auth.uid() = user_id
        OR lower(trim(coalesce(auth.jwt() ->> 'email', ''))) = lower(trim(user_email))
    )
    WITH CHECK (
        auth.uid() = user_id
        OR lower(trim(coalesce(auth.jwt() ->> 'email', ''))) = lower(trim(user_email))
    );

CREATE TABLE IF NOT EXISTS public.user_backups (
    user_id text PRIMARY KEY,
    user_email text,
    payload jsonb NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.user_backups
    ADD COLUMN IF NOT EXISTS user_email text;

ALTER TABLE public.user_backups ENABLE ROW LEVEL SECURITY;

CREATE OR REPLACE FUNCTION public.upsert_cloud_backup(
    p_user_email text,
    p_backup_payload jsonb,
    p_user_hash text DEFAULT NULL
)
RETURNS timestamptz
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_email text;
    v_hash text;
    v_now timestamptz := now();
BEGIN
    IF v_uid IS NOT NULL THEN
        v_email := lower(trim(coalesce(auth.jwt() ->> 'email', p_user_email, '')));
    ELSE
        v_email := lower(trim(coalesce(p_user_email, '')));
    END IF;

    IF v_email = '' OR p_backup_payload IS NULL THEN
        RAISE EXCEPTION 'Gecerli e-posta ve yedek verisi gerekli' USING ERRCODE = '22023';
    END IF;

    IF v_uid IS NULL THEN
        SELECT u.id INTO v_uid
        FROM auth.users u
        WHERE lower(trim(u.email)) = v_email
        LIMIT 1;
    END IF;

    IF v_uid IS NOT NULL THEN
        INSERT INTO public.user_cloud_backups (user_id, user_email, backup_payload, updated_at)
        VALUES (v_uid, v_email, p_backup_payload, v_now)
        ON CONFLICT (user_id) DO UPDATE
        SET user_email = EXCLUDED.user_email,
            backup_payload = EXCLUDED.backup_payload,
            updated_at = v_now;
    END IF;

    v_hash := coalesce(NULLIF(trim(p_user_hash), ''), encode(digest(v_email, 'sha256'), 'hex'));
    INSERT INTO public.user_backups (user_id, user_email, payload, updated_at)
    VALUES (v_hash, v_email, p_backup_payload, v_now)
    ON CONFLICT (user_id) DO UPDATE
    SET user_email = EXCLUDED.user_email,
        payload = EXCLUDED.payload,
        updated_at = v_now;

    RETURN v_now;
END;
$$;

REVOKE ALL ON FUNCTION public.upsert_cloud_backup(text, jsonb, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.upsert_cloud_backup(text, jsonb, text) TO anon, authenticated, service_role;

CREATE OR REPLACE FUNCTION public.get_cloud_backup(
    p_user_email text DEFAULT NULL,
    p_user_hash text DEFAULT NULL
)
RETURNS TABLE (
    backup_payload jsonb,
    updated_at timestamptz
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_email text;
    v_hash text;
BEGIN
    IF v_uid IS NOT NULL THEN
        v_email := lower(trim(coalesce(auth.jwt() ->> 'email', p_user_email, '')));
    ELSE
        v_email := lower(trim(coalesce(p_user_email, '')));
    END IF;

    IF v_uid IS NOT NULL THEN
        RETURN QUERY
        SELECT ucb.backup_payload, ucb.updated_at
        FROM public.user_cloud_backups ucb
        WHERE ucb.user_id = v_uid
           OR (v_email <> '' AND lower(trim(ucb.user_email)) = v_email)
        ORDER BY ucb.updated_at DESC
        LIMIT 1;
        IF FOUND THEN
            RETURN;
        END IF;
    END IF;

    IF v_email <> '' THEN
        RETURN QUERY
        SELECT ucb.backup_payload, ucb.updated_at
        FROM public.user_cloud_backups ucb
        WHERE lower(trim(ucb.user_email)) = v_email
        ORDER BY ucb.updated_at DESC
        LIMIT 1;
        IF FOUND THEN
            RETURN;
        END IF;
    END IF;

    v_hash := coalesce(
        NULLIF(trim(p_user_hash), ''),
        CASE WHEN v_email <> '' THEN encode(digest(v_email, 'sha256'), 'hex') ELSE NULL END
    );

    RETURN QUERY
    SELECT ub.payload AS backup_payload, ub.updated_at
    FROM public.user_backups ub
    WHERE (v_hash IS NOT NULL AND ub.user_id = v_hash)
       OR (v_email <> '' AND lower(trim(coalesce(ub.user_email, ''))) = v_email)
    ORDER BY ub.updated_at DESC
    LIMIT 1;
END;
$$;

REVOKE ALL ON FUNCTION public.get_cloud_backup(text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_cloud_backup(text, text) TO anon, authenticated, service_role;

-- =============================================================================
-- 6. User Quota & Traffic Management (public.app_users + RPCs)
-- =============================================================================
CREATE TABLE IF NOT EXISTS public.app_users (
    email text PRIMARY KEY,
    user_id text,
    display_name text NOT NULL DEFAULT '',
    used_bytes bigint NOT NULL DEFAULT 0,
    bytes_downloaded bigint NOT NULL DEFAULT 0,
    bytes_uploaded bigint NOT NULL DEFAULT 0,
    total_bytes_used bigint NOT NULL DEFAULT 0,
    quota_bytes bigint NULL,
    active_server_name text,
    last_seen_at timestamptz NOT NULL DEFAULT now(),
    created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.app_users
    ADD COLUMN IF NOT EXISTS user_id text,
    ADD COLUMN IF NOT EXISTS display_name text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS used_bytes bigint NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS bytes_downloaded bigint NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS bytes_uploaded bigint NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS total_bytes_used bigint NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS quota_bytes bigint NULL,
    ADD COLUMN IF NOT EXISTS active_server_name text,
    ADD COLUMN IF NOT EXISTS last_seen_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS created_at timestamptz NOT NULL DEFAULT now();

-- Deduplicate mixed-case/whitespace email rows before enforcing unique index
WITH ranked_users AS (
    SELECT
        ctid,
        lower(trim(email)) AS norm_email,
        max(greatest(coalesce(total_bytes_used, 0), coalesce(used_bytes, 0), coalesce(bytes_downloaded, 0) + coalesce(bytes_uploaded, 0)))
            OVER (PARTITION BY lower(trim(email))) AS max_total,
        max(coalesce(bytes_downloaded, 0))
            OVER (PARTITION BY lower(trim(email))) AS max_dl,
        max(coalesce(bytes_uploaded, 0))
            OVER (PARTITION BY lower(trim(email))) AS max_ul,
        max(quota_bytes)
            OVER (PARTITION BY lower(trim(email))) AS merged_quota,
        ROW_NUMBER() OVER (
            PARTITION BY lower(trim(email))
            ORDER BY last_seen_at DESC NULLS LAST, created_at ASC NULLS LAST, ctid ASC
        ) AS rn
    FROM public.app_users
    WHERE email IS NOT NULL AND length(trim(email)) > 0
),
updated_winner AS (
    UPDATE public.app_users au
    SET email = ru.norm_email,
        total_bytes_used = greatest(coalesce(au.total_bytes_used, 0), ru.max_total),
        used_bytes = greatest(coalesce(au.used_bytes, 0), ru.max_total),
        bytes_downloaded = greatest(coalesce(au.bytes_downloaded, 0), ru.max_dl),
        bytes_uploaded = greatest(coalesce(au.bytes_uploaded, 0), ru.max_ul),
        quota_bytes = coalesce(au.quota_bytes, ru.merged_quota)
    FROM ranked_users ru
    WHERE au.ctid = ru.ctid
      AND ru.rn = 1
    RETURNING ru.ctid
)
DELETE FROM public.app_users au
USING ranked_users ru
WHERE au.ctid = ru.ctid
  AND ru.rn > 1;

CREATE UNIQUE INDEX IF NOT EXISTS uq_app_users_email_lower
    ON public.app_users (lower(trim(email)));

UPDATE public.app_users
SET total_bytes_used = greatest(
        coalesce(total_bytes_used, 0),
        coalesce(used_bytes, 0),
        coalesce(bytes_downloaded, 0) + coalesce(bytes_uploaded, 0)
    ),
    used_bytes = greatest(
        coalesce(used_bytes, 0),
        coalesce(total_bytes_used, 0),
        coalesce(bytes_downloaded, 0) + coalesce(bytes_uploaded, 0)
    ),
    created_at = coalesce(created_at, last_seen_at, now()),
    last_seen_at = coalesce(last_seen_at, now());

-- Explicitly enforce NULL default for unassigned accounts and clear legacy 0 rows
ALTER TABLE public.app_users
    ALTER COLUMN quota_bytes SET DEFAULT NULL;

UPDATE public.app_users
SET quota_bytes = NULL
WHERE quota_bytes = 0;

ALTER TABLE public.app_users ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS app_users_select_own_or_admin ON public.app_users;
CREATE POLICY app_users_select_own_or_admin
    ON public.app_users
    FOR SELECT
    TO authenticated
    USING (
        lower(trim(coalesce(email, ''))) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
        OR EXISTS (
            SELECT 1 FROM public.app_admins a
            WHERE lower(trim(a.email)) = lower(trim(coalesce(auth.jwt() ->> 'email', '')))
        )
    );

DROP FUNCTION IF EXISTS public.admin_set_user_quota(text, text, numeric);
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
        INSERT INTO public.app_users (
            email,
            display_name,
            quota_bytes,
            last_seen_at,
            created_at
        )
        VALUES (
            v_email,
            split_part(v_email, '@', 1),
            v_quota_bytes,
            v_now,
            v_now
        )
        ON CONFLICT (email) DO UPDATE
        SET quota_bytes = EXCLUDED.quota_bytes;
    END IF;

    RETURN v_quota_bytes;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_set_user_quota(text, text, numeric) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_set_user_quota(text, text, numeric) TO anon, authenticated, service_role;

DROP FUNCTION IF EXISTS public.get_user_quota_status(text);
CREATE OR REPLACE FUNCTION public.get_user_quota_status(p_email text DEFAULT NULL)
RETURNS TABLE (
    email text,
    quota_bytes bigint,
    total_bytes_used bigint,
    bytes_downloaded bigint,
    bytes_uploaded bigint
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

    IF v_email = '' THEN
        RETURN;
    END IF;

    RETURN QUERY
    SELECT
        lower(trim(au.email)) AS email,
        CASE
            WHEN au.quota_bytes = -1 THEN -1::bigint
            WHEN au.quota_bytes IS NOT NULL AND au.quota_bytes > 0 THEN au.quota_bytes
            ELSE NULL::bigint
        END AS quota_bytes,
        greatest(
            coalesce(au.total_bytes_used, 0),
            coalesce(au.used_bytes, 0),
            coalesce(au.bytes_downloaded, 0) + coalesce(au.bytes_uploaded, 0)
        )::bigint AS total_bytes_used,
        greatest(coalesce(au.bytes_downloaded, 0), 0)::bigint AS bytes_downloaded,
        greatest(coalesce(au.bytes_uploaded, 0), 0)::bigint AS bytes_uploaded
    FROM public.app_users au
    WHERE lower(trim(au.email)) = v_email
    LIMIT 1;
END;
$$;

REVOKE ALL ON FUNCTION public.get_user_quota_status(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_user_quota_status(text) TO anon, authenticated, service_role;

DROP FUNCTION IF EXISTS public.admin_get_members(text);
DROP FUNCTION IF EXISTS public.admin_get_members();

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
            NULLIF(trim(au.display_name), '') AS display_name,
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
        coalesce(
            ap.display_name,
            am.display_name,
            split_part(ae.email, '@', 1)
        ) AS display_name,
        (am.email IS NOT NULL OR ap.email IS NOT NULL) AS is_registered,
        coalesce(ags.server_names, ARRAY[]::text[]) AS server_names,
        greatest(
            coalesce(agu.server_sum_bytes, 0),
            coalesce(ap.total_bytes_used, 0)
        )::bigint AS total_bytes_used,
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
    ORDER BY
        last_seen_at DESC NULLS LAST,
        ae.email ASC;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_get_members(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_get_members(text) TO anon, authenticated, service_role;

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
            email,
            user_id,
            display_name,
            used_bytes,
            bytes_downloaded,
            bytes_uploaded,
            total_bytes_used,
            active_server_name,
            last_seen_at,
            created_at
        )
        VALUES (
            v_email,
            v_uid::text,
            split_part(v_email, '@', 1),
            v_total,
            v_dl,
            v_ul,
            v_total,
            v_server,
            v_now,
            v_now
        )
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

-- ============================================================================
-- Admin-Controlled Mandatory Forced Update Rules & RPCs (idempotent)
-- ============================================================================

CREATE TABLE IF NOT EXISTS public.forced_update_rules (
    id bigserial PRIMARY KEY,
    target_scope text NOT NULL CHECK (target_scope IN ('all', 'user')),
    target_email text,
    min_version_code integer NOT NULL CHECK (min_version_code > 0),
    target_version_name text NOT NULL,
    apk_url text NOT NULL,
    apk_size_bytes bigint,
    sha256_digest text,
    changelog text,
    exclude_admins boolean NOT NULL DEFAULT false,
    is_active boolean NOT NULL DEFAULT true,
    created_by text,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_forced_update_scope_email CHECK (
        (target_scope = 'all' AND target_email IS NULL)
        OR (target_scope = 'user' AND target_email IS NOT NULL AND length(trim(target_email)) > 0)
    )
);

-- ============================================================================
-- Forced Update Exemptions Table (idempotent)
-- ============================================================================

CREATE TABLE IF NOT EXISTS public.forced_update_exemptions (
    id bigserial PRIMARY KEY,
    target_email text NOT NULL,
    exempt_up_to_version_code integer CHECK (exempt_up_to_version_code IS NULL OR exempt_up_to_version_code > 0),
    is_active boolean NOT NULL DEFAULT true,
    created_by text,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_forced_update_exemptions_target_email UNIQUE (target_email)
);

-- Normalize any pre-existing target_email values safely before enforcing lowercase uniqueness
WITH ranked_exemptions AS (
    SELECT
        id,
        lower(trim(target_email)) AS norm_email,
        ROW_NUMBER() OVER (
            PARTITION BY lower(trim(target_email))
            ORDER BY is_active DESC, updated_at DESC, id DESC
        ) AS rn
    FROM public.forced_update_exemptions
    WHERE target_email IS NOT NULL AND length(trim(target_email)) > 0
)
DELETE FROM public.forced_update_exemptions e
USING ranked_exemptions r
WHERE e.id = r.id AND r.rn > 1;

UPDATE public.forced_update_exemptions
SET target_email = lower(trim(target_email))
WHERE target_email IS NOT NULL AND target_email <> lower(trim(target_email));

ALTER TABLE public.forced_update_exemptions ENABLE ROW LEVEL SECURITY;

REVOKE INSERT, UPDATE, DELETE ON TABLE public.forced_update_exemptions FROM anon, authenticated;
DROP POLICY IF EXISTS forced_update_exemptions_no_direct_access ON public.forced_update_exemptions;
CREATE POLICY forced_update_exemptions_no_direct_access
    ON public.forced_update_exemptions
    FOR ALL
    TO anon, authenticated
    USING (false)
    WITH CHECK (false);

-- Normalize any pre-existing target_email values safely before partial unique index creation
UPDATE public.forced_update_rules
SET target_email = NULL
WHERE target_scope = 'all' AND target_email IS NOT NULL;

UPDATE public.forced_update_rules
SET target_email = lower(trim(target_email))
WHERE target_scope = 'user' AND target_email IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS idx_forced_update_all_active
    ON public.forced_update_rules (target_scope)
    WHERE target_scope = 'all' AND is_active = true;

CREATE UNIQUE INDEX IF NOT EXISTS idx_forced_update_user_active
    ON public.forced_update_rules (lower(trim(target_email)))
    WHERE target_scope = 'user' AND is_active = true;

ALTER TABLE public.forced_update_rules ENABLE ROW LEVEL SECURITY;

-- Block direct client mutations; all reads/writes go through SECURITY DEFINER RPCs
REVOKE INSERT, UPDATE, DELETE ON TABLE public.forced_update_rules FROM anon, authenticated;
DROP POLICY IF EXISTS forced_update_rules_no_direct_access ON public.forced_update_rules;
CREATE POLICY forced_update_rules_no_direct_access
    ON public.forced_update_rules
    FOR ALL
    TO anon, authenticated
    USING (false)
    WITH CHECK (false);

DROP FUNCTION IF EXISTS public.admin_send_forced_update_all(text, integer, text, text, bigint, text, text, boolean);
CREATE OR REPLACE FUNCTION public.admin_send_forced_update_all(
    p_admin_email text,
    p_min_version_code integer,
    p_target_version_name text,
    p_apk_url text,
    p_apk_size_bytes bigint DEFAULT NULL,
    p_sha256_digest text DEFAULT NULL,
    p_changelog text DEFAULT NULL,
    p_exclude_admins boolean DEFAULT true
)
RETURNS bigint
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_admin_email text := lower(trim(coalesce(p_admin_email, '')));
    v_version_name text := trim(coalesce(p_target_version_name, ''));
    v_apk_url text := trim(coalesce(p_apk_url, ''));
    v_digest text := NULLIF(lower(trim(coalesce(p_sha256_digest, ''))), '');
    v_changelog text := NULLIF(trim(coalesce(p_changelog, '')), '');
    v_rule_id bigint;
    v_now timestamptz := now();
BEGIN
    IF NOT coalesce(public.check_is_admin(v_admin_email), false) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;

    IF p_min_version_code IS NULL OR p_min_version_code <= 0 THEN
        RAISE EXCEPTION 'Gecerli bir min_version_code girin' USING ERRCODE = '22023';
    END IF;

    IF v_version_name = '' OR v_apk_url = '' OR v_apk_url NOT LIKE 'https://%' THEN
        RAISE EXCEPTION 'Gecerli surum adi ve https APK URL gerekli' USING ERRCODE = '22023';
    END IF;

    UPDATE public.forced_update_rules
    SET is_active = false,
        updated_at = v_now
    WHERE target_scope = 'all'
      AND is_active = true;

    -- Admins are always exempt on the server side regardless of p_exclude_admins.
    INSERT INTO public.forced_update_rules (
        target_scope,
        target_email,
        min_version_code,
        target_version_name,
        apk_url,
        apk_size_bytes,
        sha256_digest,
        changelog,
        exclude_admins,
        is_active,
        created_by,
        updated_at
    )
    VALUES (
        'all',
        NULL,
        p_min_version_code,
        v_version_name,
        v_apk_url,
        CASE WHEN p_apk_size_bytes IS NOT NULL AND p_apk_size_bytes > 0 THEN p_apk_size_bytes ELSE NULL END,
        v_digest,
        v_changelog,
        true,
        true,
        v_admin_email,
        v_now
    )
    RETURNING id INTO v_rule_id;

    RETURN v_rule_id;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_send_forced_update_all(text, integer, text, text, bigint, text, text, boolean) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_send_forced_update_all(text, integer, text, text, bigint, text, text, boolean) TO anon, authenticated, service_role;

DROP FUNCTION IF EXISTS public.admin_send_forced_update_users(text, text[], integer, text, text, bigint, text, text);
CREATE OR REPLACE FUNCTION public.admin_send_forced_update_users(
    p_admin_email text,
    p_target_emails text[],
    p_min_version_code integer,
    p_target_version_name text,
    p_apk_url text,
    p_apk_size_bytes bigint DEFAULT NULL,
    p_sha256_digest text DEFAULT NULL,
    p_changelog text DEFAULT NULL
)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_admin_email text := lower(trim(coalesce(p_admin_email, '')));
    v_version_name text := trim(coalesce(p_target_version_name, ''));
    v_apk_url text := trim(coalesce(p_apk_url, ''));
    v_digest text := NULLIF(lower(trim(coalesce(p_sha256_digest, ''))), '');
    v_changelog text := NULLIF(trim(coalesce(p_changelog, '')), '');
    v_email text;
    v_processed integer := 0;
    v_now timestamptz := now();
BEGIN
    IF NOT coalesce(public.check_is_admin(v_admin_email), false) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;

    IF p_min_version_code IS NULL OR p_min_version_code <= 0 THEN
        RAISE EXCEPTION 'Gecerli bir min_version_code girin' USING ERRCODE = '22023';
    END IF;

    IF v_version_name = '' OR v_apk_url = '' OR v_apk_url NOT LIKE 'https://%' THEN
        RAISE EXCEPTION 'Gecerli surum adi ve https APK URL gerekli' USING ERRCODE = '22023';
    END IF;

    IF p_target_emails IS NULL OR array_length(p_target_emails, 1) IS NULL THEN
        RAISE EXCEPTION 'En az bir hedef e-posta adresi girin' USING ERRCODE = '22023';
    END IF;

    FOR v_email IN
        SELECT DISTINCT lower(trim(e))
        FROM unnest(p_target_emails) AS e
        WHERE e IS NOT NULL
          AND length(trim(e)) > 0
          AND trim(e) ~* '^[^@\s]+@[^@\s]+\.[^@\s]+$'
    LOOP
        -- Silently skip admin accounts; admins never receive forced update rules.
        IF coalesce(public.check_is_admin(v_email), false) THEN
            CONTINUE;
        END IF;

        -- Targeted re-send lifts any prior active exemption for this user.
        UPDATE public.forced_update_exemptions
        SET is_active = false,
            updated_at = v_now
        WHERE lower(trim(target_email)) = v_email
          AND is_active = true;

        UPDATE public.forced_update_rules
        SET is_active = false,
            updated_at = v_now
        WHERE target_scope = 'user'
          AND lower(trim(target_email)) = v_email
          AND is_active = true;

        INSERT INTO public.forced_update_rules (
            target_scope,
            target_email,
            min_version_code,
            target_version_name,
            apk_url,
            apk_size_bytes,
            sha256_digest,
            changelog,
            exclude_admins,
            is_active,
            created_by,
            updated_at
        )
        VALUES (
            'user',
            v_email,
            p_min_version_code,
            v_version_name,
            v_apk_url,
            CASE WHEN p_apk_size_bytes IS NOT NULL AND p_apk_size_bytes > 0 THEN p_apk_size_bytes ELSE NULL END,
            v_digest,
            v_changelog,
            false,
            true,
            v_admin_email,
            v_now
        );

        v_processed := v_processed + 1;
    END LOOP;

    RETURN v_processed;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_send_forced_update_users(text, text[], integer, text, text, bigint, text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_send_forced_update_users(text, text[], integer, text, text, bigint, text, text) TO anon, authenticated, service_role;

DROP FUNCTION IF EXISTS public.admin_get_forced_update_rules(text);
CREATE OR REPLACE FUNCTION public.admin_get_forced_update_rules(
    p_admin_email text
)
RETURNS TABLE (
    id bigint,
    target_scope text,
    target_email text,
    min_version_code integer,
    target_version_name text,
    apk_url text,
    apk_size_bytes bigint,
    sha256_digest text,
    changelog text,
    exclude_admins boolean,
    is_active boolean,
    created_by text,
    updated_at timestamptz
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_admin_email text := lower(trim(coalesce(p_admin_email, '')));
BEGIN
    IF NOT coalesce(public.check_is_admin(v_admin_email), false) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;

    RETURN QUERY
    SELECT
        r.id,
        r.target_scope,
        r.target_email,
        r.min_version_code,
        r.target_version_name,
        r.apk_url,
        r.apk_size_bytes,
        r.sha256_digest,
        r.changelog,
        r.exclude_admins,
        r.is_active,
        r.created_by,
        r.updated_at
    FROM public.forced_update_rules r
    WHERE r.is_active = true
    ORDER BY r.updated_at DESC, r.id DESC;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_get_forced_update_rules(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_get_forced_update_rules(text) TO anon, authenticated, service_role;

DROP FUNCTION IF EXISTS public.admin_revoke_forced_update(text, bigint);
CREATE OR REPLACE FUNCTION public.admin_revoke_forced_update(
    p_admin_email text,
    p_rule_id bigint
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_admin_email text := lower(trim(coalesce(p_admin_email, '')));
BEGIN
    IF NOT coalesce(public.check_is_admin(v_admin_email), false) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;

    UPDATE public.forced_update_rules
    SET is_active = false,
        updated_at = now()
    WHERE id = p_rule_id
      AND is_active = true;

    RETURN FOUND;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_revoke_forced_update(text, bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_revoke_forced_update(text, bigint) TO anon, authenticated, service_role;

DROP FUNCTION IF EXISTS public.admin_revoke_all_forced_updates(text);
CREATE OR REPLACE FUNCTION public.admin_revoke_all_forced_updates(
    p_admin_email text
)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_admin_email text := lower(trim(coalesce(p_admin_email, '')));
    v_cancelled integer := 0;
BEGIN
    IF NOT coalesce(public.check_is_admin(v_admin_email), false) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;

    UPDATE public.forced_update_rules
    SET is_active = false,
        updated_at = now()
    WHERE is_active = true;

    GET DIAGNOSTICS v_cancelled = ROW_COUNT;
    RETURN v_cancelled;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_revoke_all_forced_updates(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_revoke_all_forced_updates(text) TO anon, authenticated, service_role;

DROP FUNCTION IF EXISTS public.admin_cancel_forced_update_for_users(text, text[], boolean);
CREATE OR REPLACE FUNCTION public.admin_cancel_forced_update_for_users(
    p_admin_email text,
    p_target_emails text[],
    p_exempt_future_versions boolean DEFAULT false
)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_admin_email text := lower(trim(coalesce(p_admin_email, '')));
    v_email text;
    v_processed integer := 0;
    v_all_min_version_code integer;
    v_exempt_all boolean := coalesce(p_exempt_future_versions, false);
    v_now timestamptz := now();
BEGIN
    IF NOT coalesce(public.check_is_admin(v_admin_email), false) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;

    IF p_target_emails IS NULL OR array_length(p_target_emails, 1) IS NULL THEN
        RAISE EXCEPTION 'En az bir hedef e-posta adresi girin' USING ERRCODE = '22023';
    END IF;

    SELECT r.min_version_code
    INTO v_all_min_version_code
    FROM public.forced_update_rules r
    WHERE r.target_scope = 'all'
      AND r.is_active = true
    ORDER BY r.min_version_code DESC, r.updated_at DESC, r.id DESC
    LIMIT 1;

    FOR v_email IN
        SELECT DISTINCT lower(trim(e))
        FROM unnest(p_target_emails) AS e
        WHERE e IS NOT NULL
          AND length(trim(e)) > 0
          AND trim(e) ~* '^[^@\s]+@[^@\s]+\.[^@\s]+$'
    LOOP
        UPDATE public.forced_update_rules
        SET is_active = false,
            updated_at = v_now
        WHERE target_scope = 'user'
          AND lower(trim(target_email)) = v_email
          AND is_active = true;

        IF v_exempt_all OR v_all_min_version_code IS NOT NULL THEN
            INSERT INTO public.forced_update_exemptions (
                target_email,
                exempt_up_to_version_code,
                is_active,
                created_by,
                updated_at
            )
            VALUES (
                v_email,
                CASE WHEN v_exempt_all THEN NULL ELSE v_all_min_version_code END,
                true,
                v_admin_email,
                v_now
            )
            ON CONFLICT (target_email) DO UPDATE
            SET exempt_up_to_version_code = CASE
                    WHEN v_exempt_all THEN NULL
                    WHEN public.forced_update_exemptions.is_active = true
                         AND public.forced_update_exemptions.exempt_up_to_version_code IS NULL THEN NULL
                    WHEN public.forced_update_exemptions.is_active = true
                         AND public.forced_update_exemptions.exempt_up_to_version_code IS NOT NULL
                        THEN greatest(public.forced_update_exemptions.exempt_up_to_version_code, EXCLUDED.exempt_up_to_version_code)
                    ELSE EXCLUDED.exempt_up_to_version_code
                END,
                is_active = true,
                created_by = v_admin_email,
                updated_at = v_now;
        END IF;

        v_processed := v_processed + 1;
    END LOOP;

    RETURN v_processed;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_cancel_forced_update_for_users(text, text[], boolean) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_cancel_forced_update_for_users(text, text[], boolean) TO anon, authenticated, service_role;

DROP FUNCTION IF EXISTS public.admin_get_forced_update_exemptions(text);
CREATE OR REPLACE FUNCTION public.admin_get_forced_update_exemptions(
    p_admin_email text
)
RETURNS TABLE (
    id bigint,
    target_email text,
    exempt_up_to_version_code integer,
    is_active boolean,
    created_by text,
    updated_at timestamptz
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_admin_email text := lower(trim(coalesce(p_admin_email, '')));
BEGIN
    IF NOT coalesce(public.check_is_admin(v_admin_email), false) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;

    RETURN QUERY
    SELECT
        e.id,
        e.target_email,
        e.exempt_up_to_version_code,
        e.is_active,
        e.created_by,
        e.updated_at
    FROM public.forced_update_exemptions e
    WHERE e.is_active = true
    ORDER BY e.updated_at DESC, e.id DESC;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_get_forced_update_exemptions(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_get_forced_update_exemptions(text) TO anon, authenticated, service_role;

DROP FUNCTION IF EXISTS public.admin_remove_forced_update_exemption(text, text);
CREATE OR REPLACE FUNCTION public.admin_remove_forced_update_exemption(
    p_admin_email text,
    p_target_email text
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_admin_email text := lower(trim(coalesce(p_admin_email, '')));
    v_target_email text := lower(trim(coalesce(p_target_email, '')));
BEGIN
    IF NOT coalesce(public.check_is_admin(v_admin_email), false) THEN
        RAISE EXCEPTION 'Yetkisiz erisim: yonetici yetkisi gerekli' USING ERRCODE = '42501';
    END IF;

    IF v_target_email = '' THEN
        RAISE EXCEPTION 'Gecerli hedef e-posta gerekli' USING ERRCODE = '22023';
    END IF;

    UPDATE public.forced_update_exemptions
    SET is_active = false,
        updated_at = now()
    WHERE lower(trim(target_email)) = v_target_email
      AND is_active = true;

    RETURN FOUND;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_remove_forced_update_exemption(text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_remove_forced_update_exemption(text, text) TO anon, authenticated, service_role;

DROP FUNCTION IF EXISTS public.get_pending_forced_update(text);
CREATE OR REPLACE FUNCTION public.get_pending_forced_update(
    p_user_email text DEFAULT NULL
)
RETURNS TABLE (
    id bigint,
    target_scope text,
    target_email text,
    min_version_code integer,
    target_version_name text,
    apk_url text,
    apk_size_bytes bigint,
    sha256_digest text,
    changelog text,
    exclude_admins boolean,
    updated_at timestamptz
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_email text := lower(trim(coalesce(nullif(trim(auth.jwt() ->> 'email'), ''), p_user_email, '')));
BEGIN
    -- Never return mandatory updates (including 'all' scope) when no user email is signed in.
    IF v_email = '' THEN
        RETURN;
    END IF;

    -- Admins are always exempt from mandatory updates regardless of active rules or exclude_admins.
    IF coalesce(public.check_is_admin(v_email), false) THEN
        RETURN;
    END IF;

    RETURN QUERY
    SELECT
        r.id,
        r.target_scope,
        r.target_email,
        r.min_version_code,
        r.target_version_name,
        r.apk_url,
        r.apk_size_bytes,
        r.sha256_digest,
        r.changelog,
        r.exclude_admins,
        r.updated_at
    FROM public.forced_update_rules r
    WHERE r.is_active = true
      AND (
          (r.target_scope = 'user' AND v_email <> '' AND lower(trim(r.target_email)) = v_email)
          OR r.target_scope = 'all'
      )
      AND NOT EXISTS (
          SELECT 1
          FROM public.forced_update_exemptions ex
          WHERE v_email <> ''
            AND ex.is_active = true
            AND lower(trim(ex.target_email)) = v_email
            AND (
                ex.exempt_up_to_version_code IS NULL
                OR r.min_version_code <= ex.exempt_up_to_version_code
            )
      )
    ORDER BY r.min_version_code DESC, r.updated_at DESC, r.id DESC
    LIMIT 1;
END;
$$;

REVOKE ALL ON FUNCTION public.get_pending_forced_update(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_pending_forced_update(text) TO anon, authenticated, service_role;

-- Reload PostgREST schema cache so new tables, columns, and RPCs are live immediately
NOTIFY pgrst, 'reload schema';
