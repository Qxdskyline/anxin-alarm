package android.app;

import java.util.*;

public class AlarmManager {
    public static final int RTC_WAKEUP = 0;

    public Map<String, PendingIntent> jobs = new HashMap<>();
    public Map<String, Long> times = new HashMap<>();
    /** 通过 setAlarmClock 登记的任务；兜底通道不应出现在这里。 */
    public Set<String> clockJobs = new HashSet<>();
    public boolean allowed = true, fail = false;

    public boolean canScheduleExactAlarms() {
        return allowed;
    }

    public void setAlarmClock(AlarmClockInfo i, PendingIntent p) {
        if (fail) throw new SecurityException("blocked");
        jobs.put(p.key, p);
        times.put(p.key, i.at);
        clockJobs.add(p.key);
    }

    public void setExactAndAllowWhileIdle(int type, long at, PendingIntent p) {
        if (fail) throw new SecurityException("blocked");
        jobs.put(p.key, p);
        times.put(p.key, at);
    }

    public void cancel(PendingIntent p) {
        jobs.remove(p.key);
        times.remove(p.key);
        clockJobs.remove(p.key);
    }

    public static class AlarmClockInfo {
        long at;

        public AlarmClockInfo(long a, PendingIntent p) {
            at = a;
        }
    }
}
