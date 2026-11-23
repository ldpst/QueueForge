package com.ldpst.queueforge.notification.model;

import java.util.List;
import java.util.UUID;

public record PreferenceRequest(UUID organizationId, Boolean enabled, List<String> events) { }
