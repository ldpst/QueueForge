package com.ldpst.queueforge.organization.model;

import java.util.UUID;

public record QueueServiceView(UUID id, String code, String name, String description,
                               Integer avgServiceTimeMinutes, boolean active) {
}
