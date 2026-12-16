-- Testes do Arena Replay (banco local de teste)
\set ON_ERROR_STOP 1
begin;
insert into auth.users (id, email, raw_app_meta_data) values
 ('00000000-0000-0000-0000-0000000000a1', 'adm@t.local', '{"role":"admin"}'),
 ('00000000-0000-0000-0000-0000000000b1', 'resp@t.local', '{}');
insert into replay_courts (id, name, code) values ('50000000-0000-0000-0000-000000000001', 'Quadra 1', 'Q1');
insert into replay_devices (court_id, name, token_hash) values ('50000000-0000-0000-0000-000000000001', 'TV Box', 'abc123');
-- escolinha: terça (2) 08:00–10:00
insert into replay_private_windows (court_id, weekday, start_time, end_time) values ('50000000-0000-0000-0000-000000000001', 2, '08:00', '10:00');
do $$ begin
  -- 2026-12-15 é terça-feira
  assert replay_is_private_time('50000000-0000-0000-0000-000000000001', '2026-12-15 09:00-03'), 'terça 9h privado';
  assert not replay_is_private_time('50000000-0000-0000-0000-000000000001', '2026-12-15 19:00-03'), 'terça 19h público';
  assert (select count(*) from replay_device_by_token('abc123')) = 1, 'token válido';
  assert (select count(*) from replay_device_by_token('errado')) = 0, 'token inválido';
end $$;
insert into replay_clips (court_id, recorded_at, bucket, storage_path, status, is_private) values
 ('50000000-0000-0000-0000-000000000001', '2026-12-15 19:05-03', 'replays-public', 'q1/a.mp4', 'pronto', false),
 ('50000000-0000-0000-0000-000000000001', '2026-12-15 19:10-03', 'replays-public', 'q1/b.mp4', 'enviando', false),
 ('50000000-0000-0000-0000-000000000001', '2026-12-15 09:05-03', 'replays-private', 'q1/c.mp4', 'pronto', true);

-- Anônimo: busca pública só retorna o lance público e pronto
set local role anon;
do $$ begin
  assert (select count(*) from replay_search('q1', '2026-12-15')) = 1, 'busca pública: 1 lance';
  assert (select count(*) from replay_search('Q1', '2026-12-15', '19:00', 30)) = 1, 'janela 19h–19h30';
  assert (select count(*) from replay_search('Q1', '2026-12-15', '20:00', 30)) = 0, 'janela vazia';
  assert (select count(*) from replay_public_courts()) = 1, 'quadras públicas';
  begin
    perform 1 from replay_clips;
    raise exception 'FALHOU: anônimo leu tabela';
  exception when insufficient_privilege then null; end;
  begin
    perform replay_device_by_token('abc123');
    raise exception 'FALHOU: anônimo validou token';
  exception when insufficient_privilege then null; end;
end $$;
reset role;

-- Responsável logado vê também o lance da escolinha (pronto)
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000b1"}', true);
do $$ begin
  assert (select count(*) from replay_clips) = 2, 'responsável vê 2 lances prontos';
  assert (select count(*) from replay_devices) = 0, 'responsável não vê aparelhos';
  begin
    insert into replay_courts (name, code) values ('X', 'X');
    raise exception 'FALHOU: responsável criou quadra';
  exception when insufficient_privilege then null; end;
end $$;
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000a1"}', true);
do $$ begin
  assert (select count(*) from replay_clips) = 3, 'admin vê tudo';
  assert (select count(*) from replay_devices) = 1, 'admin vê aparelhos';
end $$;
do $$ declare t text; begin
  t := replay_create_device('50000000-0000-0000-0000-000000000001', 'Box 2');
  assert t like 'arp_%' and length(t) = 68, 'token gerado';
  assert (select count(*) from replay_devices where token_hash = encode(sha256(convert_to(t, 'UTF8')), 'hex')) = 1, 'hash confere';
end $$;
reset role;
select 'REPLAY: TODOS OS TESTES PASSARAM' as resultado;
rollback;
