package com.prathamx.academy;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Alarm bajne par reminder dikhata hai; phone restart / app update / time change par alarm dobara lagata hai. */
public class ReminderReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        String a = i == null ? null : i.getAction();
        if (Reminders.ACTION_TEST.equals(a)) { Reminders.fireTest(c); return; }
        if (Reminders.ACTION_EXAM.equals(a)) { Reminders.fireExam(c); return; }
        if (Reminders.ACTION.equals(a)) Reminders.fire(c, i.getLongExtra("t", 0));
        // boot / package replaced / time changed / alarm ke baad: dono schedules refresh
        Reminders.scheduleNext(c);
        Reminders.scheduleExam(c);
        if (Intent.ACTION_BOOT_COMPLETED.equals(a) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) LockService.resumeIfActive(c);   // lock chal raha tha to wapas
    }
}
