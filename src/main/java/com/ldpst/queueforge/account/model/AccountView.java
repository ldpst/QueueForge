package com.ldpst.queueforge.account.model;

import java.util.List;
import java.util.UUID;

public record AccountView(UUID id, String email, String displayName, List<String> roles,
                          boolean emailVerified) { }
