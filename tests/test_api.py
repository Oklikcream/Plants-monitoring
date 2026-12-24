"""Интеграционные тесты REST API (FastAPI TestClient)."""

from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

from app.config import AppConfig
from app.main import create_app


@pytest.fixture
def app(tmp_path):
    config = AppConfig(
        db_path=tmp_path / "plantcare_api.db",
        tick_interval_sec=1.0,
        measurement_interval_sec=2.0,
        simulation_task_enabled=False,
    )
    return create_app(config)


@pytest.fixture
def client(app):
    with TestClient(app) as test_client:
        yield test_client


def _tick_until_pump_stops(client: TestClient, system, max_ticks: int = 60) -> dict:
    state = client.get("/api/v1/state").json()
    for _ in range(max_ticks):
        if not state["pump"]["on"]:
            break
        system.tick(1.0)
        state = client.get("/api/v1/state").json()
    return state


def test_root_health_state_gpio_and_docs(client: TestClient):
    root = client.get("/")
    assert root.status_code == 200
    assert root.json()["api"] == "/api/v1"

    health = client.get("/api/v1/health")
    assert health.status_code == 200
    body = health.json()
    assert body["status"] == "ok"
    assert body["version"] == "1.0.0"
    assert body["api_version"] == "v1"
    assert body["simulation_task_enabled"] is False
    assert body["uptime_sec"] >= 0

    # Алиас /health для внешних систем проверки доступности.
    health_alias = client.get("/health")
    assert health_alias.status_code == 200
    assert health_alias.json()["status"] == "ok"
    assert health_alias.json()["version"] == "1.0.0"

    state_response = client.get("/api/v1/state")
    assert state_response.status_code == 200
    state = state_response.json()
    assert state["sensors"]["soil_moisture"] == pytest.approx(55.0)
    assert state["sensors"]["temperature"] == pytest.approx(23.5)
    assert state["sensors"]["light"] == pytest.approx(650.0)
    assert state["pump"]["on"] is False
    assert state["pump"]["flow_ml_per_sec"] == 40.0
    assert state["auto"]["watering_phase"] == "idle"
    assert state["plant"]["overall"] == "ok"
    assert state["settings"]["moisture_low_threshold"] == 35.0
    assert state["simulation"]["sim_time"] == "09:00"
    assert len(state["gpio"]) == 6
    assert {pin["name"] for pin in state["gpio"]} == {
        "soil_moisture", "temperature", "light", "pump", "grow_light", "fan"
    }

    gpio = client.get("/api/v1/gpio", params={"log_limit": 5})
    assert gpio.status_code == 200
    assert len(gpio.json()["pins"]) == 6
    assert len(gpio.json()["log"]) <= 5
    assert client.get("/api/v1/gpio", params={"log_limit": -1}).status_code == 422

    assert client.get("/docs").status_code == 200
    assert client.get("/openapi.json").status_code == 200


def test_settings_endpoints(client: TestClient):
    response = client.get("/api/v1/settings")
    assert response.status_code == 200
    defaults = response.json()
    assert defaults["auto_watering_enabled"] is True
    assert defaults["moisture_low_threshold"] == 35.0
    assert defaults["moisture_high_threshold"] == 65.0
    assert defaults["max_watering_duration_sec"] == 20
    assert defaults["auto_climate_enabled"] is True

    # Частичное обновление: меняются только переданные поля.
    response = client.put(
        "/api/v1/settings",
        json={"moisture_low_threshold": 40.0, "moisture_high_threshold": 70.0, "max_watering_duration_sec": 25},
    )
    assert response.status_code == 200
    updated = response.json()
    assert updated["moisture_low_threshold"] == 40.0
    assert updated["moisture_high_threshold"] == 70.0
    assert updated["max_watering_duration_sec"] == 25
    assert updated["watering_cooldown_sec"] == 20
    assert updated["auto_watering_enabled"] is True

    # Настройки сразу видны в состоянии и в отдельном ресурсе.
    assert client.get("/api/v1/state").json()["settings"]["moisture_low_threshold"] == 40.0
    assert client.get("/api/v1/settings").json()["moisture_high_threshold"] == 70.0

    # Нарушение логической связи порогов.
    bad = client.put("/api/v1/settings", json={"moisture_low_threshold": 80.0, "moisture_high_threshold": 70.0})
    assert bad.status_code == 422
    assert "Нижний порог влажности" in bad.json()["detail"]

    # Выход за допустимые границы и лишние поля.
    assert client.put("/api/v1/settings", json={"max_watering_duration_sec": 1}).status_code == 422
    assert client.put("/api/v1/settings", json={"unknown_field": True}).status_code == 422
    assert client.put("/api/v1/settings", json={"moisture_low_threshold": "abc"}).status_code == 422

    # После ошибок настройки остались прежними.
    current = client.get("/api/v1/settings").json()
    assert current["moisture_low_threshold"] == 40.0
    assert current["moisture_high_threshold"] == 70.0


def test_auto_watering_cycle_history_and_measurements(client: TestClient, app):
    system = app.state.system

    response = client.post("/api/v1/simulation/sensors", json={"soil_moisture": 20.0})
    assert response.status_code == 200
    state = response.json()
    assert state["pump"]["on"] is True
    assert state["pump"]["source"] == "auto"
    assert state["auto"]["watering_phase"] == "watering"
    assert state["plant"]["overall"] == "watering"

    events = client.get("/api/v1/watering-events").json()
    assert events["count"] == 1
    assert events["items"][0]["status"] == "active"
    assert events["items"][0]["trigger"] == "auto"
    assert events["items"][0]["ended_at"] is None

    # Шаги симуляции выполняем вручную (фоновая задача в тестах отключена).
    state = _tick_until_pump_stops(client, system)
    assert state["pump"]["on"] is False
    assert state["sensors"]["soil_moisture"] >= 65.0
    assert state["auto"]["watering_phase"] == "idle"
    assert state["auto"]["cooldown_remaining_sec"] > 0

    events = client.get("/api/v1/watering-events").json()
    event = events["items"][0]
    assert event["status"] == "completed"
    assert event["stop_reason"] == "target_reached"
    assert event["trigger"] == "auto"
    assert 1.0 <= event["duration_sec"] < 20.0
    assert event["volume_ml"] == pytest.approx(40.0 * event["duration_sec"], abs=0.1)
    assert event["moisture_after"] >= 65.0

    measurements = client.get("/api/v1/measurements", params={"limit": 5}).json()
    assert measurements["count"] == 5
    timestamps = [item["timestamp"] for item in measurements["items"]]
    assert timestamps == sorted(timestamps)
    assert any(item["pump_on"] for item in measurements["items"])

    future = client.get("/api/v1/measurements", params={"since": "2099-01-01T00:00:00Z"}).json()
    assert future["count"] == 0
    since_last = client.get("/api/v1/measurements", params={"since": timestamps[-1]}).json()
    assert since_last["count"] >= 1

    assert client.get("/api/v1/measurements", params={"limit": 0}).status_code == 422
    assert client.get("/api/v1/measurements", params={"limit": 5000}).status_code == 422
    assert client.get("/api/v1/watering-events", params={"limit": 0}).status_code == 422


def test_manual_pump_endpoints(client: TestClient, app):
    system = app.state.system
    assert client.put("/api/v1/settings", json={"auto_watering_enabled": False}).status_code == 200

    started = client.post("/api/v1/pump", json={"action": "on", "duration_sec": 3})
    assert started.status_code == 200
    state = started.json()
    assert state["pump"]["on"] is True
    assert state["pump"]["source"] == "manual"
    assert state["pump"]["remaining_sec"] == pytest.approx(3.0)
    assert state["auto"]["watering_phase"] == "watering"

    conflict = client.post("/api/v1/pump", json={"action": "on", "duration_sec": 5})
    assert conflict.status_code == 409
    assert "Насос уже работает" in conflict.json()["detail"]

    for _ in range(3):
        system.tick(1.0)
    state = client.get("/api/v1/state").json()
    assert state["pump"]["on"] is False

    event = client.get("/api/v1/watering-events").json()["items"][0]
    assert event["trigger"] == "manual"
    assert event["status"] == "completed"
    assert event["stop_reason"] == "manual_timer"
    assert event["duration_sec"] == pytest.approx(3.0)
    assert event["volume_ml"] == pytest.approx(120.0)

    # Выключение уже остановленного насоса идемпотентно.
    stopped = client.post("/api/v1/pump", json={"action": "off"})
    assert stopped.status_code == 200
    assert stopped.json()["pump"]["on"] is False
    assert client.get("/api/v1/watering-events").json()["count"] == 1

    # Ручная остановка во время работы.
    assert client.post("/api/v1/pump", json={"action": "on", "duration_sec": 10}).status_code == 200
    system.tick(1.0)
    system.tick(1.0)
    stopped = client.post("/api/v1/pump", json={"action": "off"})
    assert stopped.status_code == 200
    assert stopped.json()["pump"]["on"] is False
    event = client.get("/api/v1/watering-events").json()["items"][0]
    assert event["stop_reason"] == "manual_stop"
    assert event["duration_sec"] == pytest.approx(2.0)

    # Валидация команды.
    assert client.post("/api/v1/pump", json={"action": "on", "duration_sec": 0}).status_code == 422
    assert client.post("/api/v1/pump", json={"action": "on", "duration_sec": 121}).status_code == 422
    assert client.post("/api/v1/pump", json={"action": "toggle"}).status_code == 422


def test_device_endpoints(client: TestClient):
    # При включённом автоклимате ручное управление запрещено.
    conflict = client.post("/api/v1/devices/fan", json={"on": True})
    assert conflict.status_code == 409
    assert "автоматикой" in conflict.json()["detail"]

    assert client.put("/api/v1/settings", json={"auto_climate_enabled": False}).status_code == 200

    fan_on = client.post("/api/v1/devices/fan", json={"on": True})
    assert fan_on.status_code == 200
    state = fan_on.json()
    assert state["devices"]["fan"]["on"] is True
    assert state["devices"]["fan"]["auto_controlled"] is False
    gpio = {pin["name"]: pin for pin in state["gpio"]}
    assert gpio["fan"]["digital"] == 1
    assert gpio["fan"]["pin"] == 22

    lamp_on = client.post("/api/v1/devices/grow_light", json={"on": True})
    assert lamp_on.status_code == 200
    assert lamp_on.json()["devices"]["grow_light"]["on"] is True

    off = client.post("/api/v1/devices/fan", json={"on": False})
    assert off.status_code == 200
    assert off.json()["devices"]["fan"]["on"] is False

    assert client.post("/api/v1/devices/pump", json={"on": True}).status_code == 409
    assert client.post("/api/v1/devices/laser", json={"on": True}).status_code == 404
    assert client.post("/api/v1/devices/fan", json={"on": "yes"}).status_code == 422

    # Включение автоклимата возвращает управление автоматике; при нормальных
    # показаниях (650 лк, 23.5 °C) лампа и вентилятор выключаются.
    assert client.put("/api/v1/settings", json={"auto_climate_enabled": True}).status_code == 200
    state = client.get("/api/v1/state").json()
    assert state["devices"]["grow_light"]["on"] is False
    assert state["devices"]["fan"]["on"] is False
    assert state["devices"]["fan"]["auto_controlled"] is True


def test_simulation_endpoints_and_validation(client: TestClient):
    response = client.post(
        "/api/v1/simulation/sensors",
        json={"soil_moisture": 20.0, "temperature": 35.0, "light": 100.0},
    )
    assert response.status_code == 200
    state = response.json()
    assert state["sensors"]["soil_moisture"] == pytest.approx(20.0)
    assert state["sensors"]["temperature"] == pytest.approx(35.0)
    assert state["sensors"]["light"] == pytest.approx(100.0)
    assert state["pump"]["on"] is True
    assert state["pump"]["source"] == "auto"
    assert state["devices"]["fan"]["on"] is True
    assert state["devices"]["grow_light"]["on"] is True
    assert state["plant"]["overall"] == "watering"

    reset = client.post("/api/v1/simulation/reset")
    assert reset.status_code == 200
    state = reset.json()
    assert state["sensors"]["soil_moisture"] == pytest.approx(55.0)
    assert state["sensors"]["temperature"] == pytest.approx(23.5)
    assert state["sensors"]["light"] == pytest.approx(650.0)
    assert state["pump"]["on"] is False
    assert state["devices"]["fan"]["on"] is False
    assert state["devices"]["grow_light"]["on"] is False
    assert state["auto"]["cooldown_remaining_sec"] == 0.0

    event = client.get("/api/v1/watering-events").json()["items"][0]
    assert event["stop_reason"] == "simulation_reset"
    assert event["status"] == "completed"

    # Валидация показаний.
    assert client.post("/api/v1/simulation/sensors", json={}).status_code == 422
    assert client.post("/api/v1/simulation/sensors", json={"soil_moisture": 150}).status_code == 422
    assert client.post("/api/v1/simulation/sensors", json={"temperature": -50}).status_code == 422
    assert client.post("/api/v1/simulation/sensors", json={"light": -1}).status_code == 422
    assert client.post("/api/v1/simulation/sensors", json={"unknown": 1}).status_code == 422

    # Частичное изменение: меняется только температура, запускается вентилятор.
    partial = client.post("/api/v1/simulation/sensors", json={"temperature": 35.0})
    assert partial.status_code == 200
    assert partial.json()["sensors"]["temperature"] == pytest.approx(35.0)
    assert partial.json()["sensors"]["soil_moisture"] == pytest.approx(55.0)
    assert partial.json()["devices"]["fan"]["on"] is True


def test_data_persists_across_api_restart(tmp_path):
    config = AppConfig(
        db_path=tmp_path / "persistent.db",
        tick_interval_sec=1.0,
        measurement_interval_sec=2.0,
        simulation_task_enabled=False,
    )

    first_app = create_app(config)
    with TestClient(first_app) as client:
        assert client.put(
            "/api/v1/settings",
            json={"moisture_low_threshold": 45.0, "moisture_high_threshold": 75.0, "max_watering_duration_sec": 30},
        ).status_code == 200
        assert client.post("/api/v1/simulation/sensors", json={"soil_moisture": 20.0}).status_code == 200
        system = first_app.state.system
        for _ in range(60):
            if not system.state().pump.on:
                break
            system.tick(1.0)
        assert client.get("/api/v1/watering-events").json()["items"][0]["status"] == "completed"

    second_app = create_app(config)
    with TestClient(second_app) as client:
        settings = client.get("/api/v1/settings").json()
        assert settings["moisture_low_threshold"] == 45.0
        assert settings["moisture_high_threshold"] == 75.0
        assert settings["max_watering_duration_sec"] == 30

        events = client.get("/api/v1/watering-events").json()
        assert events["count"] == 1
        assert events["items"][0]["status"] == "completed"
        assert events["items"][0]["stop_reason"] == "target_reached"

        measurements = client.get("/api/v1/measurements").json()
        assert measurements["count"] > 5
        state = client.get("/api/v1/state").json()
        assert state["pump"]["on"] is False
        assert state["settings"]["moisture_low_threshold"] == 45.0
