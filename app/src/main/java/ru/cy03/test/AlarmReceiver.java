package ru.cy03.test;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Planner planner = new Planner(context);
        if (!"ring".equals(intent.getAction())) {
            planner.rescheduleAll(); // boot or app update
            return;
        }
        planner.remove(intent.getIntExtra("id", 0));
        context.startForegroundService(new Intent(context, RingService.class)
                .putExtra("alarm", intent.getBooleanExtra("alarm", false)));
    }
}
