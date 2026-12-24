#!/usr/bin/env python3
"""Запуск Linux-приложения PlantCare (FastAPI + Uvicorn)."""

from __future__ import annotations

import argparse
import logging
import os
import sys

import uvicorn


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="PlantCare — сервер мониторинга растений и автополива")
    parser.add_argument("--host", default=os.getenv("PLANT_HOST", "0.0.0.0"), help="Адрес прослушивания (по умолчанию 0.0.0.0)")
    parser.add_argument("--port", type=int, default=int(os.getenv("PLANT_PORT", "8000")), help="Порт (по умолчанию 8000)")
    parser.add_argument("--reload", action="store_true", help="Автоперезапуск при изменении кода (для разработки)")
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s | %(levelname)-8s | %(name)s | %(message)s",
        datefmt="%H:%M:%S",
    )
    print(f"PlantCare API: http://{args.host}:{args.port}  (Swagger UI: http://localhost:{args.port}/docs)")
    uvicorn.run(
        "app.main:app",
        host=args.host,
        port=args.port,
        reload=args.reload,
        log_level="info",
    )


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(0)
