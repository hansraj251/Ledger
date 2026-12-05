BEGIN;

GRANT DELETE ON public.property_notifications TO authenticated;

DROP POLICY IF EXISTS property_notifications_delete_own
ON public.property_notifications;

CREATE POLICY property_notifications_delete_own
ON public.property_notifications
FOR DELETE
TO authenticated
USING (recipient_user_id = auth.uid());

COMMIT;
