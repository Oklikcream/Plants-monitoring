package ru.plantcare.monitor.util;

import ru.plantcare.monitor.model.Measurement;
import ru.plantcare.monitor.model.SystemState;
import ru.plantcare.monitor.model.WateringEvent;

import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Форматирование дат, чисел и строковых статусов для интерфейса. */
public final class Formats {
    private static final Locale RU = new Locale("ru", "RU");

    private Formats() {
    }

    // ------------------------------------------------------------------ дата и время
    public static long parseTimestamp(String iso) {
        if (iso == null || iso.isEmpty()) {
            return 0L;
        }
        try {
            return OffsetDateTime.parse(iso).toInstant().toEpochMilli();
        } catch (DateTimeParseException ignored) {
            try {
                return Instant.parse(iso).toEpochMilli();
            } catch (DateTimeParseException e) {
                return 0L;
            }
        }
    }

    public static String formatTime(String iso, String pattern) {
        long millis = parseTimestamp(iso);
        if (millis == 0L) {
            return "—";
        }
        return formatTime(millis, pattern);
    }

    public static String formatTime(long millis, String pattern) {
        return new SimpleDateFormat(pattern, RU).format(new Date(millis));
    }

    public static String timeOfDayNow() {
        return new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
    }

    // ------------------------------------------------------------------ числа и единицы
    public static String fmtMoisture(double value) {
        return String.format(Locale.getDefault(), "%.0f%%", value);
    }

    public static String fmtTemperature(double value) {
        return String.format(Locale.getDefault(), "%.1f °C", value);
    }

    public static String fmtLight(double value) {
        return String.format(Locale.getDefault(), "%.0f лк", value);
    }

    public static String fmtSeconds(double value) {
        return String.format(Locale.getDefault(), "%.0f с", value);
    }

    public static String formatDuration(Double durationSec) {
        if (durationSec == null) {
            return "—";
        }
        return fmtSeconds(durationSec);
    }

    public static String formatVolume(Double volumeMl) {
        if (volumeMl == null) {
            return "—";
        }
        if (volumeMl >= 1000.0) {
            return String.format(Locale.getDefault(), "%.2f л", volumeMl / 1000.0);
        }
        return String.format(Locale.getDefault(), "%.0f мл", volumeMl);
    }

    // ------------------------------------------------------------------ статусы растения
    public static String overallTitle(String overall) {
        if ("watering".equals(overall)) {
            return "Идёт полив";
        }
        if ("attention".equals(overall)) {
            return "Требует внимания";
        }
        return "Всё в норме";
    }

    public static String overallHint(SystemState state) {
        if ("watering".equals(state.plant.overall)) {
            String source = "auto".equals(state.pump.source) ? "автоматически" : "вручную";
            if (state.pump.remainingSec != null) {
                return "Насос работает " + source + " · осталось " + fmtSeconds(state.pump.remainingSec);
            }
            return "Насос работает " + source;
        }
        if ("attention".equals(state.plant.overall)) {
            List<String> issues = new ArrayList<>();
            if ("dry".equals(state.plant.moisture)) {
                issues.add("низкая влажность почвы");
            }
            if ("wet".equals(state.plant.moisture)) {
                issues.add("переувлажнение почвы");
            }
            if ("cold".equals(state.plant.temperature)) {
                issues.add("слишком холодно");
            }
            if ("hot".equals(state.plant.temperature)) {
                issues.add("слишком жарко");
            }
            if ("low".equals(state.plant.light)) {
                issues.add("недостаточно света");
            }
            if ("excess".equals(state.plant.light)) {
                issues.add("слишком яркий свет");
            }
            if (issues.isEmpty()) {
                return "Проверьте состояние растения";
            }
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < issues.size(); i++) {
                if (i > 0) {
                    builder.append(", ");
                }
                builder.append(issues.get(i));
            }
            String text = builder.toString();
            return Character.toUpperCase(text.charAt(0)) + text.substring(1) + ".";
        }
        return "Параметры в оптимальных пределах";
    }

    public static String moistureStatusLabel(String status) {
        if ("dry".equals(status)) {
            return "Ниже порога — нужен полив";
        }
        if ("wet".equals(status)) {
            return "Переувлажнение почвы";
        }
        return "Влажность в норме";
    }

    /** Подпись влажности с учётом того, что полив уже идёт. */
    public static String moistureStatusLabel(String status, boolean watering) {
        if (watering && "dry".equals(status)) {
            return "Ниже порога — идёт полив";
        }
        return moistureStatusLabel(status);
    }

    public static String temperatureStatusLabel(String status) {
        if ("cold".equals(status)) {
            return "Холодно";
        }
        if ("hot".equals(status)) {
            return "Жарко";
        }
        return "Комфортно";
    }

    public static String lightStatusLabel(String status) {
        if ("low".equals(status)) {
            return "Мало света";
        }
        if ("excess".equals(status)) {
            return "Слишком ярко";
        }
        return "Оптимально";
    }

    public static String dayPeriodLabel(String dayPeriod) {
        return "night".equals(dayPeriod) ? "ночь" : "день";
    }

    // ------------------------------------------------------------------ история поливов
    public static String wateringTitle(String trigger) {
        return "manual".equals(trigger) ? "Ручной полив" : "Автоматический полив";
    }

    public static String wateringStatusLabel(WateringEvent event) {
        if ("active".equals(event.status)) {
            return "Идёт полив";
        }
        if ("interrupted".equals(event.status)) {
            return "Прерван";
        }
        return "Завершён";
    }

    public static String stopReasonLabel(String reason) {
        if (reason == null) {
            return "—";
        }
        switch (reason) {
            case "target_reached":
                return "Достигнут верхний порог влажности";
            case "max_duration":
                return "Истекло максимальное время полива";
            case "manual_stop":
                return "Остановлен вручную";
            case "manual_timer":
                return "Завершено время ручного полива";
            case "auto_disabled":
                return "Автополив отключён";
            case "simulation_reset":
                return "Сброс симуляции";
            case "server_restart":
                return "Прервано перезапуском сервера";
            case "shutdown":
                return "Сервер остановлен";
            default:
                return reason;
        }
    }

    public static String wateringDetails(WateringEvent event) {
        if (event.isActive()) {
            return "Выполняется…";
        }
        return formatDuration(event.durationSec) + " · " + formatVolume(event.volumeMl);
    }

    public static String wateringMoisture(WateringEvent event) {
        if (event.isActive()) {
            return "Влажность до полива: " + fmtMoisture(event.moistureBefore);
        }
        return "Влажность почвы: " + fmtMoisture(event.moistureBefore) + " → "
                + (event.moistureAfter != null ? fmtMoisture(event.moistureAfter) : "—");
    }

    public static String wateringReason(WateringEvent event) {
        if (event.isActive()) {
            return "Насос работает, ожидается достижение порога отключения";
        }
        return stopReasonLabel(event.stopReason);
    }

    // ------------------------------------------------------------------ измерения
    public static String measurementValues(Measurement m) {
        return fmtMoisture(m.soilMoisture) + " · " + fmtTemperature(m.temperature) + " · " + fmtLight(m.light);
    }

    public static String measurementFlags(Measurement m) {
        List<String> flags = new ArrayList<>();
        if (m.pumpOn) {
            flags.add("Насос");
        }
        if (m.growLightOn) {
            flags.add("Лампа");
        }
        if (m.fanOn) {
            flags.add("Вентилятор");
        }
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < flags.size(); i++) {
            if (i > 0) {
                builder.append(" · ");
            }
            builder.append(flags.get(i));
        }
        return builder.toString();
    }
}
