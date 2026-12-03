-- Cria perfis para usuários que já existiam no Auth antes da instalação do banco
insert into public.profiles (id, email, full_name, role)
select u.id, coalesce(u.email, ''), coalesce(u.raw_user_meta_data ->> 'full_name', ''), 'responsavel'
  from auth.users u
on conflict (id) do nothing;
