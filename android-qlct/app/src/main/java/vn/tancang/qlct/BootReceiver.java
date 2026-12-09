package vn.tancang.qlct;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        Updater.schedule(c);
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction()))
            Updater.notify(c, 9004, "Đã cập nhật Quản lý công trình", "Phiên bản " + BuildConfig.VERSION_NAME + " đã được cài đặt. Chạm để mở.", false);
    }
}
