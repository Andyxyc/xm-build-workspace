package com.xiaomo.k40volume;
import org.junit.Test;
import static org.junit.Assert.*;

public final class VolumeMathTest {
    @Test public void ringSevenSteps() {
        assertEquals(2, VolumeMath.thirtyPercent(0, 7));
    }
    @Test public void musicFifteenSteps() {
        assertEquals(5, VolumeMath.thirtyPercent(0, 15));
    }
    @Test public void smallRangesNeverMute() {
        assertEquals(1, VolumeMath.thirtyPercent(0, 3));
        assertEquals(0, VolumeMath.thirtyPercent(0, 0));
    }
    @Test public void rangesWithMinimum() {
        assertEquals(4, VolumeMath.thirtyPercent(1, 10));
    }
    @Test(expected = IllegalArgumentException.class)
    public void impossibleRangeIsRejected() {
        VolumeMath.thirtyPercent(8, 2);
    }
}
