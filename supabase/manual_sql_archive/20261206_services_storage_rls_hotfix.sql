-- Align Services Marketplace hotfix
-- Fixes permission denied on public.service_listings from the Storage SELECT policy.
-- The previous policy queried service_listings.owner_user_id directly, but
-- authenticated users intentionally have only column-level SELECT on id.
-- Use the existing SECURITY DEFINER helper instead; this does not broaden
-- direct table access or expose private listing columns.

BEGIN;

DROP POLICY IF EXISTS service_images_storage_owner_select ON storage.objects;

CREATE POLICY service_images_storage_owner_select
ON storage.objects
FOR SELECT
TO authenticated
USING (
    bucket_id = 'service-images'
    AND (storage.foldername(name))[1] ~
        '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$'
    AND public.service_can_read(
        ((storage.foldername(name))[1])::uuid
    )
);

COMMIT;

-- Verification: the replacement policy must not directly query service_listings.
SELECT
    policyname,
    cmd,
    roles,
    qual
FROM pg_policies
WHERE schemaname = 'storage'
  AND tablename = 'objects'
  AND policyname IN (
      'service_images_storage_public_select',
      'service_images_storage_owner_select'
  )
ORDER BY policyname;

-- Expected: service_images_storage_owner_select uses public.service_can_read(...)
-- and contains no direct SELECT from public.service_listings.
