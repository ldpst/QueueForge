package com.ldpst.queueforge.catalog.repository;

import java.util.List;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.ldpst.queueforge.catalog.model.OrganizationSummary;

@Repository
public class OrganizationCatalogRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public OrganizationCatalogRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long countActive(String search) {
        var params = new MapSqlParameterSource("search", search);
        Long count = jdbc.queryForObject("""
                select count(*) from organizations
                where status = 'ACTIVE' and position(lower(:search) in lower(name)) > 0
                """, params, Long.class);
        return count == null ? 0 : count;
    }

    public List<OrganizationSummary> findActive(String search, int limit, int offset) {
        var params = new MapSqlParameterSource("search", search)
                .addValue("limit", limit).addValue("offset", offset);
        return jdbc.query("""
                select id, name, description from organizations
                where status = 'ACTIVE' and position(lower(:search) in lower(name)) > 0
                order by lower(name), id
                limit :limit offset :offset
                """, params, (rs, row) -> new OrganizationSummary(
                rs.getObject("id", java.util.UUID.class), rs.getString("name"), rs.getString("description")));
    }
}
