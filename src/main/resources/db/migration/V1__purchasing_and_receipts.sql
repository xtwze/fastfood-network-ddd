create table purchase (
    id bigint generated always as identity primary key,
    supplier text not null,
    status text not null
);

create table purchase_line (
    id bigint generated always as identity primary key,
    purchase_id bigint not null references purchase(id),
    product_code text not null,
    quantity numeric(12,3) not null check (quantity > 0),
    expires_on date
);

create table inventory_batch (
    id bigint generated always as identity primary key,
    source_line_id bigint not null unique,
    product_code text not null,
    quantity numeric(12,3) not null check (quantity >= 0),
    expires_on date not null
);

create table inventory_movement (
    id bigint generated always as identity primary key,
    batch_id bigint not null references inventory_batch(id),
    kind text not null,
    quantity numeric(12,3) not null check (quantity <> 0),
    recorded_at timestamptz not null default current_timestamp
);
