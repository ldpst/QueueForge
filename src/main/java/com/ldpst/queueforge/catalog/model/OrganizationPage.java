package com.ldpst.queueforge.catalog.model;

import java.util.List;

public record OrganizationPage(List<OrganizationSummary> items, int page, int size, long total) { }
