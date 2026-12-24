"""Общие фикстуры тестов."""

from __future__ import annotations

from datetime import datetime, timedelta, timezone
import random

import pytest

from app.config import AppConfig
from app.database import Database
from app.system import PlantSystem


class FakeClock:
    """Управляемые часы для детерминированных тестов."""

    def __init__(self, start: datetime | None = None) -> None:
        self.now = start or datetime(2026, 5, 1, 6, 0, 0, tzinfo=timezone.utc)

    def __call__(self) -> datetime:
        return self.now

    def advance(self, seconds: float) -> datetime:
        self.now = self.now + timedelta(seconds=seconds)
        return self.now


def run_ticks(system: PlantSystem, clock: FakeClock, count: int, dt: float = 1.0) -> None:
    for _ in range(count):
        system.tick(dt, now=clock.advance(dt))


@pytest.fixture
def clock() -> FakeClock:
    return FakeClock()


@pytest.fixture
def config(tmp_path) -> AppConfig:
    return AppConfig(
        db_path=tmp_path / "plantcare_test.db",
        tick_interval_sec=1.0,
        measurement_interval_sec=2.0,
        simulation_task_enabled=False,
    )


@pytest.fixture
def system(config: AppConfig, clock: FakeClock) -> PlantSystem:
    return PlantSystem(Database(config.db_path), config, clock=clock, rng=random.Random(42))
