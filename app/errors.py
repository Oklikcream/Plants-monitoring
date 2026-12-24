"""Доменные исключения, преобразуемые API в HTTP-ответы."""

from __future__ import annotations


class PlantError(Exception):
    """Базовое исключение предметной области."""


class ConflictError(PlantError):
    """Операция конфликтует с текущим состоянием системы (HTTP 409)."""


class NotFoundError(PlantError):
    """Запрошенный объект не найден (HTTP 404)."""


class DomainValidationError(PlantError):
    """Некорректные данные предметной области (HTTP 422)."""
