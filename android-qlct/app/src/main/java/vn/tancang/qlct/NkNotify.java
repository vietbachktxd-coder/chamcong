package vn.tancang.qlct;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/* Nhắc việc trên điện thoại (cùng chức năng với bản Nhật ký giám sát) */
public class NkNotify {
    static final String CH = "nk_tasks";
    static final String ACTION = "vn.tancang.qlct.NK_REMIND";

    static boolean enabled(Context c) {
        return NotificationManagerCompat.from(c).areNotificationsEnabled();
    }

    static void ensureChannel(Context c) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CH) == null) {
                nm.createNotificationChannel(new NotificationChannel(CH, "Nhắc việc", NotificationManager.IMPORTANCE_DEFAULT));
            }
        }
    }

    static void show(Context c, int id, String title, String text) {
        ensureChannel(c);
        if (!enabled(c)) return;
        Intent li = new Intent(c, MainActivity.class);
        li.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, id, li, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CH)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(pi);
        try {
            NotificationManagerCompat.from(c).notify(id, b.build());
        } catch (SecurityException ignored) { }
    }

    static PendingIntent alarmIntent(Context c, int id, String title, String text) {
        Intent i = new Intent(c, NkReminderReceiver.class);
        i.setAction(ACTION);
        i.setData(Uri.parse("nk://remind/" + id));
        i.putExtra("id", id);
        i.putExtra("t", title);
        i.putExtra("x", text);
        return PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static File planFile(Context c) {
        File d = new File(c.getFilesDir(), "nk");
        if (!d.exists()) d.mkdirs();
        return new File(d, "notifplan");
    }

    static String readPlan(Context c) {
        try {
            File f = planFile(c);
            if (!f.exists()) return "[]";
            FileInputStream in = new FileInputStream(f);
            byte[] b = new byte[(int) f.length()];
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            in.close();
            return new String(b, 0, off, "UTF-8");
        } catch (Exception e) {
            return "[]";
        }
    }

    /* Đặt lại toàn bộ lịch nhắc: hủy lịch cũ, đặt lịch mới rồi lưu */
    static void plan(Context c, String json) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        try {
            JSONArray old = new JSONArray(readPlan(c));
            for (int k = 0; k < old.length(); k++) {
                JSONObject o = old.getJSONObject(k);
                am.cancel(alarmIntent(c, o.optInt("id"), "", ""));
            }
        } catch (Exception ignored) { }
        try {
            JSONArray arr = new JSONArray(json == null || json.isEmpty() ? "[]" : json);
            for (int k = 0; k < arr.length(); k++) {
                JSONObject o = arr.getJSONObject(k);
                long at = o.optLong("at");
                if (at <= System.currentTimeMillis()) continue;
                int id = o.optInt("id");
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent(c, id, o.optString("t"), o.optString("x")));
            }
            try (FileOutputStream out = new FileOutputStream(planFile(c))) {
                out.write(arr.toString().getBytes("UTF-8"));
            }
        } catch (Exception ignored) { }
    }

    /* Sau khi khởi động lại máy: đặt lại các lịch còn trong tương lai */
    static void restore(Context c) {
        plan(c, readPlan(c));
    }
}
