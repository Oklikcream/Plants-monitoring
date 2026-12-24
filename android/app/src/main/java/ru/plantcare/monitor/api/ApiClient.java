package ru.plantcare.monitor.api;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import ru.plantcare.monitor.AppPrefs;
import ru.plantcare.monitor.model.Health;
import ru.plantcare.monitor.model.Measurement;
import ru.plantcare.monitor.model.Settings;
import ru.plantcare.monitor.model.SystemState;
import ru.plantcare.monitor.model.WateringEvent;

/**
 * HTTP-клиент REST API PlantCare.
 *
 * Запросы выполняются в фоновом пуле потоков, колбэки — в главном потоке.
 * Адрес сервера берётся из {@link AppPrefs}; для проверки соединения можно
 * передать адрес явно.
 */
public final class ApiClient {
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static volatile ApiClient instance;

    private final OkHttpClient httpClient;
    private final ExecutorService executor;
    private final Handler mainHandler;

    public interface Callback<T> {
        void onSuccess(T data);

        void onError(String message);
    }

    private interface Parser<T> {
        T parse(JSONObject json) throws JSONException;
    }

    public static ApiClient get() {
        if (instance == null) {
            synchronized (ApiClient.class) {
                if (instance == null) {
                    instance = new ApiClient();
                }
            }
        }
        return instance;
    }

    private ApiClient() {
        httpClient = new OkHttpClient.Builder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .writeTimeout(8, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build();
        executor = Executors.newFixedThreadPool(3);
        mainHandler = new Handler(Looper.getMainLooper());
    }

    // ------------------------------------------------------------------ служебные методы
    private <T> void execute(
            Context context,
            String baseUrlOverride,
            String method,
            String path,
            JSONObject body,
            Parser<T> parser,
            Callback<T> callback
    ) {
        final String baseUrl = baseUrlOverride != null
                ? AppPrefs.normalizeBaseUrl(baseUrlOverride)
                : AppPrefs.getBaseUrl(context.getApplicationContext());
        final Context appContext = context.getApplicationContext();

        executor.execute(() -> {
            try {
                HttpUrl url = HttpUrl.parse(baseUrl + path);
                if (url == null) {
                    postError(callback, "Некорректный адрес сервера. Пример: http://192.168.1.10:8000");
                    return;
                }
                Request.Builder builder = new Request.Builder()
                        .url(url)
                        .header("Accept", "application/json");
                if ("GET".equals(method)) {
                    builder.get();
                } else {
                    JSONObject payload = body != null ? body : new JSONObject();
                    builder.method(method, RequestBody.create(payload.toString(), JSON));
                }

                try (Response response = httpClient.newCall(builder.build()).execute()) {
                    ResponseBody responseBody = response.body();
                    String text = responseBody != null ? responseBody.string() : "";
                    if (!response.isSuccessful()) {
                        postError(callback, parseErrorMessage(response.code(), text));
                        return;
                    }
                    JSONObject json = new JSONObject(text);
                    T data = parser.parse(json);
                    mainHandler.post(() -> callback.onSuccess(data));
                }
            } catch (JSONException e) {
                postError(callback, "Сервер вернул некорректный ответ.");
            } catch (IOException e) {
                postError(callback, "Нет связи с сервером. Проверьте адрес и доступность сети.");
            } catch (RuntimeException e) {
                String details = e.getMessage() != null ? e.getMessage() : "неизвестная ошибка";
                postError(callback, "Не удалось выполнить запрос: " + details);
            }
        });
    }

    private <T> void postError(Callback<T> callback, String message) {
        mainHandler.post(() -> callback.onError(message));
    }

    private static String parseErrorMessage(int code, String body) {
        if (body != null && !body.isEmpty()) {
            try {
                JSONObject obj = new JSONObject(body);
                Object detail = obj.opt("detail");
                if (detail instanceof String && !((String) detail).isEmpty()) {
                    return (String) detail;
                }
                if (detail instanceof JSONArray) {
                    JSONArray array = (JSONArray) detail;
                    if (array.length() > 0) {
                        Object first = array.opt(0);
                        if (first instanceof JSONObject) {
                            String msg = ((JSONObject) first).optString("msg", "");
                            if (!msg.isEmpty()) {
                                return "Проверьте параметры запроса: " + msg;
                            }
                        }
                    }
                    return "Проверьте параметры запроса.";
                }
            } catch (JSONException ignored) {
                // тело ошибки не JSON — используем сообщение по коду
            }
        }
        switch (code) {
            case 404:
                return "Ресурс не найден (HTTP 404).";
            case 409:
                return "Конфликт состояния (HTTP 409).";
            case 422:
                return "Проверьте введённые параметры.";
            default:
                return "Ошибка сервера (HTTP " + code + ").";
        }
    }

    // ------------------------------------------------------------------ сервис
    public void getHealth(Context context, Callback<Health> callback) {
        execute(context, null, "GET", "/api/v1/health", null, Health::fromJson, callback);
    }

    /** Проверка произвольного (возможно, ещё не сохранённого) адреса сервера. */
    public void checkHealth(Context context, String baseUrl, Callback<Health> callback) {
        execute(context, baseUrl, "GET", "/api/v1/health", null, Health::fromJson, callback);
    }

    // ------------------------------------------------------------------ мониторинг и история
    public void getState(Context context, Callback<SystemState> callback) {
        execute(context, null, "GET", "/api/v1/state", null, SystemState::fromJson, callback);
    }

    public void getMeasurements(Context context, int limit, Callback<List<Measurement>> callback) {
        execute(context, null, "GET", "/api/v1/measurements?limit=" + limit, null, json -> {
            JSONArray items = json.getJSONArray("items");
            List<Measurement> result = new ArrayList<>(items.length());
            for (int i = 0; i < items.length(); i++) {
                result.add(Measurement.fromJson(items.getJSONObject(i)));
            }
            return result;
        }, callback);
    }

    public void getWateringEvents(Context context, int limit, Callback<List<WateringEvent>> callback) {
        execute(context, null, "GET", "/api/v1/watering-events?limit=" + limit, null, json -> {
            JSONArray items = json.getJSONArray("items");
            List<WateringEvent> result = new ArrayList<>(items.length());
            for (int i = 0; i < items.length(); i++) {
                result.add(WateringEvent.fromJson(items.getJSONObject(i)));
            }
            return result;
        }, callback);
    }

    // ------------------------------------------------------------------ настройки
    public void getSettings(Context context, Callback<Settings> callback) {
        execute(context, null, "GET", "/api/v1/settings", null, Settings::fromJson, callback);
    }

    public void updateSettings(Context context, Settings settings, Callback<Settings> callback) {
        try {
            execute(context, null, "PUT", "/api/v1/settings", settings.toJson(), Settings::fromJson, callback);
        } catch (JSONException e) {
            postError(callback, "Не удалось сформировать запрос настроек.");
        }
    }

    // ------------------------------------------------------------------ управление
    public void pumpOn(Context context, int durationSec, Callback<SystemState> callback) {
        try {
            JSONObject body = new JSONObject();
            body.put("action", "on");
            body.put("duration_sec", durationSec);
            execute(context, null, "POST", "/api/v1/pump", body, SystemState::fromJson, callback);
        } catch (JSONException e) {
            postError(callback, "Не удалось сформировать команду полива.");
        }
    }

    public void pumpOff(Context context, Callback<SystemState> callback) {
        try {
            JSONObject body = new JSONObject();
            body.put("action", "off");
            execute(context, null, "POST", "/api/v1/pump", body, SystemState::fromJson, callback);
        } catch (JSONException e) {
            postError(callback, "Не удалось сформировать команду остановки.");
        }
    }

    public void setDevice(Context context, String device, boolean on, Callback<SystemState> callback) {
        try {
            JSONObject body = new JSONObject();
            body.put("on", on);
            execute(context, null, "POST", "/api/v1/devices/" + device, body, SystemState::fromJson, callback);
        } catch (JSONException e) {
            postError(callback, "Не удалось сформировать команду управления устройством.");
        }
    }

    // ------------------------------------------------------------------ демонстрация датчиков
    public void setSensors(
            Context context,
            Double moisture,
            Double temperature,
            Double light,
            Callback<SystemState> callback
    ) {
        try {
            JSONObject body = new JSONObject();
            if (moisture != null) {
                body.put("soil_moisture", moisture);
            }
            if (temperature != null) {
                body.put("temperature", temperature);
            }
            if (light != null) {
                body.put("light", light);
            }
            execute(context, null, "POST", "/api/v1/simulation/sensors", body, SystemState::fromJson, callback);
        } catch (JSONException e) {
            postError(callback, "Не удалось сформировать запрос изменения датчиков.");
        }
    }

    public void resetSimulation(Context context, Callback<SystemState> callback) {
        execute(context, null, "POST", "/api/v1/simulation/reset", new JSONObject(), SystemState::fromJson, callback);
    }
}
