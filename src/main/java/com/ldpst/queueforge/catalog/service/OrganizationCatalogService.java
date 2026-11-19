package com.ldpst.queueforge.catalog.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ldpst.queueforge.catalog.model.OrganizationPage;
import com.ldpst.queueforge.catalog.repository.OrganizationCatalogRepository;

@Service
public class OrganizationCatalogService {
    private final OrganizationCatalogRepository repository;

    public OrganizationCatalogService(OrganizationCatalogRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public OrganizationPage list(String query, int page, int size) {
        String search = query == null ? "" : query.trim();
        if (search.length() > 100 || page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid catalog query, page or size");
        }
        return new OrganizationPage(repository.findActive(search, size, page * size),
                page, size, repository.countActive(search));
    }
}
