-- =====================================================================
-- ARENA REPLAY — armazenamento dos vídeos (Supabase Storage)
-- =====================================================================
-- replays-public  : lances públicos (link direto, sem login)
-- replays-private : lances em horário da escolinha (só usuários logados)
-- replay-sponsors : logos dos patrocinadores (público)
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types) values
  ('replays-public',  'replays-public',  true,  52428800, array['video/mp4', 'image/jpeg']),
  ('replays-private', 'replays-private', false, 52428800, array['video/mp4', 'image/jpeg']),
  ('replay-sponsors', 'replay-sponsors', true,  2097152,  array['image/png', 'image/jpeg', 'image/webp'])
on conflict (id) do nothing;

-- Envio de vídeos: apenas pela Edge Function (service_role), por URL assinada.
-- Leitura de lances privados: admin, professores e responsáveis logados.
create policy replay_private_read on storage.objects for select to authenticated
  using (bucket_id = 'replays-private' and public.current_user_role() in ('admin', 'professor', 'responsavel'));

-- Logos de patrocinadores: admin gerencia
create policy replay_sponsors_admin_write on storage.objects for all to authenticated
  using (bucket_id = 'replay-sponsors' and public.is_admin())
  with check (bucket_id = 'replay-sponsors' and public.is_admin());
