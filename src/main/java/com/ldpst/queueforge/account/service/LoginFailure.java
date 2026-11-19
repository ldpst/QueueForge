package com.ldpst.queueforge.account.service;

public class LoginFailure extends RuntimeException {
    private final boolean rateLimited;

    public LoginFailure(boolean rateLimited) {
        super(rateLimited ? "Too many login attempts" : "Invalid credentials");
        this.rateLimited = rateLimited;
    }

    public boolean rateLimited() {
        return rateLimited;
    }
}
