"""REST API PlantCare (FastAPI).

Запуск: ``python run.py`` или ``uvicorn app.main:app --host 0.0.0.0 --port 8000``.
Интерактивная документация: http://localhost:8000/docs
"""

from __future__ import annotations

import asyncio
from contextlib import asynccontextmanager, suppress
from datetime import datetime
import logging
from typing import Optional

from fastapi import APIRouter, Depends, FastAPI, Query, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse

from . import __version__
from .config import AppConfig
from .database import Database
from .errors import ConflictError, DomainValidationError, NotFoundError
from .models import (
    DeviceCommand,
    GpioSnapshot,
    HealthResponse,
    MeasurementList,
    PumpCommand,
    SensorSimulationUpdate,
    Settings,
    SettingsUpdate,
    SystemState,
    WateringEventList,
)
from .system import PlantSystem

logger = logging.getLogger("plantcare.api")

API_DESCRIPTION = """
REST API системы автоматизированного мониторинга состояния растений и управления поливом.

**Возможности**
* показания виртуальных датчиков влажности почвы, температуры и освещённости;
* автоматический полив по порогам с гистерезисом, паузой и ограничением длительности;
* ручное управление насосом, фитолампой и вентилятором;
* изменение показаний датчиков для демонстрации;
* история измерений и поливов, пользовательские настройки.

Все временные метки возвращаются в UTC (ISO 8601).
"""


async def _simulation_loop(system: PlantSystem, interval: float) -> None:
    """Фоновый цикл симуляции: фиксированный шаг ``interval`` секунд."""
    while True:
        await asyncio.sleep(interval)
        try:
            await asyncio.to_thread(system.tick, interval)
        except asyncio.CancelledError:
            raise
        except Exception:  # цикл не должен останавливаться из-за единичной ошибки
            logger.exception("Ошибка шага симуляции")


def get_system(request: Request) -> PlantSystem:
    """FastAPI-зависимость: экземпляр системы, созданный в lifespan."""
    return request.app.state.system


def create_app(config: Optional[AppConfig] = None) -> FastAPI:
    """Создать приложение с заданной конфигурацией (удобно для тестов)."""

    cfg = config or AppConfig.from_env()

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        database = Database(cfg.db_path)
        system = PlantSystem(database, cfg)
        app.state.system = system
        task: Optional[asyncio.Task] = None
        if cfg.simulation_task_enabled:
            task = asyncio.create_task(_simulation_loop(system, cfg.tick_interval_sec), name="plant-simulation")
            logger.info("Симуляция запущена: шаг %.2f с, измерения каждые %.2f с", cfg.tick_interval_sec, cfg.measurement_interval_sec)
        else:
            logger.info("Фоновая симуляция отключена (шаги выполняются вручную)")
        try:
            yield
        finally:
            if task is not None:
                task.cancel()
                with suppress(asyncio.CancelledError):
                    await task
            system.shutdown()
            logger.info("PlantCare остановлен, насос выключен, данные сохранены")

    app = FastAPI(
        title="PlantCare API",
        description=API_DESCRIPTION,
        version=__version__,
        lifespan=lifespan,
        docs_url="/docs",
        redoc_url="/redoc",
        openapi_url="/openapi.json",
    )
    app.state.config = cfg

    app.add_middleware(
        CORSMiddleware,
        allow_origins=["*"],
        allow_credentials=False,
        allow_methods=["*"],
        allow_headers=["*"],
    )

    # ------------------------------------------------------------------ обработчики ошибок
    @app.exception_handler(ConflictError)
    async def _conflict_handler(_: Request, exc: ConflictError) -> JSONResponse:
        return JSONResponse(status_code=409, content={"detail": str(exc)})

    @app.exception_handler(NotFoundError)
    async def _not_found_handler(_: Request, exc: NotFoundError) -> JSONResponse:
        return JSONResponse(status_code=404, content={"detail": str(exc)})

    @app.exception_handler(DomainValidationError)
    async def _validation_handler(_: Request, exc: DomainValidationError) -> JSONResponse:
        return JSONResponse(status_code=422, content={"detail": str(exc)})

    # ------------------------------------------------------------------ корень
    @app.get("/", include_in_schema=False)
    def root() -> dict:
        return {
            "service": "PlantCare API",
            "version": __version__,
            "docs": "/docs",
            "api": "/api/v1",
            "health": "/api/v1/health",
        }

    # Совместимость с внешними health-check инструментами, которые обращаются
    # к корню /health, а не к /api/v1/health.
    @app.get("/health", response_model=HealthResponse, include_in_schema=False)
    def health_alias(system: PlantSystem = Depends(get_system)) -> HealthResponse:
        return system.health()

    api = APIRouter(prefix="/api/v1")

    # ------------------------------------------------------------------ сервис
    @api.get("/health", response_model=HealthResponse, tags=["service"], summary="Проверка доступности сервера")
    def health(system: PlantSystem = Depends(get_system)) -> HealthResponse:
        return system.health()

    # ------------------------------------------------------------------ состояние и GPIO
    @api.get("/state", response_model=SystemState, tags=["monitoring"], summary="Полное состояние системы")
    def state(system: PlantSystem = Depends(get_system)) -> SystemState:
        return system.state()

    @api.get("/gpio", response_model=GpioSnapshot, tags=["monitoring"], summary="Состояние виртуальных GPIO и журнал событий")
    def gpio_snapshot(
        log_limit: int = Query(100, ge=0, le=1000, description="Сколько последних записей журнала вернуть"),
        system: PlantSystem = Depends(get_system),
    ) -> GpioSnapshot:
        return system.gpio_snapshot(log_limit=log_limit)

    # ------------------------------------------------------------------ история
    @api.get("/measurements", response_model=MeasurementList, tags=["history"], summary="История показаний датчиков")
    def measurements(
        limit: int = Query(100, ge=1, le=1000, description="Количество последних измерений"),
        since: Optional[datetime] = Query(None, description="Только измерения не раньше указанного момента (ISO 8601)"),
        system: PlantSystem = Depends(get_system),
    ) -> MeasurementList:
        return system.get_measurements(limit=limit, since=since)

    @api.get("/watering-events", response_model=WateringEventList, tags=["history"], summary="История поливов")
    def watering_events(
        limit: int = Query(50, ge=1, le=200, description="Количество последних событий"),
        system: PlantSystem = Depends(get_system),
    ) -> WateringEventList:
        return system.get_watering_events(limit=limit)

    # ------------------------------------------------------------------ настройки
    @api.get("/settings", response_model=Settings, tags=["settings"], summary="Текущие пользовательские настройки")
    def get_settings(system: PlantSystem = Depends(get_system)) -> Settings:
        return system.get_settings()

    @api.put("/settings", response_model=Settings, tags=["settings"], summary="Обновить настройки (частичное обновление)")
    def update_settings(patch: SettingsUpdate, system: PlantSystem = Depends(get_system)) -> Settings:
        return system.update_settings(patch)

    # ------------------------------------------------------------------ управление
    @api.post("/pump", response_model=SystemState, tags=["control"], summary="Ручное управление насосом полива")
    def pump(command: PumpCommand, system: PlantSystem = Depends(get_system)) -> SystemState:
        if command.action == "on":
            return system.manual_pump_on(command.duration_sec)
        return system.manual_pump_off()

    @api.post("/devices/{device}", response_model=SystemState, tags=["control"], summary="Ручное управление лампой или вентилятором")
    def set_device(device: str, command: DeviceCommand, system: PlantSystem = Depends(get_system)) -> SystemState:
        return system.set_device(device, command.on)

    # ------------------------------------------------------------------ демонстрация датчиков
    @api.post("/simulation/sensors", response_model=SystemState, tags=["simulation"], summary="Задать текущие показания виртуальных датчиков")
    def set_simulated_sensors(update: SensorSimulationUpdate, system: PlantSystem = Depends(get_system)) -> SystemState:
        return system.set_simulated_sensors(update)

    @api.post("/simulation/reset", response_model=SystemState, tags=["simulation"], summary="Сбросить виртуальную среду к начальным значениям")
    def reset_simulation(system: PlantSystem = Depends(get_system)) -> SystemState:
        return system.reset_simulation()

    app.include_router(api)
    return app


app = create_app()
