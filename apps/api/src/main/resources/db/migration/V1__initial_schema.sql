-- Usuários e cartões -------------------------------------------------------

create table app_user (
    id           uuid primary key,
    external_id  varchar(100) not null unique,
    display_name varchar(100) not null,
    created_at   timestamptz  not null
);

create sequence card_number_seq start with 1000000001;

create table card (
    id         uuid primary key,
    number     varchar(20) not null unique,
    owner_id   uuid        not null references app_user (id),
    status     varchar(20) not null check (status in ('ACTIVE', 'BLOCKED')),
    created_at timestamptz not null
);

create index card_owner_idx on card (owner_id);

-- Catálogo ------------------------------------------------------------------

create table product (
    id            uuid primary key,
    code          varchar(40)   not null unique,
    name          varchar(100)  not null,
    price         numeric(10, 2) not null check (price >= 0),
    currency      char(3)       not null,
    validity_days integer check (validity_days > 0),
    trips         integer check (trips > 0),
    active        boolean       not null default true,
    constraint product_has_rule check (validity_days is not null or trips is not null)
);

-- Compras e pagamentos ------------------------------------------------------

create table purchase (
    id              uuid primary key,
    idempotency_key varchar(100)   not null unique,
    request_hash    char(64)       not null,
    card_id         uuid           not null references card (id),
    product_id      uuid           not null references product (id),
    amount          numeric(10, 2) not null check (amount >= 0),
    currency        char(3)        not null,
    status          varchar(30)    not null check (status in
        ('PENDING_PAYMENT', 'PAYMENT_DECLINED', 'PAID', 'COMPLETED', 'LOADING_FAILED')),
    created_at      timestamptz    not null,
    updated_at      timestamptz    not null
);

create index purchase_card_idx on purchase (card_id, created_at desc);

create table payment (
    id                 uuid primary key,
    purchase_id        uuid        not null unique references purchase (id),
    provider_reference varchar(64) not null unique,
    status             varchar(20) not null check (status in ('PENDING', 'CONFIRMED', 'DECLINED')),
    created_at         timestamptz not null,
    updated_at         timestamptz not null
);

-- Carregamentos -------------------------------------------------------------

create table loading (
    id              uuid primary key,
    purchase_id     uuid        not null unique references purchase (id),
    status          varchar(20) not null check (status in
        ('PENDING', 'RETRY_SCHEDULED', 'COMPLETED', 'FAILED')),
    attempts        integer     not null default 0 check (attempts >= 0),
    next_attempt_at timestamptz,
    last_error      varchar(500),
    created_at      timestamptz not null,
    updated_at      timestamptz not null,
    completed_at    timestamptz
);

create index loading_retry_due_idx on loading (next_attempt_at) where status = 'RETRY_SCHEDULED';
create index loading_status_idx on loading (status, updated_at);

create table loaded_product (
    id              uuid primary key,
    card_id         uuid        not null references card (id),
    product_id      uuid        not null references product (id),
    purchase_id     uuid        not null unique references purchase (id),
    valid_from      timestamptz not null,
    valid_until     timestamptz,
    trips_remaining integer check (trips_remaining >= 0),
    loaded_at       timestamptz not null
);

create index loaded_product_card_idx on loaded_product (card_id);

-- Eventos -------------------------------------------------------------------

create table outbox_event (
    id               bigserial primary key,
    event_id         uuid        not null unique,
    event_type       varchar(60) not null,
    aggregate_id     uuid        not null,
    payload          jsonb       not null,
    created_at       timestamptz not null,
    published_at     timestamptz,
    publish_attempts integer     not null default 0,
    last_error       varchar(500)
);

create index outbox_unpublished_idx on outbox_event (id) where published_at is null;

create table processed_event (
    consumer     varchar(60) not null,
    event_id     uuid        not null,
    processed_at timestamptz not null,
    primary key (consumer, event_id)
);

-- Auditoria -----------------------------------------------------------------

create table audit_entry (
    id             bigserial primary key,
    actor          varchar(100) not null,
    action         varchar(60)  not null,
    reference_type varchar(40)  not null,
    reference_id   uuid         not null,
    reason         varchar(500),
    occurred_at    timestamptz  not null
);

create index audit_reference_idx on audit_entry (reference_type, reference_id);
