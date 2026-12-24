package a.moxue.kitenext;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * Low-priority persistent foreground service keeping KiteNext alive in the
 * background so Android/MIUI/Flyme does not kill the UI companion or status tile.
 */
public final class KiteKeepAliveService extends Service {
    private static final String CHANNEL_ID = "kitenext_keepalive";
    private static final int NOTIF_ID = 20261;

    public static void start(Context ctx, String subtitle) {
        Intent i = new Intent(ctx, KiteKeepAliveService.class);
        if (subtitle != null) i.putExtra("subtitle", subtitle);
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, KiteKeepAliveService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String sub = intent == null ? null : intent.getStringExtra("subtitle");
        if (sub == null || sub.isEmpty()) {
            sub = "eBPF 透明代理守护中";
        }
        ensureChannel();
        PendingIntent pi = PendingIntent.getActivity(
                this,
                0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        Notification n = nb
                .setSmallIcon(R.drawable.ic_paper_plane)
                .setContentTitle("KiteNext 运行中")
                .setContentText(sub)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
        startForeground(NOTIF_ID, n);
        return START_STICKY;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "KiteNext 后台常驻", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
