package com.xiaomo.k40volume;
import org.junit.Test;
import java.util.Calendar;
import java.util.TimeZone;
import static org.junit.Assert.*;

public final class ScheduleMathTest {
    private final TimeZone zone = TimeZone.getTimeZone("Asia/Shanghai");
    private long local(int month, int day, int hour, int minute) {
        Calendar c = Calendar.getInstance(zone);
        c.clear();
        c.set(2026, month, day, hour, minute, 0);
        return c.getTimeInMillis();
    }
    @Test public void beforeNightSlot() {
        assertEquals(local(Calendar.NOVEMBER,30,4,1),
                ScheduleMath.nextTime(local(Calendar.NOVEMBER,30,3,50),
                        4,1,zone));
    }
    @Test public void beforeMorningSlot() {
        assertEquals(local(Calendar.NOVEMBER,30,7,0),
                ScheduleMath.nextTime(local(Calendar.NOVEMBER,30,6,59),
                        7,0,zone));
    }
    @Test public void missedSlotMeansNextDayNotLateOverwrite() {
        assertEquals(local(Calendar.DECEMBER,1,4,1),
                ScheduleMath.nextTime(local(Calendar.NOVEMBER,30,4,2),
                        4,1,zone));
    }
    @Test public void exactlyAtSlotDoesNotRepeat() {
        assertEquals(local(Calendar.DECEMBER,1,7,0),
                ScheduleMath.nextTime(local(Calendar.NOVEMBER,30,7,0),
                        7,0,zone));
    }
    @Test public void dailyDateStamp() {
        assertEquals("20261130",ScheduleMath.dayStamp(
                local(Calendar.NOVEMBER,30,3,4),zone));
    }
}
