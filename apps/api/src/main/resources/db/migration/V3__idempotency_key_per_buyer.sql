-- A chave de idempotência pertence ao cliente que a gerou. Com usuários autenticados, ela passa a
-- ser única por comprador: duas pessoas podem gerar a mesma chave sem se afetar, e a resposta de
-- reutilização (422) não revela nada sobre compras de outra pessoa.

alter table purchase add column buyer_id uuid references app_user (id);

update purchase p
set buyer_id = c.owner_id
from card c
where c.id = p.card_id;

alter table purchase alter column buyer_id set not null;

alter table purchase drop constraint purchase_idempotency_key_key;
alter table purchase add constraint purchase_buyer_idempotency_key_uk unique (buyer_id, idempotency_key);
