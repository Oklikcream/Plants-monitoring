"""Виртуальные датчики и исполнительные устройства поверх программного GPIO."""

from __future__ import annotations

from .gpio import VirtualGPIO
from .utils import clamp

# Логическая схема подключения (номера виртуальных пинов).
SOIL_MOISTURE_PIN = 0   # ADC0: датчик влажности почвы, 0…100 %
TEMPERATURE_PIN = 1     # ADC1: датчик температуры, -10…+50 °C
LIGHT_PIN = 2           # ADC2: датчик освещённости, 0…2000 лк
PUMP_PIN = 17           # цифровой выход: реле насоса полива
GROW_LIGHT_PIN = 27     # цифровой выход: реле фитолампы
FAN_PIN = 22            # цифровой выход: реле вентилятора


class AnalogSensor:
    """Аналоговый датчик: физическая величина ↔ сигнал АЦП на виртуальном GPIO."""

    def __init__(
        self,
        gpio: VirtualGPIO,
        pin: int,
        name: str,
        min_value: float,
        max_value: float,
        unit: str,
        initial: float,
    ) -> None:
        if max_value <= min_value:
            raise ValueError("max_value должен быть больше min_value")
        self.gpio = gpio
        self.pin = pin
        self.name = name
        self.min_value = float(min_value)
        self.max_value = float(max_value)
        self.unit = unit
        self.gpio.setup_input(pin, name)
        self.write_physical(initial)

    def write_physical(self, value: float) -> None:
        """Задать физическую величину, которую «измеряет» датчик."""
        bounded = clamp(float(value), self.min_value, self.max_value)
        normalized = (bounded - self.min_value) / (self.max_value - self.min_value)
        self.gpio.analog_write(self.pin, normalized)

    def read(self) -> float:
        """Прочитать показание датчика через АЦП виртуального GPIO."""
        normalized = self.gpio.analog_read(self.pin)
        value = self.min_value + normalized * (self.max_value - self.min_value)
        return round(value, 2)

    def raw(self) -> int:
        return self.gpio.analog_read_raw(self.pin)


class SoilMoistureSensor(AnalogSensor):
    def __init__(self, gpio: VirtualGPIO, pin: int = SOIL_MOISTURE_PIN, initial: float = 55.0) -> None:
        super().__init__(gpio, pin, "soil_moisture", 0.0, 100.0, "%", initial)


class TemperatureSensor(AnalogSensor):
    def __init__(self, gpio: VirtualGPIO, pin: int = TEMPERATURE_PIN, initial: float = 23.5) -> None:
        super().__init__(gpio, pin, "temperature", -10.0, 50.0, "°C", initial)


class LightSensor(AnalogSensor):
    def __init__(self, gpio: VirtualGPIO, pin: int = LIGHT_PIN, initial: float = 650.0) -> None:
        super().__init__(gpio, pin, "light", 0.0, 2000.0, "lx", initial)


class RelayActuator:
    """Исполнительное устройство, включаемое цифровым выходом GPIO (active-high)."""

    def __init__(self, gpio: VirtualGPIO, pin: int, name: str) -> None:
        self.gpio = gpio
        self.pin = pin
        self.name = name
        self.gpio.setup_output(pin, name, initial=False)

    @property
    def is_on(self) -> bool:
        return self.gpio.digital_read(self.pin)

    def set(self, on: bool) -> bool:
        self.gpio.digital_write(self.pin, bool(on))
        return self.is_on

    def on(self) -> bool:
        return self.set(True)

    def off(self) -> bool:
        return self.set(False)


class Pump(RelayActuator):
    """Виртуальный насос полива."""

    FLOW_ML_PER_SEC = 40.0

    def __init__(self, gpio: VirtualGPIO, pin: int = PUMP_PIN) -> None:
        super().__init__(gpio, pin, "pump")


class GrowLight(RelayActuator):
    def __init__(self, gpio: VirtualGPIO, pin: int = GROW_LIGHT_PIN) -> None:
        super().__init__(gpio, pin, "grow_light")


class Fan(RelayActuator):
    def __init__(self, gpio: VirtualGPIO, pin: int = FAN_PIN) -> None:
        super().__init__(gpio, pin, "fan")
