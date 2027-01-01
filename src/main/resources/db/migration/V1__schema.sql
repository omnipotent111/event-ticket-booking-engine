create table events (
 id uuid primary key, name text not null, starts_at timestamptz not null
);
create table seats (
 id uuid primary key, event_id uuid not null references events,
 label text not null, price numeric(12,2) not null check(price > 0),
 unique(event_id,label)
);
create table bookings (
 id uuid primary key, event_id uuid not null references events, user_id uuid not null,
 amount numeric(14,2) not null, expires_at timestamptz not null,
 status varchar(16) not null check(status in ('HELD','CONFIRMED','EXPIRED'))
);
create index expiry on bookings(expires_at,id) where status='HELD';
create table booking_seats (
 id uuid primary key, booking_id uuid not null references bookings,
 seat_id uuid not null references seats,
 status varchar(16) not null check(status in ('HELD','CONFIRMED','EXPIRED')),
 unique(booking_id,seat_id)
);
create unique index active_seat on booking_seats(seat_id)
 where status in ('HELD','CONFIRMED');
create table payment_transactions (
 id uuid primary key, booking_id uuid unique not null references bookings,
 amount numeric(14,2) not null, paid_at timestamptz not null
);
create table payment_keys (
 request_key varchar(128) primary key, booking_id uuid not null references bookings
);
