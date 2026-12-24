package com.otogarment.otomail;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;

/** Background polling (every ~15 min) for new mail; notifies on new UIDLs. */
public class PollJobService extends JobService {
    private static final int JOB_ID = 1001;
    static final String CHANNEL_ID = "otomail_new";

    static void schedule(Context ctx) {
        JobScheduler scheduler = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler == null) return;
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(ctx, PollJobService.class))
                .setPeriodic(15 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build();
        scheduler.schedule(job);
    }

    static void cancel(Context ctx) {
        JobScheduler scheduler = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler != null) scheduler.cancel(JOB_ID);
    }

    static void ensureChannel(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "OTO MAIL 新信", NotificationManager.IMPORTANCE_DEFAULT));
        }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                poll();
            } catch (Exception ignored) {
                // Silent: next period retries. Login errors surface in the app itself.
            } finally {
                jobFinished(params, false);
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }

    private void poll() throws Exception {
        Context ctx = getApplicationContext();
        if (!CredStore.hasCredentials(ctx)) return;
        String user = CredStore.username(ctx);
        String pass = CredStore.password(ctx);
        Map<Integer, String> uids = MailClient.fetchUidls(user, pass);
        SharedPreferences prefs = CredStore.prefs(ctx);
        Set<String> known = prefs.getStringSet("known_uids", null);
        Set<String> current = new HashSet<>(uids.values());
        if (known == null) {
            // First run: seed silently, don't notify for the whole mailbox.
            prefs.edit().putStringSet("known_uids", current).apply();
            return;
        }
        Set<String> fresh = new HashSet<>(current);
        fresh.removeAll(known);
        prefs.edit().putStringSet("known_uids", current).apply();
        if (fresh.isEmpty()) return;
        ensureChannel(ctx);
        int shown = 0;
        for (String uid : fresh) {
            if (shown >= 5) break;
            String title = "OTO MAIL 新信";
            String text = "你有新郵件";
            try {
                MailClient.Summary s = MailClient.fetchSummaryByUid(user, pass, uid);
                if (s != null) {
                    title = s.from.isEmpty() ? title : s.from;
                    text = s.subject;
                }
            } catch (Exception ignored) {}
            notify(ctx, uid.hashCode(), title, text);
            shown++;
        }
        if (fresh.size() > shown) {
            notify(ctx, 9999, "OTO MAIL", "還有 " + (fresh.size() - shown) + " 封新信");
        }
    }

    private void notify(Context ctx, int id, String title, String text) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Intent intent = new Intent(ctx, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.sym_action_email)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        try {
            nm.notify(id, n);
        } catch (SecurityException ignored) {}
    }
}
