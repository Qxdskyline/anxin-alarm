package cn.local.oneshotalarm;

import android.app.PendingIntent;

/**
 * 兜底通道回归：主入口（系统直接启动前台服务）不可用时，T+60s 的同 token 广播必须能补上，
 * 而主入口已经消费过时必须被丢弃，不能重复播放。
 */
public final class BackupTests {
    private static int count;

    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        count++;
        System.out.println("PASS " + label);
    }

    private static PendingIntent backup(AlarmTests.C c, boolean retry) {
        String want = retry ? "/retry/backup" : "/regular/backup";
        for (PendingIntent p : c.am.jobs.values())
            if (p.intent.data != null && p.intent.data.toString().endsWith(want)) return p;
        return null;
    }

    public static void main(String[] args) throws Exception {
        AlarmTests.C c = new AlarmTests.C();
        Alarm a = DeliveryTests.saved(c);
        PendingIntent primary = AlarmTests.primary(c), backup = backup(c, false);
        check(
                primary != null
                        && primary.foregroundService
                        && primary.intent.target == PlaybackService.class,
                "primary entry remains a directly started foreground service");
        check(
                backup != null
                        && backup.intent.target == AlarmReceiver.class
                        && !backup.foregroundService,
                "backup uses an independent broadcast path");
        check(
                c.am.times.get(backup.key) == a.schedule.nextAt + AlarmScheduler.BACKUP_DELAY_MS,
                "backup waits one minute past the alarm time");
        check(
                a.schedule.token.equals(backup.intent.getStringExtra("token")),
                "backup reuses the occurrence token so it cannot play twice");
        check(
                c.am.clockJobs.contains(primary.key) && !c.am.clockJobs.contains(backup.key),
                "backup never adds a second alarm-clock icon");
        check(
                AlarmTests.primaryJobs(c) == 1 && AlarmTests.backupJobs(c) == 1,
                "one primary and one backup per enabled alarm");

        long at = a.schedule.nextAt;
        String token = a.schedule.token;
        Alarm viaBackup = AlarmDelivery.consume(c, backup.intent, at + AlarmScheduler.BACKUP_DELAY_MS);
        check(
                viaBackup != null && viaBackup.execution.isPending(),
                "backup delivers when the primary never woke the process");
        check(
                !token.equals(AlarmRepository.get(c, a.id).schedule.token),
                "delivered backup rotates the token like a normal occurrence");
        check(
                AlarmDelivery.consume(c, backup.intent, at + AlarmScheduler.BACKUP_DELAY_MS) == null,
                "the same backup cannot start a second round");
        check(AlarmTrace.read(c).contains("兜底广播"), "trace names the backup channel");

        c = new AlarmTests.C();
        a = DeliveryTests.saved(c);
        at = a.schedule.nextAt;
        PendingIntent stale = backup(c, false);
        check(
                AlarmDelivery.consume(c, AlarmTests.primary(c).intent, at) != null,
                "primary consumes the occurrence first");
        check(
                AlarmDelivery.consume(c, stale.intent, at + AlarmScheduler.BACKUP_DELAY_MS) == null,
                "stale backup is dropped after the primary already played");
        check(AlarmTests.backupJobs(c) == 1, "a fresh backup is armed for the next occurrence");

        c = new AlarmTests.C();
        a = DeliveryTests.saved(c);
        a.plan.repeats = 1;
        AlarmController.save(c, a);
        a = AlarmRepository.get(c, a.id);
        Alarm due = AlarmDelivery.consume(c, AlarmTests.primary(c).intent, a.schedule.nextAt);
        Alarm started =
                AlarmController.started(c, due.id, due.execution.session(), System.currentTimeMillis());
        PendingIntent snooze = backup(c, true);
        check(
                snooze != null
                        && c.am.times.get(snooze.key)
                                == started.execution.retryAt() + AlarmScheduler.BACKUP_DELAY_MS,
                "snooze also gets a backup one minute past the retry time");
        check(
                AlarmDelivery.consume(
                                c,
                                snooze.intent,
                                started.execution.retryAt() + AlarmScheduler.BACKUP_DELAY_MS)
                        != null,
                "missed snooze is recovered by its backup");

        c = new AlarmTests.C();
        a = DeliveryTests.saved(c);
        AlarmController.delete(c, a.id);
        check(c.am.jobs.isEmpty(), "deletion cancels both channels together");

        System.out.println("TOTAL " + count + " backup delivery checks passed");
    }
}
