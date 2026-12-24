package pl.kamil.halauncher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Uruchamia usługę po starcie telewizora i po aktualizacji launchera (Android zamyka wtedy aplikację). */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        boolean updated = Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction());
        if (!updated && !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        App.startService(context);
        // gdy to nie jest domyślny launcher, po aktualizacji na ekranie zostałby fabryczny
        if (updated && App.I.cfg.takeUpdating()) try {
            context.startActivity(new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) { }
    }
}
