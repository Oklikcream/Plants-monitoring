package ru.plantcare.monitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Locale;
import java.util.TimeZone;

import ru.plantcare.monitor.model.Measurement;
import ru.plantcare.monitor.model.WateringEvent;
import ru.plantcare.monitor.util.Formats;

/** Модульные тесты форматирования данных для интерфейса. */
public class FormatsTest {
    private Locale originalLocale;
    private TimeZone originalTimeZone;

    @Before
    public void setUp() {
        originalLocale = Locale.getDefault();
        originalTimeZone = TimeZone.getDefault();
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    @After
    public void tearDown() {
        Locale.setDefault(originalLocale);
        TimeZone.setDefault(originalTimeZone);
    }

    @Test
    public void parsesBackendTimestamps() {
        long millis = Formats.parseTimestamp("2026-05-01T09:15:30.250Z");
        assertTrue(millis > 0);
        assertEquals("09:15", Formats.formatTime(millis, "HH:mm"));
        assertTrue(Formats.parseTimestamp("2026-05-01T09:15:30.250+00:00") == millis);
        assertEquals(0L, Formats.parseTimestamp("not-a-date"));
        assertEquals("—", Formats.formatTime("not-a-date", "HH:mm"));
    }

    @Test
    public void formatsWateringEventDetails() {
        WateringEvent event = new WateringEvent();
        event.status = "completed";
        event.durationSec = 12.0;
        event.volumeMl = 480.0;
        event.moistureBefore = 42.0;
        event.moistureAfter = 65.0;
        event.stopReason = "target_reached";

        assertEquals("12 с · 480 мл", Formats.wateringDetails(event));
        assertTrue(Formats.wateringMoisture(event).contains("42% → 65%"));
        assertEquals("Достигнут верхний порог влажности", Formats.wateringReason(event));
        assertEquals("Завершён", Formats.wateringStatusLabel(event));

        event.status = "active";
        event.stopReason = null;
        assertEquals("Идёт полив", Formats.wateringStatusLabel(event));
        assertEquals("Выполняется…", Formats.wateringDetails(event));
        assertEquals("Влажность до полива: 42%", Formats.wateringMoisture(event));
    }

    @Test
    public void formatsMeasurementFlags() {
        Measurement m = new Measurement();
        m.soilMoisture = 55.0;
        m.temperature = 23.5;
        m.light = 650.0;
        m.pumpOn = true;
        m.growLightOn = false;
        m.fanOn = true;

        assertEquals("Насос · Вентилятор", Formats.measurementFlags(m));
        assertTrue(Formats.measurementValues(m).contains("55%"));
        assertTrue(Formats.measurementValues(m).contains("23.5 °C"));
        assertTrue(Formats.measurementValues(m).contains("650 лк"));
        assertFalse(Formats.measurementFlags(new Measurement()).contains("Насос"));
    }

    @Test
    public void formatsServerUrlNormalization() {
        assertEquals("http://192.168.1.10:8000", AppPrefs.normalizeBaseUrl("192.168.1.10:8000/"));
        assertEquals("http://10.0.2.2:8000", AppPrefs.normalizeBaseUrl("http://10.0.2.2:8000///"));
        assertEquals("https://example.org", AppPrefs.normalizeBaseUrl(" https://example.org/ "));
        assertTrue(AppPrefs.isValidBaseUrl("http://10.0.2.2:8000"));
        assertFalse(AppPrefs.isValidBaseUrl("ftp://example.org"));
        assertFalse(AppPrefs.isValidBaseUrl("http://"));
    }
}
