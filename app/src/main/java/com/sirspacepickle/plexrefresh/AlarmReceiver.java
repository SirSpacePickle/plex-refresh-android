package com.sirspacepickle.plexrefresh;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Fires every hour (and after reboot): re-arms the next alarm and starts a background check. */
public class AlarmReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (!Plex.prefs(c).getBoolean("auto", false)) return;
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(i.getAction());
        long due = Plex.prefs(c).getLong("next_auto", 0);
        Plex.armAlarm(c);
        if (!boot && due > 0) {
            long lateMin = (System.currentTimeMillis() - due) / 60000L;
            if (lateMin >= 5) Plex.log(c, "⏰ Hourly alarm was " + lateMin + " min late — the phone held it back");
        }
        if (boot) { Plex.log(c, "⏱ Phone restarted — hourly checks resumed"); return; }
        try { Plex.startCheck(c, Plex.JOB_AUTO); }
        catch (Exception e) { Plex.log(c, "⚠ Hourly alarm fired but Android refused to start the check: " + Plex.friendly(e)); }
    }
}
