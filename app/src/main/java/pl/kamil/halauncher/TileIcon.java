package pl.kamil.halauncher;

import org.json.JSONObject;

/** Wybór ikony kafelka: własna z Ustawień → ikona z HA (mdi:…) → domyślna dla typu urządzenia. */
public final class TileIcon {
    private TileIcon() { }

    public static Icons.Icon resolve(String id, String state, JSONObject a) {
        Icons.Icon i = Icons.byName(App.I.cfg.tileIcon(id));
        if (i == null) i = Icons.byName(a.optString("icon", ""));
        if (i == null) i = Icons.byName(auto(id, a));
        if (i == null) i = Icons.byName("home");
        // warianty „otwarte”
        boolean open = "open".equals(state) || "opening".equals(state);
        if (open && i.name.equals("window-shutter")) i = Icons.byName("window-shutter-open");
        if (open && i.name.equals("garage")) i = Icons.byName("garage-open");
        if ("unlocked".equals(state) && i.name.equals("lock")) i = Icons.byName("lock-open-variant");
        return i;
    }

    public static String auto(String id, JSONObject a) {
        String domain = id.contains(".") ? id.substring(0, id.indexOf('.')) : "";
        String dc = a.optString("device_class", "");
        switch (domain) {
            case "light": return "lightbulb";
            case "switch": return "outlet".equals(dc) ? "power-plug" : "toggle-switch";
            case "input_boolean": return "toggle-switch";
            case "cover":
                switch (dc) {
                    case "garage": return "garage";
                    case "gate": return "gate";
                    case "door": return "door";
                    case "blind": case "shade": return "blinds";
                    case "curtain": return "curtains";
                    default: return "window-shutter";
                }
            case "fan": return "fan";
            case "lock": return "lock";
            case "climate": return "thermostat";
            case "water_heater": return "water-boiler";
            case "scene": return "palette";
            case "script": return "script-text-play";
            case "automation": return "star";
            case "media_player": return "television";
            case "vacuum": return "robot-vacuum";
            case "button": case "input_button": return "gesture-tap-button";
            case "camera": return "cctv";
            case "alarm_control_panel": return "shield-home";
            case "siren": return "bell";
            case "sensor": {
                String nm = (id + " " + a.optString("friendly_name", "")).toLowerCase();
                if (nm.contains("panel") || nm.contains("pv") || nm.contains("solar") || nm.contains("fotowolt")) return "solar-power";
                if (nm.contains("kominek") || nm.contains("fireplace")) return "fireplace";
                if (nm.contains("bateri") || nm.contains("battery") || nm.contains("soc")) return "battery-charging";
                if (nm.contains("pralk") || nm.contains("washer")) return "washing-machine";
                if (nm.contains("susz") || nm.contains("dryer")) return "tumble-dryer";
                if (nm.contains("bojler") || nm.contains("boiler")) return "water-boiler";
                if (nm.contains("prąd") || nm.contains("prad") || nm.contains("moc") || nm.contains("power")) return "flash";
                }
                switch (dc) {
                    case "temperature": return "thermometer";
                    case "humidity": return "water-percent";
                    case "power": case "energy": return "flash";
                    case "battery": return "battery-charging";
                    default: return "home";
                }
            
            case "binary_sensor":
                switch (dc) {
                    case "motion": case "occupancy": case "presence": return "motion-sensor";
                    case "door": case "opening": return "door";
                    case "garage_door": return "garage";
                    default: return "home";
                }
            default: return "home";
        }
    }
}
