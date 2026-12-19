package vn.tancang.qlct;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/* Nhận lịch nhắc việc đến giờ; khởi động lại máy thì đặt lại lịch */
public class NkReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (NkNotify.ACTION.equals(a)) {
            NkNotify.show(c, i.getIntExtra("id", 0), i.getStringExtra("t"), i.getStringExtra("x"));
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(a) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) {
            NkNotify.restore(c);
        }
    }
}
