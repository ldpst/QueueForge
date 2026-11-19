package com.ldpst.queueforge.account.security;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.ldpst.queueforge.account.model.AccountSession;
import com.ldpst.queueforge.account.service.AccountService;

public class AccountSessionFilter extends OncePerRequestFilter {
    private final AccountService accounts;

    public AccountSessionFilter(AccountService accounts) {
        this.accounts = accounts;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AccountSession session
                && !accounts.active(session)) {
            var httpSession = request.getSession(false);
            if (httpSession != null) httpSession.invalidate();
            SecurityContextHolder.clearContext();
        }
        chain.doFilter(request, response);
    }
}
