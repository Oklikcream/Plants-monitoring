# Архитектура и внутреннее устройство PlantCare

Документ дополняет [README](../README.md) и описывает, как устроены Linux-приложение, программный GPIO, алгоритмы автоматики, REST API, хранилище и Android-клиент.

## 1. Общая схема

```text
┌──────────────────────────── Android-приложение (Java) ────────────────────────────┐
│  MainActivity (BottomNavigationView)                                              │
│    ├── DashboardFragment ──┐                                                      │
│    ├── ControlFragment ────┤── ApiClient (OkHttp, фоновый пул + Handler) ──┐      │
│    ├── HistoryFragment ────┤                                               │      │
│    ├── SettingsFragment ───┘                                               │      │
│    └── SensorSimulationDialog (BottomSheetDialogFragment)                  │      │
│  AppPrefs (SharedPreferences: base_url)                                    │      │
└────────────────────────────────────────────────────────────────────────────┼──────┘
                                                                             │ HTTP/JSON
                                                                    /api/v1/* ▼
┌──────────────────────────── Linux-приложение (Python) ────────────────────────────┐
│  FastAPI (app/main.py): маршруты, валидация Pydantic, обработчики ошибок, CORS    │
│      │ Depends(get_system)                                                        │
│      ▼                                                                            │
│  PlantSystem (app/system.py) ────────────────────────────────► Database (SQLite)  │
│      │  ├── PlantSimulator (app/simulation.py)                                     │
│      │  ├── автоматика: полив, климат                                              │
│      │  └── ручные команды, настройки, сброс                                       │
│      ▼                                                                            │
│  Hardware (app/hardware.py): SoilMoistureSensor, TemperatureSensor, LightSensor,  │
│                              Pump, GrowLight, Fan                                  │
│      ▼                                                                            │
│  VirtualGPIO (app/gpio.py): 3 аналоговых входа (АЦП), 3 цифровых выхода, журнал   │
└───────────────────────────────────────────────────────────────────────────────────┘
```

* Фоновая задача (`asyncio` + `asyncio.to_thread`) вызывает `PlantSystem.tick(dt)` каждые `tick_interval_sec` секунд (по умолчанию 1 с).
* Все синхронные эндпоинты FastAPI выполняются в пуле потоков; `PlantSystem` защищает состояние `threading.RLock`.
* `Database` открывает отдельное SQLite-соединение на каждую операцию и использует собственный `RLock`, поэтому обращения из потока симуляции и потоков HTTP-запросов безопасны.

## 2. Программная эмуляция GPIO (`app/gpio.py`)

`VirtualGPIO` — потокобезопасная шина виртуальных пинов. Пин имеет номер, имя, режим и текущие значения; история изменений хранится в кольцевом журнале (`LOG_CAPACITY = 1000`).

| Режим | Методы | Назначение |
|---|---|---|
| `input` | `setup_input`, `analog_read` (0…1), `analog_read_raw` (0…1023), `analog_write` | аналоговый вход АЦП для датчиков |
| `output` | `setup_output`, `digital_write(bool)`, `digital_read()` | цифровой выход реле (active-high) |
| `pwm` | `setup_pwm`, `pwm_write(duty 0…1)`, `pwm_read` | ШИМ-выход (в прототипе не используется устройствами, но входит в эмуляцию) |

Особенности:

* `analog_read_raw = round(analog * 1023)` — 10-битный код АЦП;
* запись в пин не в том режиме, повторная конфигурация или обращение к несуществующему пину выбрасывают `GPIOError`;
* журнал (`log(limit)`) фиксирует `setup`, `write` (HIGH/LOW), `pwm`; обновления аналоговых входов не засоряют журнал;
* слушатели (`add_listener`) получают каждое событие журнала;
* `read_all()` возвращает снимок всех пинов, который включается в ответ `/api/v1/state`.

### Карта подключения (`app/hardware.py`)

| Устройство | Пин | Режим | Физический диапазон |
|---|---|---|---|
| Датчик влажности почвы | 0 (ADC0) | input | 0…100 % |
| Датчик температуры | 1 (ADC1) | input | −10…+50 °C |
| Датчик освещённости | 2 (ADC2) | input | 0…2000 лк |
| Насос полива | 17 | output | вкл/выкл; 40 мл/с, +2.5 %/с влажности |
| Фитолампа | 27 | output | вкл/выкл; +300 лк, +1 °C к цели температуры |
| Вентилятор | 22 | output | вкл/выкл; ускоряет теплообмен и испарение |

`AnalogSensor` преобразует физическую величину в нормализованный сигнал АЦП и обратно (`write_physical`, `read`, `raw`). `RelayActuator` инкапсулирует цифровой выход; `Pump`, `GrowLight`, `Fan` — его наследники.

Чтобы перейти на реальное оборудование, достаточно реализовать класс с тем же интерфейсом, что и `VirtualGPIO` (например, через `gpiozero`/`libgpiod`), и подставить его в `PlantSystem`; логика автоматики и API не изменятся.

## 3. Физическая модель (`app/simulation.py`)

Виртуальные часы стартуют с 09:00 (`INITIAL_SIM_MINUTES = 540`) и увеличиваются на `dt / 60` минут за шаг. Начальные показания: влажность 55 %, температура 23.5 °C, освещённость 650 лк.

```
daylight(m) = 0, если m < 360 или m > 1080,
              sin(π · (m − 360) / 720) иначе           (06:00…18:00)
T_env       = 21 + 5 · daylight                        (°C)
L_target    = 850 · daylight + (300 при включённой лампе)   (лк)
T_target    = T_env + (1.0 при включённой лампе)       (°C)
```

Шаг `tick(dt)`:

1. Читает текущие значения датчиков через АЦП (`soil.read()`, `temperature.read()`, `light.read()`).
2. Влажность:
   `evap = (0.005 + 0.00025·max(T, 0) + 0.000006·max(L, 0)) · (1.10 если вентилятор включён)`,
   `M += (2.5 если насос включён иначе 0)·dt − evap·dt + шум`.
3. Освещённость: `L += (L_target − L)·(1 − exp(−dt/6)) + шум`.
4. Температура: `T += (T_target − T)·(1 − exp(−dt/τ)) + шум`, где `τ = 20 с` при работающем вентиляторе и `90 с` иначе.
5. Значения ограничиваются диапазонами датчиков и записываются в АЦП через `write_physical`.

Шум моделируется гауссовым распределением с малой дисперсией; в тестах используется фиксированный seed. При ручном изменении показаний (`set_environment`) новые значения сразу записываются в датчики, после чего среда продолжает эволюционировать от них.

## 4. Ядро и автоматика (`app/system.py`)

### 4.1. Шаг `PlantSystem.tick(dt, now)`

1. `_sim_time += dt`.
2. `PlantSimulator.tick(dt, pump_on, grow_light_on, fan_on)` — физика использует состояние устройств на начало шага.
3. Если насос работал: `_pump_elapsed += dt`, затем `_check_pump_stop(now)`.
4. `_apply_automation(now, allow_start=not stopped_this_tick)` — остановка/запуск автополива и климат-контроль.
5. Накопление времени измерения; при достижении `measurement_interval_sec` вызывается `_record_measurement(now)` (каждые 1000 измерений выполняется очистка до 20 000 последних).
6. `_build_state(now)` формирует `SystemState`.

Запрет `allow_start` на шаге, где насос только что остановился, не позволяет автоматике мгновенно перезапустить цикл (даже при нулевой паузе) в том же шаге.

### 4.2. Автополив

Поля состояния насоса: `_pump_source` (`auto`/`manual`), `_pump_event_id`, `_pump_started_at`, `_pump_elapsed`, `_pump_limit` (лимит длительности), `_pump_moisture_before`. Пауза: `_last_watering_end_sim` (момент в условном времени симуляции) и `_last_watering_end_at` (календарное время).

**Запуск** (`_apply_automation`):

```text
если allow_start
   и auto_watering_enabled
   и насос выключен
   и moisture < moisture_low_threshold
   и (_sim_time − _last_watering_end_sim) ≥ watering_cooldown_sec:
       _start_pump("auto", max_watering_duration_sec, now)
```

**Остановка** (`_check_pump_stop` для активного цикла):

| Условие | `stop_reason` |
|---|---|
| `source == auto` и `moisture >= moisture_high_threshold` | `target_reached` |
| `source == auto` и `_pump_elapsed >= _pump_limit` | `max_duration` |
| `source == manual` и `_pump_elapsed >= _pump_limit` | `manual_timer` |

Дополнительно `_apply_automation` останавливает автоцикл с `auto_disabled`, если автополив выключили, и с `target_reached`, если влажность уже выше верхнего порога (например, после ручного изменения датчика или порогов). Ручная команда `off` останавливает насос с `manual_stop`.

При старте насоса в БД создаётся событие со статусом `active`; при остановке оно дополняется `ended_at`, `duration_sec`, `status="completed"`, `stop_reason`, `moisture_after`, `volume_ml = 40 · duration_sec`. После остановки фиксируется момент окончания для расчёта паузы.

**Ручной полив** (`manual_pump_on`): длительность 1…120 с (по умолчанию 10), при уже работающем насосе — `ConflictError` (HTTP 409). `manual_pump_off` идемпотентен: если насос выключен, просто возвращает состояние.

### 4.3. Автоклимат

При `auto_climate_enabled = true`:

```text
если лампа выключена и L < light_low_threshold:  включить лампу
иначе если лампа включена и L > light_high_threshold: выключить лампу

если вентилятор выключен и T > temperature_high_threshold: включить
иначе если вентилятор включён и T < temperature_low_threshold: выключить
```

При отключении автоклимата (`true → false`) лампа и вентилятор выключаются; при выключенном автоклимате они управляются вручную через `POST /api/v1/devices/{grow_light|fan}`. Повторное включение автоклимата сразу применяет правила гистерезиса к текущим показаниям.

### 4.4. Обновление настроек

`update_settings(patch)`:

1. Берёт текущие настройки, накладывает только переданные поля (`exclude_unset=True`).
2. Валидирует объединённый объект `Settings` (границы полей и соотношения порогов); при ошибке выбрасывает `DomainValidationError` (HTTP 422) и не сохраняет изменения.
3. Сохраняет настройки в SQLite и сразу вызывает `_apply_automation(now)`, поэтому новые пороги/режимы действуют немедленно.

### 4.5. Статусы растения

* `moisture`: `dry` при `M < low`; `wet` при `M > min(100, high + 5)` (запас 5 % на перерегулирование при инерционном останове насоса); иначе `optimal`.
* `temperature`: `cold` при `T < 18 °C`; `hot` при `T > temperature_high_threshold`; иначе `comfortable`.
* `light`: `low` при `L < light_low_threshold`; `excess` при `L > 1200 лк`; иначе `optimal`.
* `overall`: `watering`, если насос включён; `attention`, если есть любой статус `dry/wet/cold/hot/low/excess`; иначе `ok`.
* `auto.watering_phase`: `watering` при работающем насосе; `cooldown`, если автополив включён, влажность ниже нижнего порога и пауза ещё не истекла; иначе `idle`.

### 4.6. Восстановление после перезапуска

При инициализации `PlantSystem` вызывает `Database.recover_active_events(now)`: все события со статусом `active` переводятся в `interrupted` с `stop_reason="server_restart"` и `ended_at=now`. Насос создаётся выключенным. При штатном завершении (`shutdown`) активный насос выключается с причиной `shutdown`, событие закрывается как `completed`.

## 5. REST API (`app/main.py`)

Приложение создаётся фабрикой `create_app(config)`, что позволяет тестам подменять путь к БД и отключать фоновый цикл. В `lifespan` создаются `Database` и `PlantSystem`, запускается/останавливается задача симуляции.

### 5.1. Эндпоинты

| Метод и путь | Тело запроса | Ответ |
|---|---|---|
| `GET /api/v1/health` | — | `HealthResponse` |
| `GET /api/v1/state` | — | `SystemState` |
| `GET /api/v1/gpio?log_limit=100` | — | `GpioSnapshot` |
| `GET /api/v1/measurements?limit=100&since=...` | — | `MeasurementList` |
| `GET /api/v1/watering-events?limit=50` | — | `WateringEventList` |
| `GET /api/v1/settings` | — | `Settings` |
| `PUT /api/v1/settings` | `SettingsUpdate` (все поля необязательны) | `Settings` |
| `POST /api/v1/pump` | `PumpCommand` | `SystemState` |
| `POST /api/v1/devices/{device}` | `DeviceCommand` | `SystemState` |
| `POST /api/v1/simulation/sensors` | `SensorSimulationUpdate` | `SystemState` |
| `POST /api/v1/simulation/reset` | — | `SystemState` |

Вне префикса доступен алиас `GET /health` → тот же `HealthResponse` (для внешних health-check инструментов, опрашивающих корень `/health`).

Ограничения query-параметров: `measurements.limit` 1…1000, `watering-events.limit` 1…200, `gpio.log_limit` 0…1000. `since` — ISO 8601; наивное время трактуется как UTC. Измерения возвращаются в хронологическом порядке (старые → новые), события полива — новые → старые.

### 5.2. Пример `GET /api/v1/state`

```json
{
  "timestamp": "2026-05-01T09:00:03.000Z",
  "sensors": {"soil_moisture": 37.47, "temperature": 23.43, "light": 629.27, "timestamp": "2026-05-01T09:00:03.000Z"},
  "pump": {
    "on": true, "source": "auto", "elapsed_sec": 3.0, "remaining_sec": 17.0,
    "duration_limit_sec": 20.0, "flow_ml_per_sec": 40.0, "started_at": "2026-05-01T09:00:00.000Z"
  },
  "devices": {
    "pump": {"on": true, "pin": 17, "auto_controlled": true},
    "grow_light": {"on": false, "pin": 27, "auto_controlled": true},
    "fan": {"on": false, "pin": 22, "auto_controlled": true}
  },
  "auto": {
    "watering_enabled": true, "climate_enabled": true, "watering_phase": "watering",
    "cooldown_remaining_sec": 0.0, "last_watering_end": null
  },
  "plant": {"overall": "watering", "moisture": "optimal", "temperature": "comfortable", "light": "optimal"},
  "settings": {
    "auto_watering_enabled": true,
    "moisture_low_threshold": 35.0, "moisture_high_threshold": 65.0,
    "max_watering_duration_sec": 20, "watering_cooldown_sec": 20,
    "auto_climate_enabled": true,
    "light_low_threshold": 250.0, "light_high_threshold": 450.0,
    "temperature_low_threshold": 24.0, "temperature_high_threshold": 28.0
  },
  "simulation": {
    "sim_time": "09:00", "day_period": "day", "tick_interval_sec": 1.0,
    "measurement_interval_sec": 2.0, "moisture_gain_per_sec": 2.5, "pump_flow_ml_per_sec": 40.0
  },
  "gpio": [
    {"pin": 0, "name": "soil_moisture", "mode": "input", "digital": 1, "analog": 0.3747, "analog_raw": 383, "pwm_duty": 0.0, "pwm_frequency_hz": 1000.0, "last_changed": "..."},
    {"pin": 17, "name": "pump", "mode": "output", "digital": 1, "analog": 0.0, "analog_raw": 0, "pwm_duty": 0.0, "pwm_frequency_hz": 1000.0, "last_changed": "..."}
  ]
}
```

### 5.3. Команды и ошибки

```http
POST /api/v1/pump
{"action": "on", "duration_sec": 10}
→ 200 SystemState (pump.on=true, source="manual", remaining_sec≈10)

POST /api/v1/pump
{"action": "on"}            # пока насос работает
→ 409 {"detail": "Насос уже работает (автоматически). Сначала остановите текущий полив."}

POST /api/v1/devices/fan
{"on": true}                # при auto_climate_enabled=true
→ 409 {"detail": "Устройство управляется автоматикой. Отключите автоклимат ..."}

PUT /api/v1/settings
{"moisture_low_threshold": 80, "moisture_high_threshold": 70}
→ 422 {"detail": "Нижний порог влажности должен быть меньше верхнего"}
```

Стандартная валидация Pydantic (типы, диапазоны, лишние поля) возвращает 422 с массивом ошибок FastAPI; доменные ошибки (`ConflictError`, `NotFoundError`, `DomainValidationError`) — JSON `{"detail": "..."}` с кодами 409/404/422. CORS открыт для всех источников (прототип).

## 6. Хранилище (`app/database.py`)

```sql
CREATE TABLE measurements (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    timestamp TEXT NOT NULL,
    soil_moisture REAL NOT NULL, temperature REAL NOT NULL, light REAL NOT NULL,
    pump_on INTEGER NOT NULL, grow_light_on INTEGER NOT NULL, fan_on INTEGER NOT NULL
);
CREATE INDEX idx_measurements_timestamp ON measurements(timestamp);

CREATE TABLE watering_events (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    started_at TEXT NOT NULL, ended_at TEXT, duration_sec REAL,
    trigger_type TEXT NOT NULL CHECK (trigger_type IN ('auto','manual')),
    status TEXT NOT NULL CHECK (status IN ('active','completed','interrupted')),
    stop_reason TEXT, moisture_before REAL NOT NULL, moisture_after REAL,
    volume_ml REAL, max_duration_sec REAL
);

CREATE TABLE settings (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    payload TEXT NOT NULL,      -- JSON всех полей Settings
    updated_at TEXT NOT NULL
);
```

* Временные метки — строки UTC `YYYY-MM-DDTHH:MM:SS.mmmZ`, что позволяет сравнивать их лексикографически в `since`-фильтре.
* SQLite работает в режиме WAL с `synchronous=NORMAL`; соединение открывается на операцию, что исключает разделение одного соединения между потоками.
* Настройки читаются при старте; при повреждённом/несовместимом JSON используется модель по умолчанию с предупреждением в лог.

## 7. Android-приложение

### 7.1. Пакеты и классы

| Класс | Ответственность |
|---|---|
| `MainActivity` | нижняя навигация, edge-to-edge insets, переключение фрагментов, сохранение выбранной вкладки, кнопка «Назад» возвращает на «Мониторинг» |
| `AppPrefs` | адрес сервера в `SharedPreferences`, нормализация (`http://` при отсутствии схемы, удаление `/` в конце), проверка через `HttpUrl` |
| `api.ApiClient` | синглтон OkHttp: `getState`, `getMeasurements`, `getWateringEvents`, `getSettings`, `updateSettings`, `pumpOn`, `pumpOff`, `setDevice`, `setSensors`, `resetSimulation`, `checkHealth`; таймауты 4/8 с; ошибки парсятся из `detail` |
| `model.Settings`, `SystemState`, `Measurement`, `WateringEvent`, `Health` | ручной разбор JSON (`org.json`) и сериализация настроек; вложенные классы `SystemState` повторяют структуру ответа `/state` |
| `util.Formats` | разбор ISO-меток (`OffsetDateTime`/`Instant`), форматирование дат, чисел, объёмов, статусов и причин остановки на русском |
| `ui.BaseFragment` | `Handler`-поллинг с автоматической отменой в `onDestroyView`, показ `Snackbar` |
| `ui.DashboardFragment` | мониторинг: `GET /state` каждые 3 с, свайп-обновление, плашка ошибки, карточка состояния, датчики, оборудование, виртуальные часы |
| `ui.ControlFragment` | ручной полив, переключатель автополива, ручное управление лампой/вентилятором; опрос каждые 2 с; блокировка кнопок на время команд |
| `ui.HistoryFragment` | `GET /measurements?limit=100` и `GET /watering-events?limit=50` каждые 5 с; `TabLayout` «Показания/Поливы», `MaterialButtonToggleGroup` метрик, `LineChartView`, статистика, `RecyclerView` |
| `ui.SettingsFragment` | загрузка/сохранение настроек, слайдеры с автоматическим соблюдением зазора между порогами, проверка и сохранение адреса сервера, сброс к значениям по умолчанию |
| `ui.SensorSimulationDialog` | `BottomSheetDialogFragment`: ползунки показаний, `POST /simulation/sensors` или `/simulation/reset`, результат через `FragmentResult` |
| `ui.LineChartView` | собственный `View`: сглаженная линия (кубические Безье), градиентная заливка, сетка, подписи Y и времени X, точки, состояние «Нет данных» |
| `ui.MeasurementAdapter`, `ui.WateringAdapter` | списки измерений и событий полива; цветные плашки статусов |

### 7.2. Потоки и жизненный цикл

* `ApiClient.execute` кладёт запрос в `ExecutorService` (3 потока), OkHttp выполняет синхронный вызов, результат или ошибка публикуются в главный `Looper` через `Handler`.
* Фрагменты запускают опрос в `onResume`, останавливают в `onPause` и `onDestroyView`; колбэки проверяют `isAdded()` и `getView() != null`.
* В `ControlFragment` счётчик `pendingRequests` блокирует фоновый опрос на время команд, а `bindingUi` защищает переключатели от ложных срабатываний при программной установке состояния.
* В `SettingsFragment` флаг `dirty` не даёт фоновой загрузке при `onResume` затереть несохранённые правки; `autoWateringEnabled` не редактируется на экране настроек и сохраняется из загруженного объекта.
* Слайдеры настроек:

| Параметр | Шкала | Шаг | Зазор |
|---|---|---|---|
| нижний/верхний порог влажности | 0…95 / 5…100 % | 5 | ≥ 5 % |
| макс. длительность | 5…60 с | 5 | — |
| пауза | 0…120 с | 5 | — |
| пороги лампы | 0…600 / 50…1000 лк | 25 | ≥ 50 лк |
| пороги вентилятора | 15…30 / 20…40 °C | 1 | ≥ 2 °C |

При движении одного ползунка второй автоматически сдвигается, сохраняя зазор; при загрузке значения с сервера приводятся к ближайшему допустимому шагу.

### 7.3. Интерфейс и ресурсы

* Тема `Theme.PlantCare` на базе `Theme.Material3.Light.NoActionBar`, палитра: зелёный `#1F6F43`, вода `#1E88E5`, температура `#E8730C`, свет `#D99A00`.
* Все иконки — векторные drawable; адаптивная иконка запуска с монохромным слоем.
* Edge-to-edge: `WindowCompat.setDecorFitsSystemWindows(false)`, прозрачные системные панели, тёмные иконки, отступы из `WindowInsetsCompat.Type.systemBars()` (верх — у корня, низ — у `BottomNavigationView`).
* Карточки — `MaterialCardView` со стилем `Widget.PlantCare.Card`; кнопки — стили `Widget.PlantCare.Button*`; переключатели — `MaterialSwitch`; ползунки — `Slider`; поля ввода — `TextInputLayout`/`TextInputEditText`.
* Для локального HTTP в манифесте включён `android:usesCleartextTraffic="true"`; разрешения — `INTERNET`, `ACCESS_NETWORK_STATE`.

## 8. Тестирование и проверка

* Python: 31 тест (`pytest`), фиктивные часы `FakeClock` и фиксированный seed обеспечивают детерминированность; API-тесты используют `TestClient` с отключённым фоновым циклом и ручными шагами `system.tick(1.0)`.
* Android: 9 тестов (`testDebugUnitTest`):
  * `FormatsTest` — 4 теста форматирования и нормализации URL;
  * `ModelParsingTest` — 3 теста разбора фикстур, снятых с реального FastAPI-приложения (`state_sample.json`, `measurements_sample.json`, `events_sample.json`, `health_sample.json`);
  * `MainActivityTest` — 2 Robolectric-теста: запуск Activity, инфляция всех вкладок и нижнего листа датчиков.
* Сборка: `assembleDebug` (AGP 8.7.3, Gradle 8.9, JDK 17, compileSdk 35); `lintDebug` — 0 ошибок.
* Визуальная проверка экранов выполнена через Robolectric Native Graphics (скриншоты в `docs/screenshots/`).

## 9. Ограничения прототипа

* GPIO, датчики и физическая модель находятся в памяти одного процесса; нет реального оборудования и калибровки.
* Нет аутентификации, авторизации и шифрования трафика; CORS открыт. Прототип предназначен для локальной демонстрации.
* Android-клиент использует периодический опрос, а не push/WebSocket; история ограничена последними 100 измерениями на графике и 50 событиями полива в списке (API позволяет больше).
* Один экземпляр системы обслуживает одно растение; расписания по времени суток, несколько зон и уведомления не реализованы.
