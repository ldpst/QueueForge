package com.ldpst.queueforge.account.controller;

import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ldpst.queueforge.account.model.AccountSession;
import com.ldpst.queueforge.account.model.AccountView;
import com.ldpst.queueforge.account.model.ClientProfileRequest;
import com.ldpst.queueforge.account.model.ClientProfileView;
import com.ldpst.queueforge.account.model.EmailRequest;
import com.ldpst.queueforge.account.model.LoginRequest;
import com.ldpst.queueforge.account.model.ProfileFieldError;
import com.ldpst.queueforge.account.model.RegisterRequest;
import com.ldpst.queueforge.account.model.ResetPasswordRequest;
import com.ldpst.queueforge.account.model.TokenRequest;
import com.ldpst.queueforge.account.service.AccountService;
import com.ldpst.queueforge.account.service.DuplicateEmail;
import com.ldpst.queueforge.account.service.InvalidToken;
import com.ldpst.queueforge.account.service.LoginFailure;

@RestController
@RequestMapping("/api/v1/auth")
public class AccountController {
    private final AccountService accounts;
    private final SecurityContextRepository contexts;

    public AccountController(AccountService accounts, SecurityContextRepository contexts) {
        this.accounts = accounts;
        this.contexts = contexts;
    }

    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
    }

    @PostMapping("/register")
    public ResponseEntity<AccountView> register(@Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(accounts.register(request));
    }

    @PostMapping("/login")
    public AccountView login(@Valid @RequestBody LoginRequest request,
                             HttpServletRequest servletRequest, HttpServletResponse servletResponse) {
        var result = accounts.login(request);
        servletRequest.getSession(true);
        servletRequest.changeSessionId();
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
                result.session(), null,
                result.account().roles().stream()
                        .map(role -> new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role))
                        .toList());
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, servletRequest, servletResponse);
        return result.account();
    }

    @GetMapping("/me")
    public AccountView me(Authentication authentication) {
        return accounts.get(((AccountSession) authentication.getPrincipal()).id());
    }

    @GetMapping("/profile")
    public ClientProfileView profile(Authentication authentication) {
        return accounts.profile(((AccountSession) authentication.getPrincipal()).id());
    }

    @PutMapping("/profile")
    public ClientProfileView updateProfile(@Valid @RequestBody ClientProfileRequest request,
                                           Authentication authentication) {
        return accounts.updateProfile(((AccountSession) authentication.getPrincipal()).id(), request);
    }

    @PostMapping("/email/confirmation/request")
    public ResponseEntity<Void> requestConfirmation(Authentication authentication) {
        accounts.requestConfirmation(((AccountSession) authentication.getPrincipal()).id());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/email/confirm")
    public ResponseEntity<Void> confirmEmail(@Valid @RequestBody TokenRequest request) {
        accounts.confirmEmail(request.email(), request.token());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password/forgot")
    public ResponseEntity<Void> forgotPassword(@Valid @RequestBody EmailRequest request) {
        accounts.requestPasswordReset(request.email());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/password/reset")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        accounts.resetPassword(request);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(LoginFailure.class)
    public ProblemDetail loginFailure(LoginFailure error) {
        return ProblemDetail.forStatusAndDetail(error.rateLimited() ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.UNAUTHORIZED,
                error.getMessage());
    }

    @ExceptionHandler(DuplicateEmail.class)
    public ProblemDetail duplicateEmail() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Email is already registered");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail invalidInput(IllegalArgumentException error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, error.getMessage());
    }

    @ExceptionHandler(ProfileFieldError.class)
    public ProblemDetail invalidProfileField(ProfileFieldError error) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid profile field");
        problem.setProperty("fieldErrors", Map.of(error.field(), error.getMessage()));
        return problem;
    }

    @ExceptionHandler(InvalidToken.class)
    public ProblemDetail invalidToken(InvalidToken error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, error.getMessage());
    }
}
