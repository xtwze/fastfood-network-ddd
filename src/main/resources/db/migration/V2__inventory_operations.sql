alter table inventory_batch add column blocked boolean not null default false;

create index inventory_batch_fefo on inventory_batch (product_code, expires_on, id);

create table inventory_stock (
    product_code text primary key,
    threshold numeric(12,3) not null check (threshold > 0),
    version bigint not null default 0,
    critical boolean not null default false
);

insert into inventory_stock(product_code, threshold) values
    ('BEEF', 5), ('POTATO', 5), ('TOMATO', 5);

create table inventory_critical_event (
    id bigint generated always as identity primary key,
    product_code text not null references inventory_stock(product_code),
    usable_quantity numeric not null,
    threshold numeric(12,3) not null,
    recorded_at timestamptz not null default current_timestamp
);

create table inventory_count (
    id bigint generated always as identity primary key,
    product_code text not null references inventory_stock(product_code),
    stock_version bigint not null,
    counted_at timestamptz not null default current_timestamp,
    applied_at timestamptz
);

create table inventory_count_line (
    count_id bigint not null references inventory_count(id),
    batch_id bigint not null references inventory_batch(id),
    expected numeric(12,3) not null check (expected >= 0),
    actual numeric(12,3) not null check (actual >= 0),
    primary key(count_id, batch_id)
);
