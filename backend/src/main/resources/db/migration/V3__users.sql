-- Dashboard users. Passwords are BCrypt hashes; there is no default account.
create table app_user (
    id             bigserial primary key,
    username       text not null unique,
    display_name   text not null,
    password_hash  text not null,
    roles          jsonb not null,
    enabled        boolean not null default true,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    last_login_at  timestamptz,
    constraint app_user_username_chk check (username ~ '^[a-z0-9._-]{3,40}$')
);
