"""Pydantic-схемы запросов и ответов REST API."""

from __future__ import annotations

from datetime import datetime
from typing import Literal, Optional

from pydantic import BaseModel, ConfigDict, Field, StrictBool, model_validator


# --------------------------------------------------------------------------- настройки
class Settings(BaseModel):
    """Пользовательские настройки автоматики (хранятся в БД)."""

    model_config = ConfigDict(extra="forbid")

    auto_watering_enabled: bool = True
    moisture_low_threshold: float = Field(35.0, ge=0.0, le=100.0, description="Порог включения полива, %")
    moisture_high_threshold: float = Field(65.0, ge=0.0, le=100.0, description="Порог отключения полива, %")
    max_watering_duration_sec: int = Field(20, ge=5, le=60, description="Максимальная длительность одного автополива, с")
    watering_cooldown_sec: int = Field(20, ge=0, le=120, description="Пауза после полива перед новым автополивом, с")

    auto_climate_enabled: bool = True
    light_low_threshold: float = Field(250.0, ge=0.0, le=600.0, description="Включение фитолампы при освещённости ниже, лк")
    light_high_threshold: float = Field(450.0, ge=50.0, le=1000.0, description="Отключение фитолампы при освещённости выше, лк")
    temperature_low_threshold: float = Field(24.0, ge=15.0, le=30.0, description="Отключение вентилятора при температуре ниже, °C")
    temperature_high_threshold: float = Field(28.0, ge=20.0, le=40.0, description="Включение вентилятора при температуре выше, °C")

    @model_validator(mode="after")
    def _validate_ranges(self) -> "Settings":
        if self.moisture_low_threshold >= self.moisture_high_threshold:
            raise ValueError("Нижний порог влажности должен быть меньше верхнего")
        if self.light_low_threshold >= self.light_high_threshold:
            raise ValueError("Нижний порог освещённости должен быть меньше верхнего")
        if self.temperature_low_threshold >= self.temperature_high_threshold:
            raise ValueError("Нижний порог температуры должен быть меньше верхнего")
        return self


class SettingsUpdate(BaseModel):
    """Частичное обновление настроек: передаются только изменяемые поля."""

    model_config = ConfigDict(extra="forbid")

    auto_watering_enabled: Optional[StrictBool] = None
    moisture_low_threshold: Optional[float] = Field(None, ge=0.0, le=100.0)
    moisture_high_threshold: Optional[float] = Field(None, ge=0.0, le=100.0)
    max_watering_duration_sec: Optional[int] = Field(None, ge=5, le=60)
    watering_cooldown_sec: Optional[int] = Field(None, ge=0, le=120)

    auto_climate_enabled: Optional[StrictBool] = None
    light_low_threshold: Optional[float] = Field(None, ge=0.0, le=600.0)
    light_high_threshold: Optional[float] = Field(None, ge=50.0, le=1000.0)
    temperature_low_threshold: Optional[float] = Field(None, ge=15.0, le=30.0)
    temperature_high_threshold: Optional[float] = Field(None, ge=20.0, le=40.0)


# --------------------------------------------------------------------------- команды
class PumpCommand(BaseModel):
    model_config = ConfigDict(extra="forbid")

    action: Literal["on", "off"]
    duration_sec: Optional[int] = Field(None, ge=1, le=120, description="Длительность ручного полива, с (по умолчанию 10)")


class DeviceCommand(BaseModel):
    model_config = ConfigDict(extra="forbid")

    on: StrictBool


class SensorSimulationUpdate(BaseModel):
    """Изменение текущих показаний виртуальных датчиков для демонстрации."""

    model_config = ConfigDict(extra="forbid")

    soil_moisture: Optional[float] = Field(None, ge=0.0, le=100.0)
    temperature: Optional[float] = Field(None, ge=-10.0, le=50.0)
    light: Optional[float] = Field(None, ge=0.0, le=2000.0)

    @model_validator(mode="after")
    def _at_least_one(self) -> "SensorSimulationUpdate":
        if self.soil_moisture is None and self.temperature is None and self.light is None:
            raise ValueError("Укажите хотя бы одно показание датчика")
        return self


# --------------------------------------------------------------------------- состояние
class SensorReading(BaseModel):
    soil_moisture: float
    temperature: float
    light: float
    timestamp: datetime


class PumpState(BaseModel):
    on: bool
    source: Optional[Literal["auto", "manual"]] = None
    elapsed_sec: float = 0.0
    remaining_sec: Optional[float] = None
    duration_limit_sec: Optional[float] = None
    flow_ml_per_sec: float
    started_at: Optional[datetime] = None


class DeviceState(BaseModel):
    on: bool
    pin: int
    auto_controlled: bool


class DevicesState(BaseModel):
    pump: DeviceState
    grow_light: DeviceState
    fan: DeviceState


class AutoState(BaseModel):
    watering_enabled: bool
    climate_enabled: bool
    watering_phase: Literal["idle", "watering", "cooldown"]
    cooldown_remaining_sec: float
    last_watering_end: Optional[datetime] = None


class PlantStatus(BaseModel):
    overall: Literal["ok", "attention", "watering"]
    moisture: Literal["dry", "optimal", "wet"]
    temperature: Literal["cold", "comfortable", "hot"]
    light: Literal["low", "optimal", "excess"]


class SimulationInfo(BaseModel):
    sim_time: str
    day_period: Literal["day", "night"]
    tick_interval_sec: float
    measurement_interval_sec: float
    moisture_gain_per_sec: float
    pump_flow_ml_per_sec: float


class GpioPinState(BaseModel):
    pin: int
    name: str
    mode: str
    digital: int
    analog: float
    analog_raw: int
    pwm_duty: float
    pwm_frequency_hz: float
    last_changed: datetime


class GpioLogEntry(BaseModel):
    timestamp: datetime
    pin: int
    name: str
    action: str
    value: str


class GpioSnapshot(BaseModel):
    pins: list[GpioPinState]
    log: list[GpioLogEntry]


class SystemState(BaseModel):
    timestamp: datetime
    sensors: SensorReading
    pump: PumpState
    devices: DevicesState
    auto: AutoState
    plant: PlantStatus
    settings: Settings
    simulation: SimulationInfo
    gpio: list[GpioPinState]


# --------------------------------------------------------------------------- история
class Measurement(BaseModel):
    id: int
    timestamp: datetime
    soil_moisture: float
    temperature: float
    light: float
    pump_on: bool
    grow_light_on: bool
    fan_on: bool


class MeasurementList(BaseModel):
    items: list[Measurement]
    count: int


class WateringEvent(BaseModel):
    id: int
    started_at: datetime
    ended_at: Optional[datetime] = None
    duration_sec: Optional[float] = None
    trigger: Literal["auto", "manual"]
    status: Literal["active", "completed", "interrupted"]
    stop_reason: Optional[str] = None
    moisture_before: float
    moisture_after: Optional[float] = None
    volume_ml: Optional[float] = None
    max_duration_sec: Optional[float] = None


class WateringEventList(BaseModel):
    items: list[WateringEvent]
    count: int


class HealthResponse(BaseModel):
    status: Literal["ok"] = "ok"
    service: str = "PlantCare API"
    version: str
    api_version: str = "v1"
    server_time: datetime
    uptime_sec: float
    simulation_task_enabled: bool
