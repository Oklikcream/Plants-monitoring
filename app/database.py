"""Хранение данных в SQLite: показания датчиков, история поливов, настройки."""

from __future__ import annotations

from contextlib import contextmanager
import json
from pathlib import Path
import sqlite3
import threading
from typing import Any, Iterator, Optional

SCHEMA = """
CREATE TABLE IF NOT EXISTS measurements (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    timestamp TEXT NOT NULL,
    soil_moisture REAL NOT NULL,
    temperature REAL NOT NULL,
    light REAL NOT NULL,
    pump_on INTEGER NOT NULL DEFAULT 0,
    grow_light_on INTEGER NOT NULL DEFAULT 0,
    fan_on INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_measurements_timestamp ON measurements(timestamp);

CREATE TABLE IF NOT EXISTS watering_events (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    started_at TEXT NOT NULL,
    ended_at TEXT,
    duration_sec REAL,
    trigger_type TEXT NOT NULL CHECK (trigger_type IN ('auto', 'manual')),
    status TEXT NOT NULL CHECK (status IN ('active', 'completed', 'interrupted')),
    stop_reason TEXT,
    moisture_before REAL NOT NULL,
    moisture_after REAL,
    volume_ml REAL,
    max_duration_sec REAL
);
CREATE INDEX IF NOT EXISTS idx_watering_started_at ON watering_events(started_at);

CREATE TABLE IF NOT EXISTS settings (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    payload TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
"""


class Database:
    """Небольшая потокобезопасная обёртка над SQLite.

    Соединение открывается на каждую операцию — для прототипа с редкими
    запросами это проще и надёжнее, чем разделяемое соединение между потоками.
    """

    def __init__(self, path: str | Path) -> None:
        self.path = str(path)
        if self.path != ":memory:":
            Path(self.path).parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._initialize()

    @contextmanager
    def _connect(self) -> Iterator[sqlite3.Connection]:
        connection = sqlite3.connect(self.path, timeout=15.0)
        connection.row_factory = sqlite3.Row
        try:
            connection.execute("PRAGMA foreign_keys = ON")
            yield connection
            connection.commit()
        except Exception:
            connection.rollback()
            raise
        finally:
            connection.close()

    def _initialize(self) -> None:
        with self._lock, self._connect() as connection:
            if self.path != ":memory:":
                connection.execute("PRAGMA journal_mode = WAL")
                connection.execute("PRAGMA synchronous = NORMAL")
            connection.executescript(SCHEMA)

    def ping(self) -> bool:
        with self._lock, self._connect() as connection:
            row = connection.execute("SELECT 1 AS ok").fetchone()
            return bool(row and row["ok"] == 1)

    # ------------------------------------------------------------------ настройки
    def load_settings(self) -> Optional[dict[str, Any]]:
        with self._lock, self._connect() as connection:
            row = connection.execute("SELECT payload FROM settings WHERE id = 1").fetchone()
        if row is None:
            return None
        try:
            data = json.loads(row["payload"])
        except (TypeError, ValueError):
            return None
        return data if isinstance(data, dict) else None

    def save_settings(self, payload: dict[str, Any], updated_at: str) -> None:
        encoded = json.dumps(payload, ensure_ascii=False, sort_keys=True)
        with self._lock, self._connect() as connection:
            connection.execute(
                """
                INSERT INTO settings (id, payload, updated_at) VALUES (1, ?, ?)
                ON CONFLICT(id) DO UPDATE SET payload = excluded.payload, updated_at = excluded.updated_at
                """,
                (encoded, updated_at),
            )

    # ------------------------------------------------------------------ измерения
    def add_measurement(
        self,
        *,
        timestamp: str,
        soil_moisture: float,
        temperature: float,
        light: float,
        pump_on: bool,
        grow_light_on: bool,
        fan_on: bool,
    ) -> int:
        with self._lock, self._connect() as connection:
            cursor = connection.execute(
                """
                INSERT INTO measurements
                    (timestamp, soil_moisture, temperature, light, pump_on, grow_light_on, fan_on)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    timestamp,
                    float(soil_moisture),
                    float(temperature),
                    float(light),
                    int(bool(pump_on)),
                    int(bool(grow_light_on)),
                    int(bool(fan_on)),
                ),
            )
            return int(cursor.lastrowid)

    def list_measurements(self, limit: int = 100, since: Optional[str] = None) -> list[dict[str, Any]]:
        """Последние ``limit`` измерений в хронологическом порядке (старые → новые)."""
        limit = max(1, int(limit))
        with self._lock, self._connect() as connection:
            if since is None:
                rows = connection.execute(
                    """
                    SELECT * FROM (
                        SELECT id, timestamp, soil_moisture, temperature, light,
                               pump_on, grow_light_on, fan_on
                        FROM measurements
                        ORDER BY id DESC
                        LIMIT ?
                    ) ORDER BY id ASC
                    """,
                    (limit,),
                ).fetchall()
            else:
                rows = connection.execute(
                    """
                    SELECT * FROM (
                        SELECT id, timestamp, soil_moisture, temperature, light,
                               pump_on, grow_light_on, fan_on
                        FROM measurements
                        WHERE timestamp >= ?
                        ORDER BY id DESC
                        LIMIT ?
                    ) ORDER BY id ASC
                    """,
                    (since, limit),
                ).fetchall()
        result: list[dict[str, Any]] = []
        for row in rows:
            item = dict(row)
            item["pump_on"] = bool(item["pump_on"])
            item["grow_light_on"] = bool(item["grow_light_on"])
            item["fan_on"] = bool(item["fan_on"])
            result.append(item)
        return result

    def prune_measurements(self, keep: int = 20000) -> int:
        """Оставить только ``keep`` последних измерений (защита от роста БД)."""
        keep = max(100, int(keep))
        with self._lock, self._connect() as connection:
            cursor = connection.execute(
                """
                DELETE FROM measurements
                WHERE id NOT IN (SELECT id FROM measurements ORDER BY id DESC LIMIT ?)
                """,
                (keep,),
            )
            return int(cursor.rowcount or 0)

    # ------------------------------------------------------------------ поливы
    def start_watering_event(
        self,
        *,
        started_at: str,
        trigger: str,
        moisture_before: float,
        max_duration_sec: Optional[float],
    ) -> int:
        with self._lock, self._connect() as connection:
            cursor = connection.execute(
                """
                INSERT INTO watering_events
                    (started_at, trigger_type, status, moisture_before, max_duration_sec)
                VALUES (?, ?, 'active', ?, ?)
                """,
                (started_at, trigger, float(moisture_before), max_duration_sec),
            )
            return int(cursor.lastrowid)

    def finish_watering_event(
        self,
        event_id: int,
        *,
        ended_at: str,
        duration_sec: float,
        status: str,
        stop_reason: str,
        moisture_after: float,
        volume_ml: float,
    ) -> None:
        with self._lock, self._connect() as connection:
            connection.execute(
                """
                UPDATE watering_events
                SET ended_at = ?, duration_sec = ?, status = ?, stop_reason = ?,
                    moisture_after = ?, volume_ml = ?
                WHERE id = ?
                """,
                (
                    ended_at,
                    float(duration_sec),
                    status,
                    stop_reason,
                    float(moisture_after),
                    float(volume_ml),
                    int(event_id),
                ),
            )

    @staticmethod
    def _event_to_dict(row: sqlite3.Row) -> dict[str, Any]:
        item = dict(row)
        item["trigger"] = item.pop("trigger_type")
        return item

    def list_watering_events(self, limit: int = 50, active_only: bool = False) -> list[dict[str, Any]]:
        """Последние события полива (новые → старые)."""
        limit = max(1, int(limit))
        where = "WHERE status = 'active'" if active_only else ""
        with self._lock, self._connect() as connection:
            rows = connection.execute(
                f"""
                SELECT id, started_at, ended_at, duration_sec, trigger_type, status,
                       stop_reason, moisture_before, moisture_after, volume_ml, max_duration_sec
                FROM watering_events
                {where}
                ORDER BY id DESC
                LIMIT ?
                """,
                (limit,),
            ).fetchall()
        return [self._event_to_dict(row) for row in rows]

    def recover_active_events(self, timestamp: str) -> int:
        """Пометить незавершённые поливы как прерванные (после перезапуска сервера)."""
        with self._lock, self._connect() as connection:
            cursor = connection.execute(
                """
                UPDATE watering_events
                SET status = 'interrupted', stop_reason = 'server_restart', ended_at = ?
                WHERE status = 'active'
                """,
                (timestamp,),
            )
            return int(cursor.rowcount or 0)
