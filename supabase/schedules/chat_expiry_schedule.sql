-- Run once after deploying the chat-expiry-cleanup Edge Function.
-- Enable pg_cron and pg_net in Supabase Database -> Extensions if not already enabled.
-- Replace the three placeholders. Store the service-role secret key in Vault; do not commit real values.

select vault.create_secret(
  'https://YOUR_PROJECT_REF.supabase.co',
  'chat_expiry_project_url'
);

select vault.create_secret(
  'YOUR_SUPABASE_SERVICE_ROLE_KEY',
  'chat_expiry_apikey'
);

select vault.create_secret(
  'YOUR_CHAT_EXPIRY_CRON_SECRET',
  'chat_expiry_cron_secret'
);

select cron.schedule(
  'chat-expiry-cleanup-every-minute',
  '* * * * *',
  $$
  select net.http_post(
    url := (
      select decrypted_secret
        from vault.decrypted_secrets
       where name = 'chat_expiry_project_url'
    ) || '/functions/v1/chat-expiry-cleanup',
    headers := jsonb_build_object(
      'Content-Type', 'application/json',
      'apikey', (
        select decrypted_secret
          from vault.decrypted_secrets
         where name = 'chat_expiry_apikey'
      ),
      'x-chat-expiry-secret', (
        select decrypted_secret
          from vault.decrypted_secrets
         where name = 'chat_expiry_cron_secret'
      )
    ),
    body := '{}'::jsonb
  ) as request_id;
  $$
);
