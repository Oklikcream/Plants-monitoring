package ru.plantcare.monitor.model;

import org.json.JSONObject;

/** Ответ GET /api/v1/health. */
public class Health {
    public String status;
    public String service;
    public String version;
    public String apiVersion;
    public String serverTime;
    public double uptimeSec;
    public boolean simulationTaskEnabled;

    public static Health fromJson(JSONObject o) {
        Health h = new Health();
        h.status = o.optString("status", "");
        h.service = o.optString("service", "PlantCare API");
        h.version = o.optString("version", "");
        h.apiVersion = o.optString("api_version", "v1");
        h.serverTime = o.optString("server_time", "");
        h.uptimeSec = o.optDouble("uptime_sec", 0.0);
        h.simulationTaskEnabled = o.optBoolean("simulation_task_enabled", true);
        return h;
    }
}
