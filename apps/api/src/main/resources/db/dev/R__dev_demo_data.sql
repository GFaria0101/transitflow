-- Dados fictícios só para o perfil local.
insert into app_user (id, external_id, display_name, created_at)
values ('5d1c0f3e-7a55-4b8e-8f0e-000000000001', 'demo-passageiro', 'Passageiro Demo', now());

insert into card (id, number, owner_id, status, created_at)
values ('9a0c2b11-4d6e-4f8a-b1c2-000000000001', 'TF' || nextval('card_number_seq'),
        '5d1c0f3e-7a55-4b8e-8f0e-000000000001', 'ACTIVE', now());
