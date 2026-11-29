package com.xiaomo.k40volume;

/** Converts a percentage into the closest non-silent Android stream step. */
public final class VolumeMath {
    private VolumeMath() {}

    public static int thirtyPercent(int min, int max) {
        if (min < 0 || max < min) throw new IllegalArgumentException("invalid range");
        if (max == min) return min;
        int value = min + ((max - min) * 30 + 50) / 100;
        if (value == 0 && max >= 1) value = 1;
        return Math.max(min, Math.min(max, value));
    }
}
