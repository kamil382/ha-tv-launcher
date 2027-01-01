package pl.kamil.halauncher;

import android.app.Activity;
import android.os.Bundle;
import android.view.WindowManager;

/** Niewidoczne okno, które włącza ekran – Android 14 nie pozwala na to samej blokadzie uśpienia. Zaraz się zamyka. */
public class WakeActivity extends Activity {
    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (android.os.Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        setContentView(new android.view.View(this));
        getWindow().getDecorView().postDelayed(this::finish, 2000);
    }
}
