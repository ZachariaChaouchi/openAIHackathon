create schema hungry_terps;
revoke all on schema hungry_terps from public, anon, authenticated;

create table hungry_terps.state (
    singleton boolean primary key default true check (singleton),
    version bigint not null check (version >= 0)
);
insert into hungry_terps.state (version) values (0);

-- Paths preserve the Java app's existing on-disk format. A null body records a deletion.
create table hungry_terps.files (
    path text primary key,
    body bytea,
    version bigint not null check (version > 0)
);
create index hungry_terps_file_version on hungry_terps.files (version);

alter table hungry_terps.state enable row level security;
alter table hungry_terps.files enable row level security;
revoke all on all tables in schema hungry_terps from public, anon, authenticated;

create role hungry_terps_app login;
grant usage on schema hungry_terps to hungry_terps_app;
grant select, update on hungry_terps.state to hungry_terps_app;
grant select, insert, update on hungry_terps.files to hungry_terps_app;
create policy app_state on hungry_terps.state for all to hungry_terps_app
    using (true) with check (true);
create policy app_files on hungry_terps.files for all to hungry_terps_app
    using (true) with check (true);
