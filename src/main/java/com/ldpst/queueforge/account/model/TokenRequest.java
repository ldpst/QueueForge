package com.ldpst.queueforge.account.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;

public record TokenRequest(@NotBlank @Email @Size(max = 320) String email,
                           @NotBlank @Pattern(regexp = "[0-9]{6}") String token) { }
