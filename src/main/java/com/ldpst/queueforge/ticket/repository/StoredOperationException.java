package com.ldpst.queueforge.ticket.repository;

public class StoredOperationException extends RuntimeException {
    public enum Kind { NOT_FOUND, EMPTY_QUEUE, FORBIDDEN, CONFLICT, INVALID }

    private final Kind kind;

    public StoredOperationException(Kind kind, String operation, Throwable cause) {
        super(operation + " failed: " + kind, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
