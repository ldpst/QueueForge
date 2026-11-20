package com.ldpst.queueforge.account.service;

public class InvalidToken extends RuntimeException {
    public InvalidToken() {
        super("Invalid or expired token");
    }
}
