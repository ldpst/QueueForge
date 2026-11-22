package com.ldpst.queueforge.catalog.model;

import java.util.UUID;

public record ServiceSummary(UUID id, String code, String name, String description,
                             Integer avgServiceTimeMinutes) {
}
