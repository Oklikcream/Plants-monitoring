"""Тесты программной эмуляции GPIO и виртуальных устройств."""

from __future__ import annotations

import pytest

from app.gpio import GPIOError, GPIOMode, VirtualGPIO
from app.hardware import (
    FAN_PIN,
    GROW_LIGHT_PIN,
    LIGHT_PIN,
    PUMP_PIN,
    SOIL_MOISTURE_PIN,
    TEMPERATURE_PIN,
    Fan,
    GrowLight,
    LightSensor,
    Pump,
    SoilMoistureSensor,
    TemperatureSensor,
)


def test_output_pin_digital_write_and_read():
    gpio = VirtualGPIO()
    gpio.setup_output(PUMP_PIN, "pump")
    assert gpio.digital_read(PUMP_PIN) is False
    assert gpio.get_pin(PUMP_PIN).mode == GPIOMode.OUTPUT.value

    gpio.digital_write(PUMP_PIN, True)
    assert gpio.digital_read(PUMP_PIN) is True
    assert gpio.get_pin(PUMP_PIN).digital == 1

    gpio.digital_write(PUMP_PIN, False)
    assert gpio.digital_read(PUMP_PIN) is False


def test_input_pin_analog_scaling_and_raw_code():
    gpio = VirtualGPIO()
    gpio.setup_input(SOIL_MOISTURE_PIN, "soil_moisture")
    gpio.analog_write(SOIL_MOISTURE_PIN, 0.5)
    assert gpio.analog_read(SOIL_MOISTURE_PIN) == pytest.approx(0.5)
    assert gpio.analog_read_raw(SOIL_MOISTURE_PIN) == 512  # 0.5 * 1023 = 511.5 → 512

    gpio.analog_write(SOIL_MOISTURE_PIN, 1.7)  # значение ограничивается диапазоном 0…1
    assert gpio.analog_read(SOIL_MOISTURE_PIN) == pytest.approx(1.0)
    assert gpio.analog_read_raw(SOIL_MOISTURE_PIN) == 1023


def test_pwm_output():
    gpio = VirtualGPIO()
    gpio.setup_pwm(18, "dimmer", frequency_hz=500)
    assert gpio.pwm_read(18) == 0.0
    gpio.pwm_write(18, 0.4)
    assert gpio.pwm_read(18) == pytest.approx(0.4)
    assert gpio.digital_read(18) is True
    pin = gpio.get_pin(18)
    assert pin.mode == "pwm"
    assert pin.pwm_frequency_hz == 500
    gpio.pwm_write(18, 0.0)
    assert gpio.digital_read(18) is False


def test_mode_and_configuration_errors():
    gpio = VirtualGPIO()
    with pytest.raises(GPIOError):
        gpio.digital_write(99, True)

    gpio.setup_input(1, "sensor")
    with pytest.raises(GPIOError):
        gpio.digital_write(1, True)  # это вход, а не выход
    with pytest.raises(GPIOError):
        gpio.analog_read(PUMP_PIN)  # пин ещё не настроен
    with pytest.raises(GPIOError):
        gpio.setup_input(1, "duplicate")

    gpio.setup_output(PUMP_PIN, "pump")
    with pytest.raises(GPIOError):
        gpio.analog_read(PUMP_PIN)  # цифровой выход не является АЦП-входом
    with pytest.raises(GPIOError):
        gpio.pwm_write(PUMP_PIN, 0.5)


def test_log_and_listeners():
    gpio = VirtualGPIO()
    events = []
    gpio.add_listener(events.append)
    gpio.setup_output(PUMP_PIN, "pump")
    gpio.digital_write(PUMP_PIN, True)
    gpio.digital_write(PUMP_PIN, False)

    log = gpio.log()
    assert [(entry.action, entry.value) for entry in log] == [
        ("setup", "output"),
        ("write", "HIGH"),
        ("write", "LOW"),
    ]
    assert len(events) == 3
    assert len(gpio.log(limit=1)) == 1
    assert gpio.log(limit=0) == []


def test_analog_sensors_scale_physical_values_through_adc():
    gpio = VirtualGPIO()
    soil = SoilMoistureSensor(gpio, SOIL_MOISTURE_PIN, initial=55.0)
    temperature = TemperatureSensor(gpio, TEMPERATURE_PIN, initial=23.5)
    light = LightSensor(gpio, LIGHT_PIN, initial=650.0)

    assert soil.read() == pytest.approx(55.0)
    assert temperature.read() == pytest.approx(23.5)
    assert light.read() == pytest.approx(650.0)

    soil.write_physical(80.0)
    temperature.write_physical(30.0)
    light.write_physical(1000.0)
    assert soil.read() == pytest.approx(80.0)
    assert temperature.read() == pytest.approx(30.0)
    assert light.read() == pytest.approx(1000.0)

    # Проверка, что значения действительно проходят через АЦП (0…1023).
    assert soil.raw() == int(round(0.8 * 1023))
    assert temperature.raw() == int(round((30.0 + 10.0) / 60.0 * 1023))
    assert light.raw() == 512  # 1000 / 2000 * 1023 = 511.5 → 512


def test_analog_sensors_clamp_out_of_range_values():
    gpio = VirtualGPIO()
    soil = SoilMoistureSensor(gpio, initial=55.0)
    temperature = TemperatureSensor(gpio, initial=23.5)
    light = LightSensor(gpio, initial=650.0)

    soil.write_physical(150.0)
    temperature.write_physical(-100.0)
    light.write_physical(5000.0)
    assert soil.read() == pytest.approx(100.0)
    assert temperature.read() == pytest.approx(-10.0)
    assert light.read() == pytest.approx(2000.0)


def test_relay_actuators_switch_gpio_pins():
    gpio = VirtualGPIO()
    pump = Pump(gpio, PUMP_PIN)
    lamp = GrowLight(gpio, GROW_LIGHT_PIN)
    fan = Fan(gpio, FAN_PIN)

    for device, pin in ((pump, PUMP_PIN), (lamp, GROW_LIGHT_PIN), (fan, FAN_PIN)):
        assert device.is_on is False
        assert gpio.get_pin(pin).mode == "output"
        device.on()
        assert device.is_on is True
        assert gpio.digital_read(pin) is True
        device.off()
        assert device.is_on is False
        assert gpio.digital_read(pin) is False
