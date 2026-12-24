package pl.kamil.halauncher;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Czas korzystania wyliczony z listy zdarzeń Androida. Bez zależności od Androida – do sprawdzania na sucho. */
final class UsageMath {
    private UsageMath() { }

    static final int FOREGROUND = 1, BACKGROUND = 2, SCREEN_ON = 15, SCREEN_OFF = 16, SHUTDOWN = 26, STARTUP = 27;
    /** Android 12+ pokazuje wygaszacz jako zwykłe okno o tej nazwie, w dowolnej aplikacji. */
    static final String DREAM = "android.service.dreams.DreamActivity";

    static final class Ev {
        final int type;
        final String pkg, cls;
        final long at;
        Ev(int type, String pkg, String cls, long at) { this.type = type; this.pkg = pkg; this.cls = cls; this.at = at; }
    }

    /**
     * Ile każda aplikacja była na ekranie między from a to.
     * Liczy się tylko aplikacja na wierzchu przy włączonym ekranie i bez wygaszacza.
     * bootAt – kiedy urządzenie ostatnio wstało: aplikacja otwarta przed wyłączeniem z prądu nie działała do rana.
     */
    static Map<String, Long> sum(List<Ev> evs, long from, long to, long bootAt) {
        Map<String, Long> m = new HashMap<>();
        String top = null, cls = null;
        long since = 0, last = 0;
        boolean on = true; // ekran włączony i bez wygaszacza
        for (int i = 0; i < evs.size(); i++) {
            Ev e = evs.get(i);
            if (e.at >= bootAt && last < bootAt) { // przejście przez ostatni start urządzenia
                if (on) add(m, top, since, last, from, to);
                top = null;
                on = true;
            }
            switch (e.type) {
                case FOREGROUND:
                    if (on) add(m, top, since, e.at, from, to);
                    top = DREAM.equals(e.cls) ? null : e.pkg;
                    cls = e.cls;
                    since = e.at;
                    break;
                case BACKGROUND:
                    // inne okno tej samej aplikacji mogło już przejąć ekran
                    if (top == null || !top.equals(e.pkg) || (cls != null && e.cls != null && !cls.equals(e.cls))) break;
                    if (on) add(m, top, since, e.at, from, to);
                    top = null;
                    break;
                case SCREEN_OFF: // także początek wygaszacza
                    if (on) add(m, top, since, e.at, from, to);
                    on = false;
                    break;
                case SCREEN_ON:
                    if (!on) { on = true; since = e.at; }
                    break;
                case SHUTDOWN: {
                    // po zaniku prądu Android dopisuje to zdarzenie dopiero przy starcie – wtedy godzina jest zmyślona
                    boolean late = i + 1 < evs.size() && evs.get(i + 1).type == STARTUP && evs.get(i + 1).at - e.at < 3000;
                    if (on) add(m, top, since, late ? last : e.at, from, to);
                    top = null;
                    on = true;
                    break;
                }
                case STARTUP:
                    if (on) add(m, top, since, last, from, to);
                    top = null;
                    on = true;
                    break;
                default:
                    continue;
            }
            last = Math.max(last, e.at);
        }
        if (on) add(m, top, since, last < bootAt ? last : to, from, to);
        return m;
    }

    private static void add(Map<String, Long> m, String pkg, long a, long b, long from, long to) {
        a = Math.max(a, from);
        b = Math.min(b, to);
        if (pkg == null || b <= a) return;
        Long o = m.get(pkg);
        m.put(pkg, (o == null ? 0 : o) + b - a);
    }
}
