"""Ядро системы: связывает GPIO, датчики, модель, автоматику и хранилище.

Здесь реализованы алгоритмы автоматического полива (гистерезис + пауза +
ограничение длительности) и автоматического климат-контроля (фитолампа и
вентилятор), а также ручное управление исполнительными устройствами.
"""

from __future__ import annotations

from dataclasses import asdict
from datetime import datetime
import logging
import random
import threading
import time
from typing import Optional

from pydantic import ValidationError

from . import __version__
from .config import AppConfig
from .database import Database
from .errors import ConflictError, DomainValidationError, NotFoundError
from .gpio import VirtualGPIO
from .hardware import (
    FAN_PIN,
    GROW_LIGHT_PIN,
    PUMP_PIN,
    Fan,
    GrowLight,
    LightSensor,
    Pump,
    SoilMoistureSensor,
    TemperatureSensor,
)
from .models import (
    AutoState,
    DeviceState,
    DevicesState,
    GpioLogEntry,
    GpioPinState,
    GpioSnapshot,
    HealthResponse,
    Measurement,
    MeasurementList,
    PlantStatus,
    PumpState,
    SensorReading,
    SensorSimulationUpdate,
    Settings,
    SettingsUpdate,
    SimulationInfo,
    SystemState,
    WateringEvent,
    WateringEventList,
)
from .simulation import MOISTURE_GAIN_PER_SEC, PlantSimulator
from .utils import ensure_utc, iso_utc, utcnow

logger = logging.getLogger("plantcare.system")

MANUAL_PUMP_DEFAULT_SEC = 10
MANUAL_PUMP_MAX_SEC = 120
MEASUREMENT_RETENTION = 20000


class PlantSystem:
    """Потокобезопасная система автоматизированного ухода за растением."""

    def __init__(
        self,
        db: Database,
        config: AppConfig,
        *,
        clock=utcnow,
        rng: Optional[random.Random] = None,
    ) -> None:
        self.db = db
        self.config = config
        self._clock = clock
        self._lock = threading.RLock()
        now = self._clock()
        self.started_at = now
        self._started_monotonic = time.monotonic()

        # --- программный GPIO и подключённые к нему устройства ---
        self.gpio = VirtualGPIO(clock=clock)
        self.soil = SoilMoistureSensor(self.gpio)
        self.temperature = TemperatureSensor(self.gpio)
        self.light = LightSensor(self.gpio)
        self.pump_hw = Pump(self.gpio)
        self.grow_light_hw = GrowLight(self.gpio)
        self.fan_hw = Fan(self.gpio)
        self.simulator = PlantSimulator(
            self.gpio,
            self.soil,
            self.temperature,
            self.light,
            self.pump_hw,
            self.grow_light_hw,
            self.fan_hw,
            clock=clock,
            rng=rng,
        )

        # --- настройки из БД (или значения по умолчанию) ---
        self.settings = Settings()
        raw_settings = self.db.load_settings()
        if raw_settings is not None:
            try:
                self.settings = Settings.model_validate(raw_settings)
            except ValidationError as exc:
                logger.warning("Сохранённые настройки некорректны, используются значения по умолчанию: %s", exc)

        # --- состояние насоса и автоматики ---
        self._sim_time = 0.0
        self._pump_source: Optional[str] = None
        self._pump_started_at: Optional[datetime] = None
        self._pump_elapsed = 0.0
        self._pump_limit = 0.0
        self._pump_moisture_before = 0.0
        self._pump_event_id: Optional[int] = None
        self._last_watering_end_sim: Optional[float] = None
        self._last_watering_end_at: Optional[datetime] = None
        self._time_since_measurement = 0.0
        self._measurements_since_prune = 0

        # После аварийного завершения незакрытые поливы помечаются прерванными.
        recovered = self.db.recover_active_events(iso_utc(now))
        if recovered:
            logger.info("Помечено прерванных поливов после перезапуска: %s", recovered)

        # Первое измерение фиксируется сразу при старте.
        self._record_measurement(now)

    # ================================================================== измерения и шаг модели
    def _read_sensors(self, now: datetime) -> SensorReading:
        return SensorReading(
            soil_moisture=self.soil.read(),
            temperature=self.temperature.read(),
            light=self.light.read(),
            timestamp=now,
        )

    def _record_measurement(self, now: datetime) -> None:
        reading = self._read_sensors(now)
        self.db.add_measurement(
            timestamp=iso_utc(now),
            soil_moisture=reading.soil_moisture,
            temperature=reading.temperature,
            light=reading.light,
            pump_on=self.pump_hw.is_on,
            grow_light_on=self.grow_light_hw.is_on,
            fan_on=self.fan_hw.is_on,
        )
        self._time_since_measurement = 0.0

    def tick(self, dt: Optional[float] = None, now: Optional[datetime] = None) -> SystemState:
        """Один шаг симуляции: физика → автоматика → измерение → снимок состояния."""
        with self._lock:
            step = self.config.tick_interval_sec if dt is None else float(dt)
            now = now or self._clock()
            if step <= 0:
                return self._build_state(now)

            self._sim_time += step

            # 1. Физическая модель использует состояние устройств на начало шага.
            self.simulator.tick(
                step,
                pump_on=self.pump_hw.is_on,
                grow_light_on=self.grow_light_hw.is_on,
                fan_on=self.fan_hw.is_on,
            )

            # 2. Завершение активного полива по таймеру или достижению цели.
            stopped_this_tick = False
            if self.pump_hw.is_on:
                self._pump_elapsed += step
                stopped_this_tick = self._check_pump_stop(now)

            # 3. Запуск/остановка автоматики по новым показаниям датчиков.
            self._apply_automation(now, allow_start=not stopped_this_tick)

            # 4. Периодическая запись показаний в историю.
            self._time_since_measurement += step
            if self._time_since_measurement + 1e-9 >= self.config.measurement_interval_sec:
                self._record_measurement(now)
                self._measurements_since_prune += 1
                if self._measurements_since_prune >= 1000:
                    self.db.prune_measurements(MEASUREMENT_RETENTION)
                    self._measurements_since_prune = 0

            return self._build_state(now)

    # ================================================================== насос и автоматика
    def _cooldown_elapsed(self) -> float:
        if self._last_watering_end_sim is None:
            return float("inf")
        return self._sim_time - self._last_watering_end_sim

    def _cooldown_remaining(self) -> float:
        if self._last_watering_end_sim is None:
            return 0.0
        remaining = self.settings.watering_cooldown_sec - (self._sim_time - self._last_watering_end_sim)
        return max(0.0, float(remaining))

    def _cooldown_ok(self) -> bool:
        return self._cooldown_elapsed() + 1e-9 >= float(self.settings.watering_cooldown_sec)

    def _check_pump_stop(self, now: datetime) -> bool:
        """Проверить условия остановки работающего насоса. Возвращает True при остановке."""
        if not self.pump_hw.is_on:
            return False
        moisture = self.soil.read()
        if self._pump_source == "auto":
            # Основной критерий — достижение верхнего порога влажности.
            if moisture >= self.settings.moisture_high_threshold:
                self._stop_pump("target_reached", now)
                return True
            # Защита от перелива: ограничение длительности одного цикла.
            if self._pump_elapsed + 1e-9 >= self._pump_limit:
                self._stop_pump("max_duration", now)
                return True
        else:
            # Ручной полив завершается по таймеру.
            if self._pump_elapsed + 1e-9 >= self._pump_limit:
                self._stop_pump("manual_timer", now)
                return True
        return False

    def _apply_automation(self, now: datetime, *, allow_start: bool = True) -> None:
        """Алгоритмы автоматического полива и климат-контроля."""
        s = self.settings

        # --- Автополив: остановка, если режим выключен или цель достигнута ---
        if self.pump_hw.is_on and self._pump_source == "auto":
            if not s.auto_watering_enabled:
                self._stop_pump("auto_disabled", now)
            elif self.soil.read() >= s.moisture_high_threshold:
                self._stop_pump("target_reached", now)

        # --- Автополив: запуск с гистерезисом и паузой после предыдущего полива ---
        moisture = self.soil.read()
        if (
            allow_start
            and s.auto_watering_enabled
            and not self.pump_hw.is_on
            and moisture < s.moisture_low_threshold
            and self._cooldown_ok()
        ):
            self._start_pump("auto", s.max_watering_duration_sec, now)

        # --- Автоклимат: фитолампа и вентилятор с гистерезисом ---
        if s.auto_climate_enabled:
            light = self.light.read()
            if not self.grow_light_hw.is_on and light < s.light_low_threshold:
                self.grow_light_hw.on()
                logger.info("Grow light ON (light=%.1f lx < %.1f lx)", light, s.light_low_threshold)
            elif self.grow_light_hw.is_on and light > s.light_high_threshold:
                self.grow_light_hw.off()
                logger.info("Grow light OFF (light=%.1f lx > %.1f lx)", light, s.light_high_threshold)

            temperature = self.temperature.read()
            if not self.fan_hw.is_on and temperature > s.temperature_high_threshold:
                self.fan_hw.on()
                logger.info("Fan ON (temperature=%.2f °C > %.2f °C)", temperature, s.temperature_high_threshold)
            elif self.fan_hw.is_on and temperature < s.temperature_low_threshold:
                self.fan_hw.off()
                logger.info("Fan OFF (temperature=%.2f °C < %.2f °C)", temperature, s.temperature_low_threshold)

    def _start_pump(self, source: str, limit_sec: float, now: datetime) -> None:
        limit = float(limit_sec)
        moisture_before = self.soil.read()
        self.pump_hw.on()
        self._pump_source = source
        self._pump_started_at = now
        self._pump_elapsed = 0.0
        self._pump_limit = limit
        self._pump_moisture_before = moisture_before
        self._pump_event_id = self.db.start_watering_event(
            started_at=iso_utc(now),
            trigger=source,
            moisture_before=moisture_before,
            max_duration_sec=limit,
        )
        logger.info(
            "Pump ON: source=%s, limit=%.1f s, moisture=%.2f%%",
            source,
            limit,
            moisture_before,
        )

    def _stop_pump(self, reason: str, now: datetime) -> None:
        if not self.pump_hw.is_on:
            return
        self.pump_hw.off()
        duration = round(self._pump_elapsed, 3)
        moisture_after = self.soil.read()
        volume_ml = round(Pump.FLOW_ML_PER_SEC * self._pump_elapsed, 1)
        if self._pump_event_id is not None:
            self.db.finish_watering_event(
                self._pump_event_id,
                ended_at=iso_utc(now),
                duration_sec=duration,
                status="completed",
                stop_reason=reason,
                moisture_after=moisture_after,
                volume_ml=volume_ml,
            )
        self._last_watering_end_sim = self._sim_time
        self._last_watering_end_at = now
        logger.info(
            "Pump OFF: reason=%s, duration=%.2f s, moisture=%.2f%%, volume=%.0f ml",
            reason,
            duration,
            moisture_after,
            volume_ml,
        )
        self._pump_source = None
        self._pump_started_at = None
        self._pump_elapsed = 0.0
        self._pump_limit = 0.0
        self._pump_moisture_before = 0.0
        self._pump_event_id = None

    # ================================================================== команды API
    def manual_pump_on(self, duration_sec: Optional[int] = None, now: Optional[datetime] = None) -> SystemState:
        with self._lock:
            if self.pump_hw.is_on:
                source = "автоматически" if self._pump_source == "auto" else "вручную"
                raise ConflictError(f"Насос уже работает ({source}). Сначала остановите текущий полив.")
            duration = MANUAL_PUMP_DEFAULT_SEC if duration_sec is None else int(duration_sec)
            duration = max(1, min(MANUAL_PUMP_MAX_SEC, duration))
            now = now or self._clock()
            self._start_pump("manual", duration, now)
            return self._build_state(now)

    def manual_pump_off(self, now: Optional[datetime] = None) -> SystemState:
        with self._lock:
            now = now or self._clock()
            if self.pump_hw.is_on:
                self._stop_pump("manual_stop", now)
            return self._build_state(now)

    def set_device(self, device: str, on: bool, now: Optional[datetime] = None) -> SystemState:
        with self._lock:
            if device == "pump":
                raise ConflictError("Для управления насосом используйте команду полива POST /api/v1/pump")
            if device not in {"grow_light", "fan"}:
                raise NotFoundError(f"Устройство '{device}' не найдено")
            if self.settings.auto_climate_enabled:
                raise ConflictError(
                    "Устройство управляется автоматикой. Отключите автоклимат (auto_climate_enabled=false), "
                    "чтобы управлять им вручную."
                )
            now = now or self._clock()
            if device == "grow_light":
                self.grow_light_hw.set(on)
            else:
                self.fan_hw.set(on)
            return self._build_state(now)

    def update_settings(self, patch: SettingsUpdate, now: Optional[datetime] = None) -> Settings:
        with self._lock:
            now = now or self._clock()
            old = self.settings
            merged = old.model_dump()
            merged.update(patch.model_dump(exclude_unset=True, exclude_none=True))
            try:
                new = Settings.model_validate(merged)
            except ValidationError as exc:
                raise DomainValidationError(self._format_validation_error(exc)) from exc

            self.settings = new
            self.db.save_settings(new.model_dump(), iso_utc(now))

            # При отключении автоклимата исполнительные устройства выключаются,
            # чтобы дальше ими можно было управлять только вручную.
            if old.auto_climate_enabled and not new.auto_climate_enabled:
                if self.grow_light_hw.is_on:
                    self.grow_light_hw.off()
                if self.fan_hw.is_on:
                    self.fan_hw.off()

            # Новые пороги/режимы применяются сразу, не дожидаясь следующего шага.
            self._apply_automation(now)
            return self.settings

    def set_simulated_sensors(self, update: SensorSimulationUpdate, now: Optional[datetime] = None) -> SystemState:
        """Изменить текущие показания виртуальных датчиков (демонстрация)."""
        with self._lock:
            now = now or self._clock()
            self.simulator.set_environment(
                soil_moisture=update.soil_moisture,
                temperature=update.temperature,
                light=update.light,
            )
            # Реакция автоматики должна быть видна сразу.
            self._apply_automation(now)
            return self._build_state(now)

    def reset_simulation(self, now: Optional[datetime] = None) -> SystemState:
        """Сбросить виртуальную среду к начальным значениям и остановить устройства."""
        with self._lock:
            now = now or self._clock()
            if self.pump_hw.is_on:
                self._stop_pump("simulation_reset", now)
            self.grow_light_hw.off()
            self.fan_hw.off()
            self.simulator.reset()
            self._last_watering_end_sim = None
            self._last_watering_end_at = None
            self._apply_automation(now)
            self._record_measurement(now)
            return self._build_state(now)

    def shutdown(self) -> None:
        """Аккуратно остановить насос при завершении работы приложения."""
        with self._lock:
            if self.pump_hw.is_on:
                self._stop_pump("shutdown", self._clock())

    # ================================================================== снимки и запросы
    def _plant_status(self, sensors: SensorReading, pump_on: bool) -> PlantStatus:
        s = self.settings
        if sensors.soil_moisture < s.moisture_low_threshold:
            moisture = "dry"
        elif sensors.soil_moisture > min(100.0, s.moisture_high_threshold + 5.0):
            moisture = "wet"
        else:
            moisture = "optimal"

        if sensors.temperature < 18.0:
            temperature = "cold"
        elif sensors.temperature > s.temperature_high_threshold:
            temperature = "hot"
        else:
            temperature = "comfortable"

        if sensors.light < s.light_low_threshold:
            light = "low"
        elif sensors.light > 1200.0:
            light = "excess"
        else:
            light = "optimal"

        if pump_on:
            overall = "watering"
        elif moisture == "dry" or moisture == "wet" or temperature in {"cold", "hot"} or light in {"low", "excess"}:
            overall = "attention"
        else:
            overall = "ok"

        return PlantStatus(overall=overall, moisture=moisture, temperature=temperature, light=light)

    def _build_state(self, now: datetime) -> SystemState:
        sensors = self._read_sensors(now)
        s = self.settings
        pump_on = self.pump_hw.is_on
        pump_source = self._pump_source if pump_on else None
        remaining = max(0.0, self._pump_limit - self._pump_elapsed) if pump_on else None
        pump_state = PumpState(
            on=pump_on,
            source=pump_source,  # type: ignore[arg-type]
            elapsed_sec=round(self._pump_elapsed, 2) if pump_on else 0.0,
            remaining_sec=round(remaining, 2) if remaining is not None else None,
            duration_limit_sec=round(self._pump_limit, 2) if pump_on else None,
            flow_ml_per_sec=Pump.FLOW_ML_PER_SEC,
            started_at=self._pump_started_at if pump_on else None,
        )
        devices = DevicesState(
            pump=DeviceState(on=pump_on, pin=PUMP_PIN, auto_controlled=s.auto_watering_enabled),
            grow_light=DeviceState(on=self.grow_light_hw.is_on, pin=GROW_LIGHT_PIN, auto_controlled=s.auto_climate_enabled),
            fan=DeviceState(on=self.fan_hw.is_on, pin=FAN_PIN, auto_controlled=s.auto_climate_enabled),
        )
        cooldown_remaining = round(self._cooldown_remaining(), 2)
        if pump_on:
            phase = "watering"
        elif s.auto_watering_enabled and sensors.soil_moisture < s.moisture_low_threshold and cooldown_remaining > 0:
            phase = "cooldown"
        else:
            phase = "idle"
        auto_state = AutoState(
            watering_enabled=s.auto_watering_enabled,
            climate_enabled=s.auto_climate_enabled,
            watering_phase=phase,  # type: ignore[arg-type]
            cooldown_remaining_sec=cooldown_remaining,
            last_watering_end=self._last_watering_end_at,
        )
        simulation = SimulationInfo(
            sim_time=self.simulator.sim_time_label,
            day_period=self.simulator.day_period,  # type: ignore[arg-type]
            tick_interval_sec=self.config.tick_interval_sec,
            measurement_interval_sec=self.config.measurement_interval_sec,
            moisture_gain_per_sec=MOISTURE_GAIN_PER_SEC,
            pump_flow_ml_per_sec=Pump.FLOW_ML_PER_SEC,
        )
        gpio_pins = [GpioPinState(**asdict(pin)) for pin in self.gpio.read_all()]
        return SystemState(
            timestamp=now,
            sensors=sensors,
            pump=pump_state,
            devices=devices,
            auto=auto_state,
            plant=self._plant_status(sensors, pump_on),
            settings=s.model_copy(deep=True),
            simulation=simulation,
            gpio=gpio_pins,
        )

    def state(self, now: Optional[datetime] = None) -> SystemState:
        with self._lock:
            return self._build_state(now or self._clock())

    def get_settings(self) -> Settings:
        with self._lock:
            return self.settings.model_copy(deep=True)

    def gpio_snapshot(self, log_limit: int = 100) -> GpioSnapshot:
        with self._lock:
            pins = [GpioPinState(**asdict(pin)) for pin in self.gpio.read_all()]
            log = [GpioLogEntry(**asdict(entry)) for entry in self.gpio.log(log_limit)]
            return GpioSnapshot(pins=pins, log=log)

    def get_measurements(self, limit: int = 100, since: Optional[datetime] = None) -> MeasurementList:
        since_iso = iso_utc(ensure_utc(since)) if since is not None else None
        rows = self.db.list_measurements(limit=limit, since=since_iso)
        items = [Measurement.model_validate(row) for row in rows]
        return MeasurementList(items=items, count=len(items))

    def get_watering_events(self, limit: int = 50) -> WateringEventList:
        rows = self.db.list_watering_events(limit=limit)
        items = [WateringEvent.model_validate(row) for row in rows]
        return WateringEventList(items=items, count=len(items))

    def health(self) -> HealthResponse:
        return HealthResponse(
            version=__version__,
            server_time=self._clock(),
            uptime_sec=round(max(0.0, time.monotonic() - self._started_monotonic), 2),
            simulation_task_enabled=self.config.simulation_task_enabled,
        )

    @staticmethod
    def _format_validation_error(exc: ValidationError) -> str:
        messages: list[str] = []
        for error in exc.errors():
            message = str(error.get("msg", "Некорректное значение")).removeprefix("Value error, ")
            location = error.get("loc") or ()
            if location and not message.startswith(("Нижний", "Верхний")):
                message = f"{'.'.join(str(part) for part in location)}: {message}"
            messages.append(message)
        return "; ".join(messages) or "Некорректные настройки"
