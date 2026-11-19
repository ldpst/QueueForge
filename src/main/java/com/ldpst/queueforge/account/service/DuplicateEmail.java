package com.ldpst.queueforge.account.service;

public class DuplicateEmail extends RuntimeException {
    public DuplicateEmail(Throwable cause) {
        super("Email is already registered", cause);
    }
}
