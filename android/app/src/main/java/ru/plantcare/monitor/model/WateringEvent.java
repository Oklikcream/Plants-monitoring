package ru.plantcare.monitor.model;

import org.json.JSONObject;

/** Событие полива из истории. */
public class WateringEvent {
    public long id;
    public String startedAt;
    public String endedAt;
    public Double durationSec;
    public String trigger;
    public String status;
    public String stopReason;
    public double moistureBefore;
    public Double moistureAfter;
    public Double volumeMl;
    public Double maxDurationSec;

    public static WateringEvent fromJson(JSONObject o) {
        WateringEvent e = new WateringEvent();
        e.id = o.optLong("id");
        e.startedAt = o.optString("started_at", "");
        e.endedAt = nullableString(o, "ended_at");
        e.durationSec = nullableDouble(o, "duration_sec");
        e.trigger = o.optString("trigger", "auto");
        e.status = o.optString("status", "completed");
        e.stopReason = nullableString(o, "stop_reason");
        e.moistureBefore = o.optDouble("moisture_before", 0.0);
        e.moistureAfter = nullableDouble(o, "moisture_after");
        e.volumeMl = nullableDouble(o, "volume_ml");
        e.maxDurationSec = nullableDouble(o, "max_duration_sec");
        return e;
    }

    public boolean isActive() {
        return "active".equals(status);
    }

    private static String nullableString(JSONObject o, String key) {
        return o.isNull(key) ? null : o.optString(key, null);
    }

    private static Double nullableDouble(JSONObject o, String key) {
        if (!o.has(key) || o.isNull(key)) {
            return null;
        }
        return o.optDouble(key);
    }
}
