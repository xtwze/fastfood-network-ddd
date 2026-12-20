create table menu_item (
    id bigint generated always as identity primary key,
    name text not null,
    price numeric(12,2) not null check (price >= 0)
);

insert into menu_item(name, price) values
    ('Чизбургер', 249.00), ('Картофель фри', 109.00), ('Морс', 119.00);

create table customer_order (
    id bigint generated always as identity primary key,
    status text not null,
    issued_at timestamptz
);

create table customer_order_line (
    id bigint generated always as identity primary key,
    order_id bigint not null references customer_order(id),
    menu_item_id bigint not null references menu_item(id),
    quantity integer not null check (quantity between 1 and 99),
    frozen_name text,
    frozen_price numeric(12,2),
    ready boolean not null default false,
    unique(order_id, menu_item_id)
);

create table completed_order_outbox (
    order_id bigint primary key references customer_order(id),
    issued_at timestamptz not null,
    total numeric(20,2) not null check (total >= 0),
    exported_at timestamptz
);

create index completed_order_pending on completed_order_outbox(order_id) where exported_at is null;
