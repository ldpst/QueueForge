package com.ldpst.queueforge.account.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ResetPasswordRequest(@NotBlank @Size(max = 256) String token,
                                   @NotBlank @Size(min = 12, max = 72) String password) { }
