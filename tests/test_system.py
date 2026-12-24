"""Тесты ядра: алгоритмы автополива, автоклимата, ручного управления и хранения."""

from __future__ import annotations

from datetime import timedelta
import random

import pytest

from app.config import AppConfig
from app.database import Database
from app.errors import ConflictError, DomainValidationError, NotFoundError
from app.hardware import FAN_PIN, GROW_LIGHT_PIN, PUMP_PIN
from app.models import SensorSimulationUpdate, SettingsUpdate
from app.system import PlantSystem

from conftest import FakeClock, run_ticks


def test_initial_state_is_healthy_and_stable(system: PlantSystem, clock: FakeClock):
    state = system.state()
    assert state.sensors.soil_moisture == pytest.approx(55.0)
    assert state.sensors.temperature == pytest.approx(23.5)
    assert state.sensors.light == pytest.approx(650.0)
    assert state.pump.on is False
    assert state.auto.watering_enabled is True
    assert state.auto.climate_enabled is True
    assert state.auto.watering_phase == "idle"
    assert state.plant.overall == "ok"
    assert state.plant.moisture == "optimal"
    assert state.plant.temperature == "comfortable"
    assert state.plant.light == "optimal"
    assert state.simulation.sim_time == "09:00"
    assert state.settings.moisture_low_threshold == 35.0
    assert state.settings.moisture_high_threshold == 65.0

    # В нормальных условиях автоматика не должна запускать насос или лампу.
    run_ticks(system, clock, 20)
    state = system.state()
    assert state.pump.on is False
    assert state.devices.grow_light.on is False
    assert state.devices.fan.on is False
    assert state.simulation.sim_time == "09:00"  # 20 секунд не меняют минуту


def test_auto_watering_starts_below_low_threshold_and_stops_at_high(system: PlantSystem, clock: FakeClock):
    state = system.set_simulated_sensors(SensorSimulationUpdate(soil_moisture=20.0))
    assert state.pump.on is True
    assert state.pump.source == "auto"
    assert state.pump.remaining_sec == pytest.approx(20.0)
    assert state.auto.watering_phase == "watering"
    assert state.plant.overall == "watering"

    active = system.get_watering_events().items[0]
    assert active.status == "active"
    assert active.trigger == "auto"
    assert active.ended_at is None
    assert active.moisture_before == pytest.approx(20.0)

    for _ in range(40):
        run_ticks(system, clock, 1)
        state = system.state()
        if not state.pump.on:
            break

    assert state.pump.on is False
    assert state.pump.source is None
    assert state.pump.remaining_sec is None
    assert state.sensors.soil_moisture >= 65.0
    assert state.sensors.soil_moisture < 70.0
    assert state.auto.watering_phase == "idle"
    assert state.auto.cooldown_remaining_sec > 0
    assert state.auto.last_watering_end is not None
    assert state.plant.moisture == "optimal"

    event = system.get_watering_events().items[0]
    assert event.status == "completed"
    assert event.stop_reason == "target_reached"
    assert event.trigger == "auto"
    assert event.ended_at is not None
    assert 1.0 <= event.duration_sec < 20.0
    assert event.volume_ml == pytest.approx(40.0 * event.duration_sec, abs=0.1)
    assert event.moisture_after == pytest.approx(state.sensors.soil_moisture, abs=0.01)


def test_cooldown_prevents_immediate_restart_after_watering(system: PlantSystem, clock: FakeClock):
    system.set_simulated_sensors(SensorSimulationUpdate(soil_moisture=20.0))
    for _ in range(40):
        run_ticks(system, clock, 1)
        if not system.state().pump.on:
            break
    assert system.state().pump.on is False

    # Влажность снова низкая, но пауза после полива ещё не истекла.
    state = system.set_simulated_sensors(SensorSimulationUpdate(soil_moisture=30.0))
    assert state.pump.on is False
    assert state.auto.watering_phase == "cooldown"
    assert state.auto.cooldown_remaining_sec > 0

    restarted = False
    for _ in range(30):
        run_ticks(system, clock, 1)
        state = system.state()
        if state.pump.on:
            restarted = True
            break
        assert state.auto.watering_phase == "cooldown"
        assert state.auto.cooldown_remaining_sec > 0

    assert restarted is True
    assert state.pump.source == "auto"
    assert state.auto.watering_phase == "watering"


def test_max_duration_stops_watering_and_then_cooldown_applies(system: PlantSystem, clock: FakeClock):
    system.update_settings(SettingsUpdate(max_watering_duration_sec=5, watering_cooldown_sec=10))
    state = system.set_simulated_sensors(SensorSimulationUpdate(soil_moisture=10.0))
    assert state.pump.on is True

    run_ticks(system, clock, 5)
    state = system.state()
    assert state.pump.on is False
    assert state.sensors.soil_moisture < 35.0  # нижний порог ещё не достигнут
    assert state.auto.watering_phase == "cooldown"
    assert state.auto.cooldown_remaining_sec == pytest.approx(10.0)

    event = system.get_watering_events().items[0]
    assert event.stop_reason == "max_duration"
    assert event.status == "completed"
    assert event.duration_sec == pytest.approx(5.0)
    assert event.volume_ml == pytest.approx(200.0)
    assert event.moisture_after < 35.0

    # Во время паузы насос не запускается, даже если влажность всё ещё низкая.
    run_ticks(system, clock, 9)
    state = system.state()
    assert state.pump.on is False
    assert state.auto.watering_phase == "cooldown"
    assert state.auto.cooldown_remaining_sec == pytest.approx(1.0)

    # После истечения паузы начинается следующий цикл.
    run_ticks(system, clock, 1)
    state = system.state()
    assert state.pump.on is True
    assert state.pump.source == "auto"
    assert len(system.get_watering_events().items) == 2


def test_disabling_auto_watering_stops_active_auto_pump(system: PlantSystem, clock: FakeClock):
    system.set_simulated_sensors(SensorSimulationUpdate(soil_moisture=20.0))
    run_ticks(system, clock, 3)
    assert system.state().pump.on is True

    system.update_settings(SettingsUpdate(auto_watering_enabled=False))
    state = system.state()
    assert state.pump.on is False
    assert state.auto.watering_enabled is False
    assert state.auto.watering_phase == "idle"

    event = system.get_watering_events().items[0]
    assert event.status == "completed"
    assert event.stop_reason == "auto_disabled"
    assert event.duration_sec == pytest.approx(3.0)
    assert event.volume_ml == pytest.approx(120.0)

    # При выключенном автополиве насос больше не запускается сам.
    run_ticks(system, clock, 10)
    state = system.state()
    assert state.pump.on is False
    assert state.sensors.soil_moisture < 35.0
    assert state.plant.moisture == "dry"


def test_manual_watering_runs_for_timer_and_cannot_start_twice(system: PlantSystem, clock: FakeClock):
    system.update_settings(SettingsUpdate(auto_watering_enabled=False))
    state = system.manual_pump_on(5)
    assert state.pump.on is True
    assert state.pump.source == "manual"
    assert state.pump.remaining_sec == pytest.approx(5.0)
    assert state.auto.watering_phase == "watering"

    with pytest.raises(ConflictError):
        system.manual_pump_on(3)

    run_ticks(system, clock, 4)
    state = system.state()
    assert state.pump.on is True
    assert state.pump.elapsed_sec == pytest.approx(4.0)
    assert state.pump.remaining_sec == pytest.approx(1.0)

    run_ticks(system, clock, 1)
    state = system.state()
    assert state.pump.on is False
    assert state.auto.watering_phase == "idle"

    event = system.get_watering_events().items[0]
    assert event.trigger == "manual"
    assert event.status == "completed"
    assert event.stop_reason == "manual_timer"
    assert event.duration_sec == pytest.approx(5.0)
    assert event.volume_ml == pytest.approx(200.0)


def test_manual_stop_is_idempotent(system: PlantSystem, clock: FakeClock):
    system.update_settings(SettingsUpdate(auto_watering_enabled=False))
    system.manual_pump_on(10)
    run_ticks(system, clock, 2)

    state = system.manual_pump_off()
    assert state.pump.on is False
    event = system.get_watering_events().items[0]
    assert event.stop_reason == "manual_stop"
    assert event.duration_sec == pytest.approx(2.0)
    assert event.volume_ml == pytest.approx(80.0)

    # Повторная команда выключения безопасна и не создаёт новых событий.
    state = system.manual_pump_off()
    assert state.pump.on is False
    assert system.get_watering_events().count == 1


def test_manual_pump_cannot_interrupt_auto_watering(system: PlantSystem, clock: FakeClock):
    system.set_simulated_sensors(SensorSimulationUpdate(soil_moisture=20.0))
    assert system.state().pump.on is True
    with pytest.raises(ConflictError):
        system.manual_pump_on(5)

    # Аварийная остановка работает и для автоматического полива.
    state = system.manual_pump_off()
    assert state.pump.on is False
    assert system.get_watering_events().items[0].stop_reason == "manual_stop"


def test_settings_validation_and_immediate_threshold_application(system: PlantSystem, clock: FakeClock):
    with pytest.raises(DomainValidationError):
        system.update_settings(SettingsUpdate(moisture_low_threshold=70.0, moisture_high_threshold=60.0))
    with pytest.raises(DomainValidationError):
        system.update_settings(SettingsUpdate(light_low_threshold=500.0, light_high_threshold=400.0))
    with pytest.raises(DomainValidationError):
        system.update_settings(SettingsUpdate(temperature_low_threshold=30.0, temperature_high_threshold=25.0))

    # Настройки не изменились после ошибочных обновлений.
    assert system.get_settings().moisture_low_threshold == 35.0

    updated = system.update_settings(SettingsUpdate(moisture_low_threshold=60.0, moisture_high_threshold=80.0))
    assert updated.moisture_low_threshold == 60.0
    assert updated.moisture_high_threshold == 80.0
    assert updated.auto_watering_enabled is True
    # Текущая влажность 55 % ниже нового порога 60 % — полив стартует сразу.
    state = system.state()
    assert state.pump.on is True
    assert state.pump.source == "auto"

    # Снижение верхнего порога ниже текущей влажности сразу останавливает насос.
    system.update_settings(SettingsUpdate(moisture_low_threshold=35.0, moisture_high_threshold=54.0))
    state = system.state()
    assert state.pump.on is False
    event = system.get_watering_events().items[0]
    assert event.stop_reason == "target_reached"
    assert event.status == "completed"


def test_settings_and_measurements_persist_between_restarts(
    system: PlantSystem, clock: FakeClock, config: AppConfig
):
    system.update_settings(
        SettingsUpdate(
            moisture_low_threshold=42.0,
            moisture_high_threshold=72.0,
            max_watering_duration_sec=25,
            watering_cooldown_sec=15,
            auto_climate_enabled=False,
        )
    )
    run_ticks(system, clock, 4)  # измерения на 2-й и 4-й секундах

    restarted = PlantSystem(Database(config.db_path), config, clock=clock, rng=random.Random(1))
    settings = restarted.get_settings()
    assert settings.moisture_low_threshold == 42.0
    assert settings.moisture_high_threshold == 72.0
    assert settings.max_watering_duration_sec == 25
    assert settings.watering_cooldown_sec == 15
    assert settings.auto_climate_enabled is False

    measurements = restarted.get_measurements(limit=100)
    # 3 измерения первого запуска + начальное измерение после перезапуска.
    assert measurements.count == 4
    assert [item.id for item in measurements.items] == sorted(item.id for item in measurements.items)
    assert restarted.state().sensors.soil_moisture == pytest.approx(55.0)  # среда стартует заново


def test_measurements_respect_interval_and_since_filter(system: PlantSystem, clock: FakeClock):
    assert system.get_measurements().count == 1
    run_ticks(system, clock, 1)
    assert system.get_measurements().count == 1
    run_ticks(system, clock, 1)
    assert system.get_measurements().count == 2
    run_ticks(system, clock, 4)
    measurements = system.get_measurements(limit=100)
    assert measurements.count == 4
    timestamps = [item.timestamp for item in measurements.items]
    assert timestamps == sorted(timestamps)

    last_timestamp = measurements.items[-1].timestamp
    assert system.get_measurements(since=last_timestamp).count == 1
    assert system.get_measurements(since=last_timestamp + timedelta(seconds=1)).count == 0
    assert system.get_measurements(limit=2).count == 2
    assert system.get_measurements(limit=2).items[0].id == measurements.items[-2].id

    # Во время полива это фиксируется в измерении.
    system.set_simulated_sensors(SensorSimulationUpdate(soil_moisture=20.0))
    run_ticks(system, clock, 2)
    assert system.get_measurements(limit=1).items[0].pump_on is True


def test_auto_climate_hysteresis(system: PlantSystem, clock: FakeClock):
    state = system.set_simulated_sensors(SensorSimulationUpdate(light=100.0))
    assert state.devices.grow_light.on is True
    assert state.devices.grow_light.auto_controlled is True

    # 300 лк находится между порогами 250 и 450 — лампа остаётся включённой.
    state = system.set_simulated_sensors(SensorSimulationUpdate(light=300.0))
    assert state.devices.grow_light.on is True

    state = system.set_simulated_sensors(SensorSimulationUpdate(light=500.0))
    assert state.devices.grow_light.on is False

    state = system.set_simulated_sensors(SensorSimulationUpdate(temperature=35.0))
    assert state.devices.fan.on is True
    state = system.set_simulated_sensors(SensorSimulationUpdate(temperature=26.0))
    assert state.devices.fan.on is True  # между порогами 24 и 28 — вентилятор не выключается
    state = system.set_simulated_sensors(SensorSimulationUpdate(temperature=20.0))
    assert state.devices.fan.on is False

    # Автоматика отражается на уровнях GPIO.
    system.set_simulated_sensors(SensorSimulationUpdate(light=100.0, temperature=35.0))
    gpio = {pin.pin: pin for pin in system.state().gpio}
    assert gpio[GROW_LIGHT_PIN].digital == 1
    assert gpio[FAN_PIN].digital == 1


def test_manual_devices_require_auto_climate_disabled(system: PlantSystem, clock: FakeClock):
    with pytest.raises(ConflictError):
        system.set_device("fan", True)
    with pytest.raises(ConflictError):
        system.set_device("pump", True)
    with pytest.raises(NotFoundError):
        system.set_device("laser", True)

    system.set_simulated_sensors(SensorSimulationUpdate(light=100.0, temperature=35.0))
    assert system.state().devices.grow_light.on is True
    assert system.state().devices.fan.on is True

    system.update_settings(SettingsUpdate(auto_climate_enabled=False))
    state = system.state()
    assert state.devices.grow_light.on is False
    assert state.devices.fan.on is False
    gpio = {pin.pin: pin for pin in state.gpio}
    assert gpio[GROW_LIGHT_PIN].digital == 0
    assert gpio[FAN_PIN].digital == 0

    state = system.set_device("grow_light", True)
    assert state.devices.grow_light.on is True
    state = system.set_device("fan", True)
    assert state.devices.fan.on is True

    # Обновление других настроек не сбрасывает ручное управление.
    system.update_settings(SettingsUpdate(moisture_low_threshold=30.0))
    assert system.state().devices.grow_light.on is True
    assert system.state().devices.fan.on is True

    # Возврат к автоматике: лампа и вентилятор выключаются по текущим показаниям.
    system.set_simulated_sensors(SensorSimulationUpdate(light=600.0, temperature=23.0))
    assert system.state().devices.grow_light.on is True  # пока автоклимат выключен, состояние ручное
    system.update_settings(SettingsUpdate(auto_climate_enabled=True))
    state = system.state()
    assert state.devices.grow_light.on is False
    assert state.devices.fan.on is False


def test_reset_simulation_stops_devices_and_restores_defaults(system: PlantSystem, clock: FakeClock):
    system.set_simulated_sensors(
        SensorSimulationUpdate(soil_moisture=20.0, temperature=35.0, light=100.0)
    )
    state = system.state()
    assert state.pump.on is True
    assert state.devices.fan.on is True
    assert state.devices.grow_light.on is True

    run_ticks(system, clock, 3)
    state = system.reset_simulation()
    assert state.sensors.soil_moisture == pytest.approx(55.0)
    assert state.sensors.temperature == pytest.approx(23.5)
    assert state.sensors.light == pytest.approx(650.0)
    assert state.pump.on is False
    assert state.devices.grow_light.on is False
    assert state.devices.fan.on is False
    assert state.auto.watering_phase == "idle"
    assert state.auto.cooldown_remaining_sec == 0.0
    assert state.auto.last_watering_end is None
    assert state.plant.overall == "ok"
    assert state.simulation.sim_time == "09:00"

    event = system.get_watering_events().items[0]
    assert event.stop_reason == "simulation_reset"
    assert event.status == "completed"

    run_ticks(system, clock, 10)
    state = system.state()
    assert state.pump.on is False
    assert state.devices.grow_light.on is False
    assert state.devices.fan.on is False


def test_restart_marks_active_watering_as_interrupted(
    system: PlantSystem, clock: FakeClock, config: AppConfig
):
    system.set_simulated_sensors(SensorSimulationUpdate(soil_moisture=20.0))
    run_ticks(system, clock, 2)
    assert system.state().pump.on is True

    restarted = PlantSystem(Database(config.db_path), config, clock=clock, rng=random.Random(1))
    state = restarted.state()
    assert state.pump.on is False

    event = restarted.get_watering_events().items[0]
    assert event.status == "interrupted"
    assert event.stop_reason == "server_restart"
    assert event.ended_at is not None
    assert event.duration_sec is None
    assert event.volume_ml is None


def test_gpio_snapshot_exposes_pins_and_log(system: PlantSystem, clock: FakeClock):
    snapshot = system.gpio_snapshot(log_limit=10)
    pins = {pin.name: pin for pin in snapshot.pins}
    assert set(pins) == {"soil_moisture", "temperature", "light", "pump", "grow_light", "fan"}
    assert pins["pump"].pin == PUMP_PIN
    assert pins["pump"].mode == "output"
    assert pins["soil_moisture"].mode == "input"
    assert pins["soil_moisture"].analog_raw == int(round(0.55 * 1023))

    system.set_simulated_sensors(SensorSimulationUpdate(soil_moisture=20.0))
    snapshot = system.gpio_snapshot(log_limit=50)
    pump_events = [entry for entry in snapshot.log if entry.name == "pump"]
    assert pump_events[-1].action == "write"
    assert pump_events[-1].value == "HIGH"
    assert len(snapshot.log) <= 50
