"""Конфигурация приложения (переменные окружения и параметры запуска)."""

from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent
DEFAULT_DB_PATH = BASE_DIR / "data" / "plant_monitor.db"


def _env_float(name: str, default: float) -> float:
    raw = os.getenv(name)
    if raw is None or raw.strip() == "":
        return default
    try:
        return float(raw)
    except ValueError:
        return default


def _env_bool(name: str, default: bool) -> bool:
    raw = os.getenv(name)
    if raw is None:
        return default
    return raw.strip().lower() in {"1", "true", "yes", "on"}


@dataclass
class AppConfig:
    """Настройки запуска Linux-приложения.

    Значения по умолчанию подходят для локальной демонстрации; при необходимости
    их можно переопределить переменными окружения (см. ``from_env``).
    """

    db_path: Path = field(default_factory=lambda: Path(os.getenv("PLANT_DB_PATH", str(DEFAULT_DB_PATH))))
    tick_interval_sec: float = 1.0
    measurement_interval_sec: float = 2.0
    simulation_task_enabled: bool = True

    @classmethod
    def from_env(cls) -> "AppConfig":
        tick = _env_float("PLANT_TICK_INTERVAL_SEC", 1.0)
        measurement = _env_float("PLANT_MEASUREMENT_INTERVAL_SEC", 2.0)
        return cls(
            db_path=Path(os.getenv("PLANT_DB_PATH", str(DEFAULT_DB_PATH))),
            tick_interval_sec=max(0.1, tick),
            measurement_interval_sec=max(0.1, measurement),
            simulation_task_enabled=_env_bool("PLANT_SIMULATION_ENABLED", True),
        )
