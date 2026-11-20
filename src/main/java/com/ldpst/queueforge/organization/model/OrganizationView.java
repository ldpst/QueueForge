package com.ldpst.queueforge.organization.model;

import java.util.UUID;

public record OrganizationView(UUID id, String name, String description,
                               String status, boolean ready) { }
