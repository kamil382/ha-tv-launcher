package pl.test.film;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

/** Aplikacja tylko do testu licznika czasu: zwykłe okno, które nie blokuje wygaszacza. */
public class Film extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView t = new TextView(this);
        t.setText("Film testowy");
        t.setTextSize(40);
        setContentView(t);
    }
}
