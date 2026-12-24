package ru.plantcare.monitor.model;

import org.json.JSONObject;

/** Одно измерение показаний датчиков из истории. */
public class Measurement {
    public long id;
    public String timestamp;
    public double soilMoisture;
    public double temperature;
    public double light;
    public boolean pumpOn;
    public boolean growLightOn;
    public boolean fanOn;

    public static Measurement fromJson(JSONObject o) {
        Measurement m = new Measurement();
        m.id = o.optLong("id");
        m.timestamp = o.optString("timestamp", "");
        m.soilMoisture = o.optDouble("soil_moisture", 0.0);
        m.temperature = o.optDouble("temperature", 0.0);
        m.light = o.optDouble("light", 0.0);
        m.pumpOn = o.optBoolean("pump_on", false);
        m.growLightOn = o.optBoolean("grow_light_on", false);
        m.fanOn = o.optBoolean("fan_on", false);
        return m;
    }
}
