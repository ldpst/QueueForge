package com.ldpst.queueforge.account.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ClientProfileRequest(@NotBlank @Size(max = 255) String displayName,
                                   @NotBlank @Size(max = 16) String language,
                                   @NotBlank @Size(max = 64) String timezone) { }
