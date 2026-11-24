package com.ldpst.queueforge.system.model;

import jakarta.validation.constraints.NotBlank;

public record StatusRequest(@NotBlank String status) { }
