package vn.tancang.qlct;

import android.app.job.JobParameters;
import android.app.job.JobService;

public class UpdateJob extends JobService {
    @Override
    public boolean onStartJob(JobParameters p) {
        new Thread(() -> {
            Updater.fetchLatest(getApplicationContext());
            Updater.background(getApplicationContext());
            jobFinished(p, false);
        }).start();
        return true;
    }
    @Override
    public boolean onStopJob(JobParameters p) { return true; }
}
