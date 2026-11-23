package com.ldpst.queueforge.analytics.model;

import java.time.LocalDate;
import java.util.UUID;

public record LocalCount(UUID branchId, String branchTimezone, LocalDate date, Integer hour, long count) { }
