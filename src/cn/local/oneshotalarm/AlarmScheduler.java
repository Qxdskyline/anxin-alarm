package cn.local.oneshotalarm;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Build;

/** Android 系统调度适配器；不保存或改变业务状态。 */
final class AlarmScheduler {
    /**
     * 主入口把系统闹钟直接指向前台服务，系统拒绝启动该服务时不会回调到应用内，
     * 因此同一 token 再挂一条 T+60s 的广播兜底：主入口没跑起来时由广播补上，
     * 主入口已经消费过则 token 已轮换，广播会被当作重复回调丢弃，不会重复播放。
     */
    static final long BACKUP_DELAY_MS = 60000L;

    private static AlarmManager manager(Context context) {
        return context.getSystemService(AlarmManager.class);
    }

    static boolean allowed(Context context) {
        return Build.VERSION.SDK_INT < 31 || manager(context).canScheduleExactAlarms();
    }

    static void cancelLegacy(Context context) {
        manager(context)
                .cancel(
                        PendingIntent.getBroadcast(
                                context,
                                1,
                                new Intent(context, AlarmReceiver.class),
                                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
    }

    static PendingIntent operation(Context context, int id, boolean retry, String token) {
        Intent intent =
                new Intent(context, PlaybackService.class).setAction(AlarmDelivery.ACTION)
                        .setData(
                                Uri.parse(
                                        "recordingalarm://alarm/"
                                                + id
                                                + "/"
                                                + (retry ? "retry" : "regular")))
                        .putExtra("id", id)
                        .putExtra("retry", retry)
                        .putExtra("token", token);
        return PendingIntent.getForegroundService(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 兜底通道：普通精确闹钟 + 显式广播，和主入口是两条独立的投递路径。 */
    private static Intent backupIntent(Context context, int id, boolean retry, String token) {
        return new Intent(context, AlarmReceiver.class)
                .setData(
                        Uri.parse(
                                "recordingalarm://alarm/"
                                        + id
                                        + "/"
                                        + (retry ? "retry" : "regular")
                                        + "/backup"))
                .putExtra("id", id)
                .putExtra("retry", retry)
                .putExtra("token", token)
                .putExtra("backup", true);
    }

    private static PendingIntent backupOperation(Context context, int id, boolean retry, String token) {
        return PendingIntent.getBroadcast(
                context,
                2,
                backupIntent(context, id, retry, token),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /**
     * 兜底登记失败不影响主入口，只记录；主入口成功时用户本来也不会用到兜底。
     * 用 setExactAndAllowWhileIdle 而不是 setAlarmClock，避免在状态栏多出一个闹钟图标。
     */
    private static void armBackup(Context context, Alarm alarm, boolean retry, long at) {
        String token = retry ? alarm.execution.retryToken() : alarm.schedule.token;
        if (token == null || token.isEmpty()) return;
        try {
            manager(context)
                    .setExactAndAllowWhileIdle(
                            AlarmManager.RTC_WAKEUP,
                            at + BACKUP_DELAY_MS,
                            backupOperation(context, alarm.id, retry, token));
        } catch (RuntimeException error) {
            AlarmTrace.record(context, "兜底闹钟登记失败 #" + alarm.id + " " + error.getClass().getSimpleName());
        }
    }

    static void register(Context context, Alarm alarm, boolean retry) {
        long at = retry ? alarm.execution.retryAt() : alarm.schedule.nextAt;
        if (at <= 0) return;
        cancelBroadcast(context, alarm.id, retry);
        PendingIntent show =
                PendingIntent.getActivity(
                        context,
                        alarm.id,
                        new Intent(context, MainActivity.class),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
        manager(context)
                .setAlarmClock(
                        new AlarmManager.AlarmClockInfo(at, show),
                        operation(
                                context,
                                alarm.id,
                                retry,
                                retry ? alarm.execution.retryToken() : alarm.schedule.token));
            AlarmTrace.record(context, "系统已接受" + (retry ? "重播" : alarm.test ? "试响" : "正式闹钟")
                    + " #" + alarm.id + " " + AlarmTrace.time(at) + " " + alarm.plan.mode + " 入口=前台服务");
            armBackup(context, alarm, retry, at);
        } catch (RuntimeException error) {
            AlarmTrace.record(context, "注册失败 #" + alarm.id + " " + error.getClass().getSimpleName());
            throw error;
        }
    }

    static void cancel(Context context, int id, boolean retry) {
        manager(context).cancel(operation(context, id, retry, ""));
        cancelBroadcast(context, id, retry);
        cancelBackup(context, id, retry);
    }

    private static void cancelBackup(Context context, int id, boolean retry) {
        PendingIntent pending =
                PendingIntent.getBroadcast(
                        context,
                        2,
                        backupIntent(context, id, retry, ""),
                        PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (pending != null) manager(context).cancel(pending);
    }

    private static void cancelBroadcast(Context context, int id, boolean retry) {
        Intent old = new Intent(context, AlarmReceiver.class).setData(Uri.parse(
                "recordingalarm://alarm/" + id + "/" + (retry ? "retry" : "regular")));
        PendingIntent pending = PendingIntent.getBroadcast(context, 0, old,
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (pending != null) manager(context).cancel(pending);
    }
}
