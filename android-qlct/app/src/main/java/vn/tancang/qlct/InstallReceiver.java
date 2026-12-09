package vn.tancang.qlct;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

public class InstallReceiver extends BroadcastReceiver {
    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context c, Intent i) {
        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent conf = Build.VERSION.SDK_INT >= 33 ? i.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class) : (Intent) i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (conf == null) return;
            conf.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { c.startActivity(conf); }
            catch (Exception e) { Updater.notify(c, 9002, "Cài bản cập nhật", "Chạm để hoàn tất cài đặt bản mới", true); }
        } else if (st != PackageInstaller.STATUS_SUCCESS) {
            String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            Updater.notify(c, 9003, "Cập nhật chưa thành công", msg == null ? "Vui lòng thử lại sau" : msg, false);
        }
    }
}
