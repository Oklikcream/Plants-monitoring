package ru.plantcare.monitor.model;

import org.json.JSONException;
import org.json.JSONObject;

/** Полное состояние системы (ответ GET /api/v1/state). */
public class SystemState {
    public String timestamp;
    public SensorData sensors;
    public PumpInfo pump;
    public Devices devices;
    public AutoInfo auto;
    public PlantStatus plant;
    public Settings settings;
    public SimulationInfo simulation;

    public static SystemState fromJson(JSONObject o) throws JSONException {
        SystemState s = new SystemState();
        s.timestamp = o.optString("timestamp", "");
        s.sensors = SensorData.fromJson(o.getJSONObject("sensors"));
        s.pump = PumpInfo.fromJson(o.getJSONObject("pump"));
        s.devices = Devices.fromJson(o.getJSONObject("devices"));
        s.auto = AutoInfo.fromJson(o.getJSONObject("auto"));
        s.plant = PlantStatus.fromJson(o.getJSONObject("plant"));
        s.settings = Settings.fromJson(o.getJSONObject("settings"));
        s.simulation = SimulationInfo.fromJson(o.getJSONObject("simulation"));
        return s;
    }

    public static class SensorData {
        public double soilMoisture;
        public double temperature;
        public double light;
        public String timestamp;

        static SensorData fromJson(JSONObject o) throws JSONException {
            SensorData s = new SensorData();
            s.soilMoisture = o.optDouble("soil_moisture", 0.0);
            s.temperature = o.optDouble("temperature", 0.0);
            s.light = o.optDouble("light", 0.0);
            s.timestamp = o.optString("timestamp", "");
            return s;
        }
    }

    public static class PumpInfo {
        public boolean on;
        public String source;
        public double elapsedSec;
        public Double remainingSec;
        public Double durationLimitSec;
        public double flowMlPerSec;
        public String startedAt;

        static PumpInfo fromJson(JSONObject o) throws JSONException {
            PumpInfo p = new PumpInfo();
            p.on = o.optBoolean("on", false);
            p.source = o.isNull("source") ? null : o.optString("source", null);
            p.elapsedSec = o.optDouble("elapsed_sec", 0.0);
            p.remainingSec = nullableDouble(o, "remaining_sec");
            p.durationLimitSec = nullableDouble(o, "duration_limit_sec");
            p.flowMlPerSec = o.optDouble("flow_ml_per_sec", 40.0);
            p.startedAt = o.isNull("started_at") ? null : o.optString("started_at", null);
            return p;
        }

        private static Double nullableDouble(JSONObject o, String key) {
            if (!o.has(key) || o.isNull(key)) {
                return null;
            }
            return o.optDouble(key);
        }
    }

    public static class DeviceInfo {
        public boolean on;
        public int pin;
        public boolean autoControlled;

        static DeviceInfo fromJson(JSONObject o) throws JSONException {
            DeviceInfo d = new DeviceInfo();
            d.on = o.optBoolean("on", false);
            d.pin = o.optInt("pin", -1);
            d.autoControlled = o.optBoolean("auto_controlled", false);
            return d;
        }
    }

    public static class Devices {
        public DeviceInfo pump;
        public DeviceInfo growLight;
        public DeviceInfo fan;

        static Devices fromJson(JSONObject o) throws JSONException {
            Devices d = new Devices();
            d.pump = DeviceInfo.fromJson(o.getJSONObject("pump"));
            d.growLight = DeviceInfo.fromJson(o.getJSONObject("grow_light"));
            d.fan = DeviceInfo.fromJson(o.getJSONObject("fan"));
            return d;
        }
    }

    public static class AutoInfo {
        public boolean wateringEnabled;
        public boolean climateEnabled;
        public String wateringPhase;
        public double cooldownRemainingSec;
        public String lastWateringEnd;

        static AutoInfo fromJson(JSONObject o) throws JSONException {
            AutoInfo a = new AutoInfo();
            a.wateringEnabled = o.optBoolean("watering_enabled", false);
            a.climateEnabled = o.optBoolean("climate_enabled", false);
            a.wateringPhase = o.optString("watering_phase", "idle");
            a.cooldownRemainingSec = o.optDouble("cooldown_remaining_sec", 0.0);
            a.lastWateringEnd = o.isNull("last_watering_end") ? null : o.optString("last_watering_end", null);
            return a;
        }
    }

    public static class PlantStatus {
        public String overall;
        public String moisture;
        public String temperature;
        public String light;

        static PlantStatus fromJson(JSONObject o) throws JSONException {
            PlantStatus p = new PlantStatus();
            p.overall = o.optString("overall", "ok");
            p.moisture = o.optString("moisture", "optimal");
            p.temperature = o.optString("temperature", "comfortable");
            p.light = o.optString("light", "optimal");
            return p;
        }
    }

    public static class SimulationInfo {
        public String simTime;
        public String dayPeriod;
        public double tickIntervalSec;
        public double measurementIntervalSec;

        static SimulationInfo fromJson(JSONObject o) throws JSONException {
            SimulationInfo s = new SimulationInfo();
            s.simTime = o.optString("sim_time", "09:00");
            s.dayPeriod = o.optString("day_period", "day");
            s.tickIntervalSec = o.optDouble("tick_interval_sec", 1.0);
            s.measurementIntervalSec = o.optDouble("measurement_interval_sec", 2.0);
            return s;
        }
    }
}
