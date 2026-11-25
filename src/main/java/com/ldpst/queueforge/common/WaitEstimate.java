package com.ldpst.queueforge.common;

public record WaitEstimate(Long minutes, String unavailableReason) {
    public static WaitEstimate forPosition(long position, long openWindows, long freeWindows,
                                           Integer durationMinutes) {
        if (openWindows == 0) return new WaitEstimate(null, "NO_OPEN_WINDOW");
        if (durationMinutes == null) return new WaitEstimate(null, "NO_DURATION_DATA");
        long remaining = Math.max(0, position - freeWindows);
        long minutes = (remaining * durationMinutes + openWindows - 1) / openWindows;
        return new WaitEstimate(minutes, null);
    }
}
