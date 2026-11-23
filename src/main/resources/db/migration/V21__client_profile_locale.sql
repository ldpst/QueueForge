alter table client_profiles
    add column preferred_language varchar(16) not null default 'ru',
    add column timezone varchar(64) not null default 'Europe/Moscow';
