"""Физическая модель виртуальной теплицы.

Модель непрерывно изменяет показания датчиков влажности почвы, температуры и
освещённости. Она учитывает время суток, работу насоса, фитолампы и
вентилятора, а также небольшой шум измерений. Значения записываются в
виртуальные датчики через АЦП программного GPIO.
"""

from __future__ import annotations

from datetime import datetime
import math
import random
from typing import Callable, Optional

from .gpio import VirtualGPIO
from .hardware import Fan, GrowLight, LightSensor, Pump, SoilMoistureSensor, TemperatureSensor
from .utils import clamp, utcnow

# Прирост влажности почвы при работающем насосе, %/с.
# При расходе 40 мл/с это соответствует примерно 16 мл воды на 1 % влажности.
MOISTURE_GAIN_PER_SEC = 2.5
# Добавка к освещённости от фитолампы, лк.
GROW_LIGHT_LUX = 300.0
# Постоянные времени изменения освещённости и температуры, с.
LIGHT_TAU_SEC = 6.0
TEMPERATURE_TAU_SEC = 90.0
FAN_TEMPERATURE_TAU_SEC = 20.0

INITIAL_SIM_MINUTES = 9 * 60.0  # виртуальные часы стартуют с 09:00
INITIAL_MOISTURE = 55.0
INITIAL_TEMPERATURE = 23.5
INITIAL_LIGHT = 650.0


class PlantSimulator:
    """Пошаговая модель окружающей среды и трёх виртуальных датчиков."""

    def __init__(
        self,
        gpio: VirtualGPIO,
        soil: SoilMoistureSensor,
        temperature: TemperatureSensor,
        light: LightSensor,
        pump: Pump,
        grow_light: GrowLight,
        fan: Fan,
        clock: Callable[[], datetime] = utcnow,
        rng: Optional[random.Random] = None,
    ) -> None:
        self.gpio = gpio
        self.soil = soil
        self.temperature = temperature
        self.light = light
        self.pump = pump
        self.grow_light = grow_light
        self.fan = fan
        self._clock = clock
        self._rng = rng or random.Random()
        self.sim_minutes = INITIAL_SIM_MINUTES
        self.reset()

    # ------------------------------------------------------------------ состояние
    def reset(self) -> None:
        """Вернуть модельное время и показания датчиков к начальным значениям."""
        self.sim_minutes = INITIAL_SIM_MINUTES
        self.soil.write_physical(INITIAL_MOISTURE)
        self.temperature.write_physical(INITIAL_TEMPERATURE)
        self.light.write_physical(INITIAL_LIGHT)

    def set_environment(
        self,
        *,
        soil_moisture: Optional[float] = None,
        temperature: Optional[float] = None,
        light: Optional[float] = None,
    ) -> None:
        """Принудительно изменить текущие показания датчиков (для демонстрации)."""
        if soil_moisture is not None:
            self.soil.write_physical(soil_moisture)
        if temperature is not None:
            self.temperature.write_physical(temperature)
        if light is not None:
            self.light.write_physical(light)

    def daylight_factor(self) -> float:
        """Доля дневного света (0 ночью … 1 в полдень) для виртуальных часов."""
        minutes = self.sim_minutes
        if minutes < 360.0 or minutes > 1080.0:
            return 0.0
        return max(0.0, math.sin(math.pi * (minutes - 360.0) / 720.0))

    def environment_temperature(self) -> float:
        """Целевая температура воздуха: 21 °C ночью … 26 °C в полдень."""
        return 21.0 + 5.0 * self.daylight_factor()

    @property
    def sim_time_label(self) -> str:
        total = int(self.sim_minutes) % (24 * 60)
        return f"{total // 60:02d}:{total % 60:02d}"

    @property
    def day_period(self) -> str:
        return "day" if 360.0 <= self.sim_minutes < 1080.0 else "night"

    # ------------------------------------------------------------------ шаг модели
    def evaporation_rate(self, temperature: float, light: float, fan_on: bool) -> float:
        """Скорость испарения влаги из почвы, %/с."""
        rate = 0.005 + 0.00025 * max(temperature, 0.0) + 0.000006 * max(light, 0.0)
        return rate * (1.10 if fan_on else 1.0)

    def tick(self, dt: float, *, pump_on: bool, grow_light_on: bool, fan_on: bool) -> None:
        """Продвинуть модель на ``dt`` секунд и обновить датчики."""
        if dt <= 0:
            return

        # 1. Виртуальное время и текущие показания датчиков (через GPIO/АЦП).
        self.sim_minutes = (self.sim_minutes + dt / 60.0) % (24.0 * 60.0)
        moisture = self.soil.read()
        temperature = self.temperature.read()
        light = self.light.read()
        daylight = self.daylight_factor()
        sqrt_dt = math.sqrt(dt)

        # 2. Влажность почвы: испарение + приток воды от насоса.
        evap = self.evaporation_rate(temperature, light, fan_on)
        moisture += (MOISTURE_GAIN_PER_SEC if pump_on else 0.0) * dt - evap * dt
        moisture += self._rng.gauss(0.0, 0.01 * sqrt_dt)

        # 3. Освещённость: суточный цикл + вклад фитолампы.
        target_light = 850.0 * daylight + (GROW_LIGHT_LUX if grow_light_on else 0.0)
        light += (target_light - light) * (1.0 - math.exp(-dt / LIGHT_TAU_SEC))
        light += self._rng.gauss(0.0, 2.0 * sqrt_dt)

        # 4. Температура: стремится к температуре среды; лампа греет, вентилятор охлаждает.
        target_temperature = self.environment_temperature() + (1.0 if grow_light_on else 0.0)
        tau = FAN_TEMPERATURE_TAU_SEC if fan_on else TEMPERATURE_TAU_SEC
        temperature += (target_temperature - temperature) * (1.0 - math.exp(-dt / tau))
        temperature += self._rng.gauss(0.0, 0.03 * sqrt_dt)

        # 5. Ограничения диапазонов датчиков и запись в АЦП.
        self.soil.write_physical(clamp(moisture, 0.0, 100.0))
        self.temperature.write_physical(clamp(temperature, -10.0, 50.0))
        self.light.write_physical(clamp(light, 0.0, 2000.0))
