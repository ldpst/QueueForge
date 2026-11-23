-- Keep the stage-2 function and signature; busy time starts when service actually begins.
create or replace function window_load(p_branch_id uuid, p_from timestamptz, p_to timestamptz)
returns table(operator_window_id uuid, open_seconds numeric, busy_seconds numeric, utilization numeric)
language sql stable as $$
    with report as (
        select least(p_to, now()) as until
    ), windows as (
        select id from operator_windows where branch_id = p_branch_id
    ), open_intervals as (
        select i.operator_window_id,
               greatest(i.started_at, p_from) as starts_at,
               least(coalesce(i.ended_at, r.until), r.until) as ends_at,
               r.until as report_end
        from window_status_intervals i join windows w on w.id = i.operator_window_id
        cross join report r
        where i.status = 'OPEN' and i.started_at < r.until
          and coalesce(i.ended_at, r.until) > p_from
    ), open_time as (
        select w.id, coalesce(sum(extract(epoch from (i.ends_at-i.starts_at))), 0) as seconds
        from windows w left join open_intervals i on i.operator_window_id = w.id
        group by w.id
    ), busy_time as (
        select i.operator_window_id,
               sum(extract(epoch from (
                   least(coalesce(t.completed_at, i.report_end), i.ends_at)
                   - greatest(t.service_started_at, i.starts_at)
               ))) as seconds
        from open_intervals i join tickets t on t.operator_window_id = i.operator_window_id
        where t.service_started_at is not null and t.service_started_at < i.ends_at
          and coalesce(t.completed_at, i.report_end) > i.starts_at
        group by i.operator_window_id
    )
    select o.id, round(o.seconds, 2), round(coalesce(b.seconds, 0), 2),
           case when o.seconds > 0 then round(coalesce(b.seconds, 0) / o.seconds, 4) end
    from open_time o left join busy_time b on b.operator_window_id = o.id
$$;
