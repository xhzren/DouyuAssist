package com.dsh.douyuassist.svc;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.os.PowerManager;

import com.dsh.douyuassist.AppCore;
import com.dsh.douyuassist.MainActivity;
import com.dsh.douyuassist.R;
import com.dsh.douyuassist.session.SessionController;

/** Foreground keep-alive while a session is active (low-priority silent notification). */
public class KeepAliveService extends Service {
    public static final String CHANNEL = "task";
    public static final int NOTIF_ID = 7301;
    private static final String ACTION_REFRESH = "com.dsh.douyuassist.REFRESH";
    private static final String ACTION_TOGGLE = "com.dsh.douyuassist.TOGGLE";
    private static final String ACTION_STOP = "com.dsh.douyuassist.STOP";

    private PowerManager.WakeLock lock;
    // Accessed on the app main thread. Updating a notification is not a new service start.
    private static KeepAliveService running;

    public static void refresh(Context cx) {
        if (cx == null) return;
        try {
            AppCore core = AppCore.get(cx);
            boolean want = core.keepAlive() && core.session().isActive();
            Intent i = new Intent(cx, KeepAliveService.class);
            if (!want) {
                if (running != null) running.release();
                running = null;
                cx.stopService(i);
            } else if (running != null) {
                running.update(core);
            } else {
                i.setAction(ACTION_REFRESH);
                cx.startForegroundService(i);
            }
        } catch (RuntimeException e) {
            AppCore.get(cx).logs().add("前台服务不可用：" + e.getClass().getSimpleName());
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "任务进行中",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ch.enableVibration(false);
            ch.setSound(null, null);
            nm.createNotificationChannel(ch);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        AppCore core = AppCore.get(this);
        String act = intent == null ? null : intent.getAction();
        if (ACTION_TOGGLE.equals(act)) {
            SessionController s = core.session();
            if (s.state() == SessionController.STATE_PAUSED || s.state() == SessionController.STATE_BLOCKED) {
                s.resume();
            } else {
                s.pause();
            }
        } else if (ACTION_STOP.equals(act)) {
            core.session().stop();
        }
        boolean want = core.keepAlive() && core.session().isActive();
        if (want) {
            try {
                startForeground(NOTIF_ID, buildNotification(core));
                running = this;
                updateLock(core.session());
            } catch (RuntimeException e) {
                core.logs().add("启动前台服务失败：" + e.getClass().getSimpleName());
                stopSelf();
            }
        } else {
            release();
            stopForeground(true);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void update(AppCore core) {
        updateLock(core.session());
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification(core));
    }

    private void updateLock(SessionController session) {
        int state = session.state();
        if (state != SessionController.STATE_RUNNING && state != SessionController.STATE_PREPARING
                && state != SessionController.STATE_WAITING) {
            release();
            return;
        }
        if (lock == null) {
            PowerManager pm = getSystemService(PowerManager.class);
            if (pm != null) {
                lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "douyu:task");
                lock.setReferenceCounted(false);
            }
        }
        if (lock != null && !lock.isHeld()) lock.acquire(6 * 60 * 60 * 1000L);
    }

    private Notification buildNotification(AppCore core) {
        Notification.Builder b = new Notification.Builder(this, CHANNEL);
        b.setSmallIcon(R.drawable.ic_notify);
        b.setContentTitle("斗鱼助手");
        b.setContentText(core.session().notificationText());
        b.setOngoing(true);
        b.setOnlyAlertOnce(true);
        b.setShowWhen(false);
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.setContentIntent(pi);
        boolean paused = core.session().state() == SessionController.STATE_PAUSED
                || core.session().state() == SessionController.STATE_BLOCKED;
        Intent toggle = new Intent(this, KeepAliveService.class).setAction(ACTION_TOGGLE);
        b.addAction(new Notification.Action.Builder(android.R.drawable.ic_media_pause,
                paused ? "继续" : "暂停",
                PendingIntent.getService(this, 1, toggle,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)).build());
        Intent stop = new Intent(this, KeepAliveService.class).setAction(ACTION_STOP);
        b.addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,
                "停止",
                PendingIntent.getService(this, 2, stop,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)).build());
        return b.build();
    }

    private void release() {
        if (lock != null && lock.isHeld()) lock.release();
    }

    @Override
    public void onDestroy() {
        if (running == this) running = null;
        release();
        super.onDestroy();
    }
}
