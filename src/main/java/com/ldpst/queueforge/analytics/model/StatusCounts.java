package com.ldpst.queueforge.analytics.model;

public record StatusCounts(long total, long waiting, long called, long inService,
                           long completed, long skipped, long cancelled, long expired) {
}
