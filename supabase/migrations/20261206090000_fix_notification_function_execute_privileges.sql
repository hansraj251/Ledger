-- Tighten direct EXECUTE privileges for notification trigger functions.
--
-- These functions are invoked by existing PostgreSQL triggers. Revoking
-- client-role EXECUTE privileges does not disable those triggers: PostgreSQL
-- checks the function privilege when CREATE TRIGGER is executed.
--
-- Rejected Online Party invitation removal remains an authenticated RPC.

BEGIN;

REVOKE ALL ON FUNCTION public.remove_rejected_online_party_invitation(uuid)
    FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.remove_rejected_online_party_invitation(uuid)
    TO authenticated;

REVOKE ALL ON FUNCTION public.notify_supplier_connection_change()
    FROM PUBLIC, anon, authenticated;

REVOKE ALL ON FUNCTION public.notify_supplier_purchase_order_change()
    FROM PUBLIC, anon, authenticated;

COMMIT;
