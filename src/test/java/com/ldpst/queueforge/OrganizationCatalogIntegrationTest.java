package com.ldpst.queueforge;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class OrganizationCatalogIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @Test
    void publicCatalogReturnsOnlyActiveOrganizationsInStablePages() throws Exception {
        String prefix = "Catalog " + UUID.randomUUID().toString().substring(0, 8);
        insert(prefix + " Alpha", "ACTIVE");
        insert(prefix + " Beta", "ACTIVE");
        insert(prefix + " Hidden", "DISABLED");

        mvc.perform(get("/api/v1/organizations").param("q", prefix).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].name").value(prefix + " Alpha"))
                .andExpect(jsonPath("$.items[0].id").isNotEmpty())
                .andExpect(jsonPath("$.items[0].status").doesNotExist());

        mvc.perform(get("/api/v1/organizations").param("q", prefix.toLowerCase()).param("page", "1").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].name").value(prefix + " Beta"));

        mvc.perform(get("/api/v1/organizations").param("q", prefix).param("page", "2").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void searchTreatsWildcardsAsTextAndRejectsBadBounds() throws Exception {
        String marker = UUID.randomUUID().toString().substring(0, 8);
        insert("Catalog %_ " + marker, "ACTIVE");
        insert("Catalog other " + marker, "ACTIVE");

        mvc.perform(get("/api/v1/organizations").param("q", "%_ " + marker))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].name").value("Catalog %_ " + marker));

        mvc.perform(get("/api/v1/organizations").param("page", "-1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/organizations").param("size", "101"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/organizations").param("page", "2147483647").param("size", "100"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/organizations").param("q", "a".repeat(101)))
                .andExpect(status().isBadRequest());
    }

    private void insert(String name, String state) {
        jdbc.update("insert into organizations(id,name,description,status,created_at,updated_at) values (?,?,? ,?,now(),now())",
                UUID.randomUUID(), name, "Catalog entry", state);
    }
}
