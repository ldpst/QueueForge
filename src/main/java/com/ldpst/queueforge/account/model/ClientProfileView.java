package com.ldpst.queueforge.account.model;

public record ClientProfileView(String displayName, String email, boolean emailVerified,
                                String language, String timezone) { }
