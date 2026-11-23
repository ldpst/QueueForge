package com.ldpst.queueforge.notification.model;

import java.util.List;
import java.util.UUID;

public record PreferenceView(String channel, UUID organizationId, boolean enabled,
                             List<String> events, String source, boolean ready) { }
