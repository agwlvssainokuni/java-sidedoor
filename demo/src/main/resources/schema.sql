create table customer (
    id      varchar(20)  primary key,
    name    varchar(100) not null,
    address varchar(200) not null,
    email   varchar(100) not null
);

create table stock (
    product_code varchar(20)    primary key,
    name         varchar(100)   not null,
    unit_price   decimal(12, 2) not null,
    quantity     int            not null check (quantity >= 0)
);

create table orders (
    order_no     varchar(40)    primary key,
    customer_id  varchar(20)    not null,
    product_code varchar(20)    not null,
    quantity     int            not null,
    amount       decimal(12, 2) not null,
    status       varchar(20)    not null,
    payment_no   varchar(60)    not null,
    tracking_no  varchar(60),
    ordered_at   timestamp      not null
);

create table staff (
    id   varchar(20)  primary key,
    name varchar(100) not null
);

create table review (
    customer_id  varchar(20) not null,
    product_code varchar(20) not null,
    rating       int         not null,
    posted_at    timestamp   not null,
    primary key (customer_id, product_code)
);
