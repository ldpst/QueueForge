package com.ldpst.queueforge.common;

public record PageBounds(int page, int size, int offset) {
    public static PageBounds of(int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid page or size");
        }
        return new PageBounds(page, size, page * size);
    }
}
