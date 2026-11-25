package com.ldpst.queueforge.account.model;

public final class ProfileFieldError extends IllegalArgumentException {
    private final String field;

    public ProfileFieldError(String field, String message) {
        super(message);
        this.field = field;
    }

    public String field() {
        return field;
    }
}
