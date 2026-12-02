package cn.local.oneshotalarm;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/**
 * 独立于 AlarmManager 的周期自检。
 *
 * <p>厂商清理后台时可能连带丢掉应用已登记的闹钟，而 AlarmManager 自己不会发现这件事：
 * 开机广播、改时间广播都没触发，用户又恰好没有打开应用。这里用另一条系统调度通道
 * （JobScheduler，可在重启后保留）定期核对并重装全部计划，同时把可靠模式服务拉回来。
 *
 * <p>只做重装和记录，不播放任何声音，也不改动业务状态。
 */
public final class AlarmCheckJob extends JobService {
    static final int JOB_ID = 0x0A1A;
    static final long INTERVAL_MS = 6L * 60L * 60L * 1000L;

    static void schedule(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        try {
            // 重复 schedule 同一个 id 会重置周期，让自检永远等不到下一次；已登记就什么都不做。
            if (scheduler.getPendingJob(JOB_ID) != null) return;
            JobInfo info =
                    new JobInfo.Builder(JOB_ID, new ComponentName(context, AlarmCheckJob.class))
                            .setPersisted(true)
                            .setPeriodic(INTERVAL_MS)
                            .build();
            scheduler.schedule(info);
        } catch (RuntimeException error) {
            AlarmTrace.record(context, "自检任务登记失败 " + error.getClass().getSimpleName());
        }
    }

    static void cancel(Context context) {
        try {
            context.getSystemService(JobScheduler.class).cancel(JOB_ID);
        } catch (RuntimeException error) {
            AlarmTrace.record(context, "自检任务取消失败 " + error.getClass().getSimpleName());
        }
    }
    @Override
    public boolean onStartJob(JobParameters parameters) {
        try {
            AlarmTrace.record(this, "周期自检开始");
            AlarmController.refresh(this, System.currentTimeMillis(), true);
            // 后台任务里启动前台服务可能被系统拒绝；sync 自己会捕获并记录，不影响重装闹钟。
            AlarmReliability.sync(this);
        } catch (RuntimeException error) {
            AlarmTrace.record(this, "周期自检失败 " + error.getClass().getSimpleName());
        }
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters parameters) {
        return true;
    }
}
