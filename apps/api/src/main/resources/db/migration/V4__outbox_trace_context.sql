-- Contexto de rastreamento (W3C traceparent) da transação que gravou o evento. O relay publica em
-- outra thread, mais tarde; com este valor a publicação e o consumo continuam no mesmo trace.
alter table outbox_event add column trace_parent varchar(55);
