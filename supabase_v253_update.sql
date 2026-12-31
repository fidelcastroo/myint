-- Myint v2.5.3 Supabase Schema Update (Idempotent)
-- Adds optional admin_message_title and admin_message fields to public.forced_update_rules
-- and updates forced-update RPCs while preserving admin exemption, user exemptions,
-- and signed-out safety guards.
-- Safe to run multiple times in the Supabase SQL Editor.

ALTER TABLE public.forced_update_rules
    ADD COLUMN IF NOT EXISTS admin_message_title text NULL,
    ADD COLUMN IF NOT EXISTS admin_message text NULL;

-- Drop previous overload signatures cleanly so PostgREST sees one canonical definition.
DROP FUNCTION IF EXISTS public.admin_send_forced_update_all(text, integer, text, text, bigint, text, text, boolean);
DROP FUNCTION IF EXISTS public.admin_send_forced_update_all(text, integer, text, text, bigint, text, text, boolean, text, text);
CREATE OR REPLACE FUNCTION public.admin_send_forced_update_all(
    p_admin_email text,
    p_min_version_code integer,
    p_target_version_name text,
    p_apk_url text,
    p_apk_size_bytes bigint DEFAULT NULL,
    p_sha256_digest text DEFAULT NULL,
    p_changelog text DEFAULT NULL,
    p_exclude_admins boolean DEFAULT true,
    p_admin_message_title text DEFAULT NULL,
    p_admin_message text DEFAULT NULL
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
    v_msg_title text := NULLIF(trim(coalesce(p_admin_message_title, '')), '');
    v_msg_body text := NULLIF(left(trim(coalesce(p_admin_message, '')), 300), '');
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
        updated_at,
        admin_message_title,
        admin_message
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
        v_now,
        v_msg_title,
        v_msg_body
    )
    RETURNING id INTO v_rule_id;

    RETURN v_rule_id;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_send_forced_update_all(text, integer, text, text, bigint, text, text, boolean, text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_send_forced_update_all(text, integer, text, text, bigint, text, text, boolean, text, text) TO anon, authenticated, service_role;

DROP FUNCTION IF EXISTS public.admin_send_forced_update_users(text, text[], integer, text, text, bigint, text, text);
DROP FUNCTION IF EXISTS public.admin_send_forced_update_users(text, text[], integer, text, text, bigint, text, text, text, text);
CREATE OR REPLACE FUNCTION public.admin_send_forced_update_users(
    p_admin_email text,
    p_target_emails text[],
    p_min_version_code integer,
    p_target_version_name text,
    p_apk_url text,
    p_apk_size_bytes bigint DEFAULT NULL,
    p_sha256_digest text DEFAULT NULL,
    p_changelog text DEFAULT NULL,
    p_admin_message_title text DEFAULT NULL,
    p_admin_message text DEFAULT NULL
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
    v_msg_title text := NULLIF(trim(coalesce(p_admin_message_title, '')), '');
    v_msg_body text := NULLIF(left(trim(coalesce(p_admin_message, '')), 300), '');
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
            updated_at,
            admin_message_title,
            admin_message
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
            v_now,
            v_msg_title,
            v_msg_body
        );

        v_processed := v_processed + 1;
    END LOOP;

    RETURN v_processed;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_send_forced_update_users(text, text[], integer, text, text, bigint, text, text, text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_send_forced_update_users(text, text[], integer, text, text, bigint, text, text, text, text) TO anon, authenticated, service_role;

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
    updated_at timestamptz,
    admin_message_title text,
    admin_message text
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
        r.updated_at,
        r.admin_message_title,
        r.admin_message
    FROM public.forced_update_rules r
    WHERE r.is_active = true
    ORDER BY r.updated_at DESC, r.id DESC;
END;
$$;

REVOKE ALL ON FUNCTION public.admin_get_forced_update_rules(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_get_forced_update_rules(text) TO anon, authenticated, service_role;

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
    updated_at timestamptz,
    admin_message_title text,
    admin_message text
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
        r.updated_at,
        r.admin_message_title,
        r.admin_message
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

-- Reload PostgREST schema cache immediately
NOTIFY pgrst, 'reload schema';
