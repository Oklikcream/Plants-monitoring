package ru.plantcare.monitor.model;

import org.json.JSONException;
import org.json.JSONObject;

/** Пользовательские настройки автоматики (соответствуют модели Settings backend). */
public class Settings {
    public boolean autoWateringEnabled = true;
    public double moistureLowThreshold = 35.0;
    public double moistureHighThreshold = 65.0;
    public int maxWateringDurationSec = 20;
    public int wateringCooldownSec = 20;

    public boolean autoClimateEnabled = true;
    public double lightLowThreshold = 250.0;
    public double lightHighThreshold = 450.0;
    public double temperatureLowThreshold = 24.0;
    public double temperatureHighThreshold = 28.0;

    public static Settings fromJson(JSONObject o) {
        Settings s = new Settings();
        s.autoWateringEnabled = o.optBoolean("auto_watering_enabled", true);
        s.moistureLowThreshold = o.optDouble("moisture_low_threshold", 35.0);
        s.moistureHighThreshold = o.optDouble("moisture_high_threshold", 65.0);
        s.maxWateringDurationSec = o.optInt("max_watering_duration_sec", 20);
        s.wateringCooldownSec = o.optInt("watering_cooldown_sec", 20);
        s.autoClimateEnabled = o.optBoolean("auto_climate_enabled", true);
        s.lightLowThreshold = o.optDouble("light_low_threshold", 250.0);
        s.lightHighThreshold = o.optDouble("light_high_threshold", 450.0);
        s.temperatureLowThreshold = o.optDouble("temperature_low_threshold", 24.0);
        s.temperatureHighThreshold = o.optDouble("temperature_high_threshold", 28.0);
        return s;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("auto_watering_enabled", autoWateringEnabled);
        o.put("moisture_low_threshold", moistureLowThreshold);
        o.put("moisture_high_threshold", moistureHighThreshold);
        o.put("max_watering_duration_sec", maxWateringDurationSec);
        o.put("watering_cooldown_sec", wateringCooldownSec);
        o.put("auto_climate_enabled", autoClimateEnabled);
        o.put("light_low_threshold", lightLowThreshold);
        o.put("light_high_threshold", lightHighThreshold);
        o.put("temperature_low_threshold", temperatureLowThreshold);
        o.put("temperature_high_threshold", temperatureHighThreshold);
        return o;
    }

    public Settings copy() {
        Settings s = new Settings();
        s.autoWateringEnabled = autoWateringEnabled;
        s.moistureLowThreshold = moistureLowThreshold;
        s.moistureHighThreshold = moistureHighThreshold;
        s.maxWateringDurationSec = maxWateringDurationSec;
        s.wateringCooldownSec = wateringCooldownSec;
        s.autoClimateEnabled = autoClimateEnabled;
        s.lightLowThreshold = lightLowThreshold;
        s.lightHighThreshold = lightHighThreshold;
        s.temperatureLowThreshold = temperatureLowThreshold;
        s.temperatureHighThreshold = temperatureHighThreshold;
        return s;
    }
}
