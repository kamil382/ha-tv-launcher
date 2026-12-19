package pl.kamil.halauncher;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * Pomocniczy, zwykle wyłączony launcher. Chwilowe włączenie zmienia listę launcherów,
 * przez co Android zapomina dotychczasowy domyślny i pokazuje okno wyboru.
 * Gdyby ktoś go wybrał – przekierowuje do właściwego ekranu.
 */
public class FakeHome extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }
}
