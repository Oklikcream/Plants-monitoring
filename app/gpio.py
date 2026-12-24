"""Программная эмуляция GPIO.

Модуль не обращается к реальному оборудованию: каждый пин существует только в
памяти процесса и ведёт себя как типичный GPIO-вывод (digital input/output,
PWM) либо как вход АЦП (нормализованный сигнал 0…1 и 10-битный код 0…1023).

Виртуальные датчики подключены к аналоговым входам, а насос, лампа и
вентилятор — к цифровым выходам. Благодаря этому логика управления не знает,
что работает с эмуляцией, и в дальнейшем может быть перенесена на реальный
Linux-компьютер (Raspberry Pi и т. п.) заменой этого модуля.
"""

from __future__ import annotations

from collections import deque
from dataclasses import dataclass
from datetime import datetime
from enum import Enum
import threading
from typing import Callable, Deque

from .utils import clamp, utcnow


class GPIOMode(str, Enum):
    INPUT = "input"
    OUTPUT = "output"
    PWM = "pwm"


class GPIOError(RuntimeError):
    """Ошибка работы с виртуальным GPIO (пин не настроен, неверный режим и т. п.)."""


@dataclass
class _VirtualPin:
    number: int
    name: str
    mode: GPIOMode
    digital: int = 0
    analog: float = 0.0
    pwm_duty: float = 0.0
    pwm_frequency_hz: float = 1000.0
    last_changed: datetime | None = None


@dataclass(frozen=True)
class GPIOPinState:
    """Снимок состояния одного пина."""

    pin: int
    name: str
    mode: str
    digital: int
    analog: float
    analog_raw: int
    pwm_duty: float
    pwm_frequency_hz: float
    last_changed: datetime


@dataclass(frozen=True)
class GPIOLogEntry:
    """Запись журнала операций с GPIO."""

    timestamp: datetime
    pin: int
    name: str
    action: str
    value: str


class VirtualGPIO:
    """Потокобезопасная шина виртуальных GPIO-пинов."""

    ADC_MAX = 1023
    LOG_CAPACITY = 1000

    def __init__(self, clock: Callable[[], datetime] = utcnow) -> None:
        self._clock = clock
        self._lock = threading.RLock()
        self._pins: dict[int, _VirtualPin] = {}
        self._log: Deque[GPIOLogEntry] = deque(maxlen=self.LOG_CAPACITY)
        self._listeners: list[Callable[[GPIOLogEntry], None]] = []

    # ------------------------------------------------------------------ настройка
    def _register(self, pin: int, name: str, mode: GPIOMode) -> _VirtualPin:
        if pin in self._pins:
            raise GPIOError(f"Пин {pin} уже сконфигурирован")
        if not name:
            raise GPIOError("Имя пина не может быть пустым")
        state = _VirtualPin(number=pin, name=name, mode=mode, last_changed=self._clock())
        self._pins[pin] = state
        self._append_log(state, "setup", mode.value)
        return state

    def setup_input(self, pin: int, name: str, initial: float = 0.0) -> None:
        """Настроить аналоговый вход (виртуальный датчик)."""
        with self._lock:
            state = self._register(pin, name, GPIOMode.INPUT)
            state.analog = clamp(float(initial), 0.0, 1.0)
            state.digital = 1 if state.analog >= 0.5 else 0
            state.last_changed = self._clock()

    def setup_output(self, pin: int, name: str, initial: bool = False) -> None:
        """Настроить цифровой выход (реле исполнительного устройства)."""
        with self._lock:
            state = self._register(pin, name, GPIOMode.OUTPUT)
            state.digital = 1 if initial else 0
            state.last_changed = self._clock()

    def setup_pwm(self, pin: int, name: str, frequency_hz: float = 1000.0, initial: float = 0.0) -> None:
        """Настроить PWM-выход (например, для управляемого насоса)."""
        with self._lock:
            if frequency_hz <= 0:
                raise GPIOError("Частота PWM должна быть положительной")
            state = self._register(pin, name, GPIOMode.PWM)
            state.pwm_frequency_hz = float(frequency_hz)
            state.pwm_duty = clamp(float(initial), 0.0, 1.0)
            state.digital = 1 if state.pwm_duty > 0 else 0
            state.last_changed = self._clock()

    # ------------------------------------------------------------------ служебные
    def _require(self, pin: int, *modes: GPIOMode) -> _VirtualPin:
        state = self._pins.get(pin)
        if state is None:
            raise GPIOError(f"Пин {pin} не сконфигурирован")
        if modes and state.mode not in modes:
            allowed = ", ".join(m.value for m in modes)
            raise GPIOError(f"Пин {pin} ({state.name}) имеет режим {state.mode.value}, требуется {allowed}")
        return state

    def _append_log(self, state: _VirtualPin, action: str, value: str) -> GPIOLogEntry:
        entry = GPIOLogEntry(
            timestamp=self._clock(),
            pin=state.number,
            name=state.name,
            action=action,
            value=value,
        )
        self._log.append(entry)
        for listener in list(self._listeners):
            try:
                listener(entry)
            except Exception:  # слушатель не должен ломать работу шины
                continue
        return entry

    @staticmethod
    def _state_of(state: _VirtualPin) -> GPIOPinState:
        raw = int(round(state.analog * VirtualGPIO.ADC_MAX))
        return GPIOPinState(
            pin=state.number,
            name=state.name,
            mode=state.mode.value,
            digital=state.digital,
            analog=round(state.analog, 6),
            analog_raw=raw,
            pwm_duty=round(state.pwm_duty, 6),
            pwm_frequency_hz=state.pwm_frequency_hz,
            last_changed=state.last_changed or utcnow(),
        )

    # ------------------------------------------------------------------ цифровой ввод/вывод
    def digital_write(self, pin: int, value: bool) -> None:
        """Установить уровень на цифровом выходе (0/1)."""
        with self._lock:
            state = self._require(pin, GPIOMode.OUTPUT)
            new_value = 1 if value else 0
            state.digital = new_value
            state.last_changed = self._clock()
            self._append_log(state, "write", "HIGH" if new_value else "LOW")

    def digital_read(self, pin: int) -> bool:
        """Прочитать цифровой уровень (для выхода — установленный latch)."""
        with self._lock:
            state = self._require(pin)
            return bool(state.digital)

    def analog_read(self, pin: int) -> float:
        """Прочитать нормализованное значение АЦП (0…1) с аналогового входа."""
        with self._lock:
            state = self._require(pin, GPIOMode.INPUT)
            return state.analog

    def analog_read_raw(self, pin: int) -> int:
        """Прочитать 10-битный код АЦП (0…1023)."""
        return int(round(self.analog_read(pin) * self.ADC_MAX))

    def analog_write(self, pin: int, value: float) -> None:
        """Изменить сигнал на аналоговом входе (эмуляция показаний датчика)."""
        with self._lock:
            state = self._require(pin, GPIOMode.INPUT)
            state.analog = clamp(float(value), 0.0, 1.0)
            state.digital = 1 if state.analog >= 0.5 else 0
            state.last_changed = self._clock()

    # ------------------------------------------------------------------ PWM
    def pwm_write(self, pin: int, duty: float) -> None:
        """Установить коэффициент заполнения PWM (0…1)."""
        with self._lock:
            state = self._require(pin, GPIOMode.PWM)
            state.pwm_duty = clamp(float(duty), 0.0, 1.0)
            state.digital = 1 if state.pwm_duty > 0 else 0
            state.last_changed = self._clock()
            self._append_log(state, "pwm", f"{state.pwm_duty:.2f}")

    def pwm_read(self, pin: int) -> float:
        with self._lock:
            state = self._require(pin, GPIOMode.PWM)
            return state.pwm_duty

    # ------------------------------------------------------------------ наблюдаемость
    def read_all(self) -> list[GPIOPinState]:
        """Снимок всех пинов, упорядоченный по номеру."""
        with self._lock:
            return [self._state_of(self._pins[number]) for number in sorted(self._pins)]

    def get_pin(self, pin: int) -> GPIOPinState:
        with self._lock:
            return self._state_of(self._require(pin))

    def log(self, limit: int = 100) -> list[GPIOLogEntry]:
        """Последние записи журнала (от старых к новым)."""
        with self._lock:
            limit = max(0, int(limit))
            if limit == 0:
                return []
            return list(self._log)[-limit:]

    def add_listener(self, listener: Callable[[GPIOLogEntry], None]) -> None:
        """Подписаться на события шины (setup/write/pwm)."""
        with self._lock:
            self._listeners.append(listener)

    def reset(self) -> None:
        """Полностью очистить шину (используется в тестах)."""
        with self._lock:
            self._pins.clear()
            self._log.clear()
            self._listeners.clear()

    def __repr__(self) -> str:  # pragma: no cover - отладочное представление
        return f"VirtualGPIO(pins={sorted(self._pins)})"
