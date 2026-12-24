package ru.plantcare.monitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import ru.plantcare.monitor.model.Health;
import ru.plantcare.monitor.model.Measurement;
import ru.plantcare.monitor.model.Settings;
import ru.plantcare.monitor.model.SystemState;
import ru.plantcare.monitor.model.WateringEvent;

/**
 * Проверка соответствия моделей Android реальным ответам backend.
 * JSON-фикстуры в src/test/resources получены от работающего FastAPI-приложения.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ModelParsingTest {

    @Test
    public void parsesSystemStateFromBackendFixture() throws Exception {
        JSONObject json = new JSONObject(readResource("state_sample.json"));
        SystemState state = SystemState.fromJson(json);

        assertTrue(state.sensors.soilMoisture >= 30.0 && state.sensors.soilMoisture < 65.0);
        assertTrue(state.sensors.light > 0.0 && state.sensors.light <= 2000.0);
        assertTrue(state.sensors.temperature > 0.0 && state.sensors.temperature < 50.0);
        assertTrue(state.pump.on);
        assertEquals("auto", state.pump.source);
        assertNotNull(state.pump.remainingSec);
        assertTrue(state.pump.remainingSec > 0.0);
        assertEquals(40.0, state.pump.flowMlPerSec, 0.001);
        assertTrue(state.devices.pump.on);
        assertTrue(state.auto.wateringEnabled);
        assertTrue(state.auto.climateEnabled);
        assertEquals("watering", state.auto.wateringPhase);
        assertEquals("watering", state.plant.overall);
        assertEquals("optimal", state.plant.moisture);
        assertEquals(35.0, state.settings.moistureLowThreshold, 0.001);
        assertEquals(65.0, state.settings.moistureHighThreshold, 0.001);
        assertEquals(20, state.settings.maxWateringDurationSec);
        assertEquals(20, state.settings.wateringCooldownSec);
        assertEquals("09:00", state.simulation.simTime);
        assertEquals("day", state.simulation.dayPeriod);
    }

    @Test
    public void parsesMeasurementsEventsAndHealthFromBackendFixtures() throws Exception {
        JSONArray measurements = new JSONObject(readResource("measurements_sample.json")).getJSONArray("items");
        assertTrue(measurements.length() >= 2);
        Measurement last = Measurement.fromJson(measurements.getJSONObject(measurements.length() - 1));
        assertTrue(last.id > 0);
        assertTrue(last.pumpOn);
        assertTrue(last.timestamp.endsWith("Z"));

        JSONArray events = new JSONObject(readResource("events_sample.json")).getJSONArray("items");
        assertEquals(1, events.length());
        WateringEvent event = WateringEvent.fromJson(events.getJSONObject(0));
        assertEquals("active", event.status);
        assertEquals("auto", event.trigger);
        assertTrue(event.isActive());
        assertEquals(30.0, event.moistureBefore, 0.001);
        assertTrue(event.moistureAfter == null);
        assertTrue(event.endedAt == null);
        assertTrue(event.maxDurationSec != null && event.maxDurationSec == 20.0);

        Health health = Health.fromJson(new JSONObject(readResource("health_sample.json")));
        assertEquals("ok", health.status);
        assertEquals("1.0.0", health.version);
        assertEquals("v1", health.apiVersion);
    }

    @Test
    public void settingsRoundTripKeepsAllFields() throws Exception {
        Settings settings = new Settings();
        settings.autoWateringEnabled = false;
        settings.moistureLowThreshold = 42.0;
        settings.moistureHighThreshold = 77.0;
        settings.maxWateringDurationSec = 30;
        settings.wateringCooldownSec = 45;
        settings.autoClimateEnabled = false;
        settings.lightLowThreshold = 300.0;
        settings.lightHighThreshold = 600.0;
        settings.temperatureLowThreshold = 22.0;
        settings.temperatureHighThreshold = 30.0;

        Settings parsed = Settings.fromJson(new JSONObject(settings.toJson().toString()));
        assertEquals(false, parsed.autoWateringEnabled);
        assertEquals(42.0, parsed.moistureLowThreshold, 0.001);
        assertEquals(77.0, parsed.moistureHighThreshold, 0.001);
        assertEquals(30, parsed.maxWateringDurationSec);
        assertEquals(45, parsed.wateringCooldownSec);
        assertEquals(false, parsed.autoClimateEnabled);
        assertEquals(300.0, parsed.lightLowThreshold, 0.001);
        assertEquals(600.0, parsed.lightHighThreshold, 0.001);
        assertEquals(22.0, parsed.temperatureLowThreshold, 0.001);
        assertEquals(30.0, parsed.temperatureHighThreshold, 0.001);
    }

    private static String readResource(String name) throws IOException {
        InputStream stream = ModelParsingTest.class.getClassLoader().getResourceAsStream(name);
        assertNotNull("Не найден тестовый ресурс " + name, stream);
        try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
