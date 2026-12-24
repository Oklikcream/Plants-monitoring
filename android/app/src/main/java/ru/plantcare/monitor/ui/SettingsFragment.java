package ru.plantcare.monitor.ui;

import android.os.Bundle;
import android.text.Editable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.google.android.material.textfield.TextInputEditText;

import java.util.Locale;

import ru.plantcare.monitor.AppPrefs;
import ru.plantcare.monitor.R;
import ru.plantcare.monitor.api.ApiClient;
import ru.plantcare.monitor.model.Health;
import ru.plantcare.monitor.model.Settings;

/** Экран настроек: адрес сервера, пороги автополива и параметры автоклимата. */
public class SettingsFragment extends BaseFragment {
    private static final float MOISTURE_GAP = 5f;
    private static final float LIGHT_GAP = 50f;
    private static final float TEMPERATURE_GAP = 2f;

    private TextInputEditText etServerUrl;
    private MaterialButton btnTestConnection;
    private MaterialButton btnSaveUrl;
    private MaterialButton btnSaveSettings;
    private MaterialButton btnResetDefaults;
    private TextView tvConnectionStatus;

    private TextView tvLowLabel;
    private TextView tvHighLabel;
    private TextView tvMaxDurationLabel;
    private TextView tvCooldownLabel;
    private TextView tvLightLowLabel;
    private TextView tvLightHighLabel;
    private TextView tvTempLowLabel;
    private TextView tvTempHighLabel;

    private Slider sliderLow;
    private Slider sliderHigh;
    private Slider sliderMaxDuration;
    private Slider sliderCooldown;
    private Slider sliderLightLow;
    private Slider sliderLightHigh;
    private Slider sliderTempLow;
    private Slider sliderTempHigh;
    private MaterialSwitch switchAutoClimate;

    private Settings loadedSettings;
    private boolean bindingUi;
    private boolean dirty;
    private boolean loading;
    private boolean saving;
    private boolean testing;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        return inflater.inflate(R.layout.fragment_settings, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        etServerUrl = view.findViewById(R.id.etServerUrl);
        btnTestConnection = view.findViewById(R.id.btnTestConnection);
        btnSaveUrl = view.findViewById(R.id.btnSaveUrl);
        btnSaveSettings = view.findViewById(R.id.btnSaveSettings);
        btnResetDefaults = view.findViewById(R.id.btnResetDefaults);
        tvConnectionStatus = view.findViewById(R.id.tvConnectionStatus);

        tvLowLabel = view.findViewById(R.id.tvLowLabel);
        tvHighLabel = view.findViewById(R.id.tvHighLabel);
        tvMaxDurationLabel = view.findViewById(R.id.tvMaxDurationLabel);
        tvCooldownLabel = view.findViewById(R.id.tvCooldownLabel);
        tvLightLowLabel = view.findViewById(R.id.tvLightLowLabel);
        tvLightHighLabel = view.findViewById(R.id.tvLightHighLabel);
        tvTempLowLabel = view.findViewById(R.id.tvTempLowLabel);
        tvTempHighLabel = view.findViewById(R.id.tvTempHighLabel);

        sliderLow = view.findViewById(R.id.sliderLow);
        sliderHigh = view.findViewById(R.id.sliderHigh);
        sliderMaxDuration = view.findViewById(R.id.sliderMaxDuration);
        sliderCooldown = view.findViewById(R.id.sliderCooldown);
        sliderLightLow = view.findViewById(R.id.sliderLightLow);
        sliderLightHigh = view.findViewById(R.id.sliderLightHigh);
        sliderTempLow = view.findViewById(R.id.sliderTempLow);
        sliderTempHigh = view.findViewById(R.id.sliderTempHigh);
        switchAutoClimate = view.findViewById(R.id.switchAutoClimate);

        etServerUrl.setText(AppPrefs.getBaseUrl(appContext()));

        setupSliders();
        switchAutoClimate.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!bindingUi) {
                dirty = true;
            }
        });

        btnTestConnection.setOnClickListener(v -> testConnection());
        btnSaveUrl.setOnClickListener(v -> saveServerUrl());
        btnSaveSettings.setOnClickListener(v -> saveSettings());
        btnResetDefaults.setOnClickListener(v -> {
            bindingUi = true;
            fillControls(new Settings());
            bindingUi = false;
            dirty = true;
            updateLabels();
            showSnack("Подставлены значения по умолчанию. Нажмите «Сохранить настройки».");
        });
    }

    private void setupSliders() {
        sliderLow.addOnChangeListener((slider, value, fromUser) -> {
            if (!fromUser) {
                return;
            }
            bindingUi = true;
            if (value > sliderHigh.getValue() - MOISTURE_GAP) {
                sliderHigh.setValue(Math.min(100f, value + MOISTURE_GAP));
            }
            bindingUi = false;
            updateLabels();
            dirty = true;
        });
        sliderHigh.addOnChangeListener((slider, value, fromUser) -> {
            if (!fromUser) {
                return;
            }
            bindingUi = true;
            if (value < sliderLow.getValue() + MOISTURE_GAP) {
                sliderLow.setValue(Math.max(0f, value - MOISTURE_GAP));
            }
            bindingUi = false;
            updateLabels();
            dirty = true;
        });
        sliderMaxDuration.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) {
                updateLabels();
                dirty = true;
            }
        });
        sliderCooldown.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) {
                updateLabels();
                dirty = true;
            }
        });
        sliderLightLow.addOnChangeListener((slider, value, fromUser) -> {
            if (!fromUser) {
                return;
            }
            bindingUi = true;
            if (value > sliderLightHigh.getValue() - LIGHT_GAP) {
                sliderLightHigh.setValue(Math.min(1000f, value + LIGHT_GAP));
            }
            bindingUi = false;
            updateLabels();
            dirty = true;
        });
        sliderLightHigh.addOnChangeListener((slider, value, fromUser) -> {
            if (!fromUser) {
                return;
            }
            bindingUi = true;
            if (value < sliderLightLow.getValue() + LIGHT_GAP) {
                sliderLightLow.setValue(Math.max(0f, value - LIGHT_GAP));
            }
            bindingUi = false;
            updateLabels();
            dirty = true;
        });
        sliderTempLow.addOnChangeListener((slider, value, fromUser) -> {
            if (!fromUser) {
                return;
            }
            bindingUi = true;
            if (value > sliderTempHigh.getValue() - TEMPERATURE_GAP) {
                sliderTempHigh.setValue(Math.min(40f, value + TEMPERATURE_GAP));
            }
            bindingUi = false;
            updateLabels();
            dirty = true;
        });
        sliderTempHigh.addOnChangeListener((slider, value, fromUser) -> {
            if (!fromUser) {
                return;
            }
            bindingUi = true;
            if (value < sliderTempLow.getValue() + TEMPERATURE_GAP) {
                sliderTempLow.setValue(Math.max(15f, value - TEMPERATURE_GAP));
            }
            bindingUi = false;
            updateLabels();
            dirty = true;
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!dirty && !saving) {
            loadSettings(false);
        }
    }

    // ------------------------------------------------------------------ загрузка и сохранение настроек
    private void loadSettings(boolean showError) {
        if (loading) {
            return;
        }
        loading = true;
        btnSaveSettings.setEnabled(false);
        ApiClient.get().getSettings(appContext(), new ApiClient.Callback<Settings>() {
            @Override
            public void onSuccess(Settings data) {
                loading = false;
                if (!isAdded() || getView() == null) {
                    return;
                }
                applySettingsToUi(data);
                btnSaveSettings.setEnabled(true);
            }

            @Override
            public void onError(String message) {
                loading = false;
                if (!isAdded() || getView() == null) {
                    return;
                }
                btnSaveSettings.setEnabled(loadedSettings != null);
                setConnectionStatus("Не удалось загрузить настройки: " + message, R.color.error);
                if (showError) {
                    showSnack(message);
                }
            }
        });
    }

    private void applySettingsToUi(Settings settings) {
        loadedSettings = settings.copy();
        bindingUi = true;
        fillControls(settings);
        bindingUi = false;
        dirty = false;
        updateLabels();
        btnSaveSettings.setEnabled(!saving);
        btnSaveSettings.setText(R.string.save_settings);
    }

    private void fillControls(Settings settings) {
        sliderLow.setValue(snap((float) settings.moistureLowThreshold, 0f, 95f, 5f));
        sliderHigh.setValue(snap((float) settings.moistureHighThreshold, 5f, 100f, 5f));
        if (sliderLow.getValue() > sliderHigh.getValue() - MOISTURE_GAP) {
            sliderHigh.setValue(Math.min(100f, sliderLow.getValue() + MOISTURE_GAP));
        }

        sliderMaxDuration.setValue(snap(settings.maxWateringDurationSec, 5f, 60f, 5f));
        sliderCooldown.setValue(snap(settings.wateringCooldownSec, 0f, 120f, 5f));

        sliderLightLow.setValue(snap((float) settings.lightLowThreshold, 0f, 600f, 25f));
        sliderLightHigh.setValue(snap((float) settings.lightHighThreshold, 50f, 1000f, 25f));
        if (sliderLightLow.getValue() > sliderLightHigh.getValue() - LIGHT_GAP) {
            sliderLightHigh.setValue(Math.min(1000f, sliderLightLow.getValue() + LIGHT_GAP));
        }

        sliderTempLow.setValue(snap((float) settings.temperatureLowThreshold, 15f, 30f, 1f));
        sliderTempHigh.setValue(snap((float) settings.temperatureHighThreshold, 20f, 40f, 1f));
        if (sliderTempLow.getValue() > sliderTempHigh.getValue() - TEMPERATURE_GAP) {
            sliderTempHigh.setValue(Math.min(40f, sliderTempLow.getValue() + TEMPERATURE_GAP));
        }

        switchAutoClimate.setChecked(settings.autoClimateEnabled);
    }

    private static float snap(float value, float min, float max, float step) {
        float clamped = Math.max(min, Math.min(max, value));
        float steps = Math.round((clamped - min) / step);
        return Math.max(min, Math.min(max, min + steps * step));
    }

    private void updateLabels() {
        tvLowLabel.setText(String.format(Locale.getDefault(),
                "Порог включения полива: %.0f%%", sliderLow.getValue()));
        tvHighLabel.setText(String.format(Locale.getDefault(),
                "Порог отключения полива: %.0f%%", sliderHigh.getValue()));
        tvMaxDurationLabel.setText(String.format(Locale.getDefault(),
                "Максимальная длительность полива: %.0f с", sliderMaxDuration.getValue()));
        tvCooldownLabel.setText(String.format(Locale.getDefault(),
                "Пауза после полива: %.0f с", sliderCooldown.getValue()));
        tvLightLowLabel.setText(String.format(Locale.getDefault(),
                "Лампа: включать ниже %.0f лк", sliderLightLow.getValue()));
        tvLightHighLabel.setText(String.format(Locale.getDefault(),
                "Лампа: выключать выше %.0f лк", sliderLightHigh.getValue()));
        tvTempLowLabel.setText(String.format(Locale.getDefault(),
                "Вентилятор: выключать ниже %.0f °C", sliderTempLow.getValue()));
        tvTempHighLabel.setText(String.format(Locale.getDefault(),
                "Вентилятор: включать выше %.0f °C", sliderTempHigh.getValue()));
    }

    private void saveSettings() {
        if (loadedSettings == null || saving) {
            return;
        }
        if (sliderHigh.getValue() - sliderLow.getValue() < MOISTURE_GAP
                || sliderLightHigh.getValue() - sliderLightLow.getValue() < LIGHT_GAP
                || sliderTempHigh.getValue() - sliderTempLow.getValue() < TEMPERATURE_GAP) {
            showSnack("Проверьте пороги: нижний порог должен быть меньше верхнего.");
            return;
        }

        Settings payload = loadedSettings.copy();
        payload.moistureLowThreshold = sliderLow.getValue();
        payload.moistureHighThreshold = sliderHigh.getValue();
        payload.maxWateringDurationSec = Math.round(sliderMaxDuration.getValue());
        payload.wateringCooldownSec = Math.round(sliderCooldown.getValue());
        payload.lightLowThreshold = sliderLightLow.getValue();
        payload.lightHighThreshold = sliderLightHigh.getValue();
        payload.temperatureLowThreshold = sliderTempLow.getValue();
        payload.temperatureHighThreshold = sliderTempHigh.getValue();
        payload.autoClimateEnabled = switchAutoClimate.isChecked();
        // autoWateringEnabled не редактируется на этом экране и сохраняется как есть.

        saving = true;
        btnSaveSettings.setEnabled(false);
        btnSaveSettings.setText("Сохранение…");
        ApiClient.get().updateSettings(appContext(), payload, new ApiClient.Callback<Settings>() {
            @Override
            public void onSuccess(Settings data) {
                saving = false;
                if (!isAdded() || getView() == null) {
                    return;
                }
                applySettingsToUi(data);
                showSnack("Настройки сохранены");
            }

            @Override
            public void onError(String message) {
                saving = false;
                if (!isAdded() || getView() == null) {
                    return;
                }
                btnSaveSettings.setEnabled(true);
                btnSaveSettings.setText(R.string.save_settings);
                showSnack(message);
            }
        });
    }

    // ------------------------------------------------------------------ адрес сервера
    private void testConnection() {
        if (testing) {
            return;
        }
        final String url = AppPrefs.normalizeBaseUrl(textOf(etServerUrl));
        if (!AppPrefs.isValidBaseUrl(url)) {
            setConnectionStatus("Некорректный адрес. Пример: http://192.168.1.10:8000", R.color.error);
            return;
        }
        testing = true;
        btnTestConnection.setEnabled(false);
        setConnectionStatus("Проверка подключения…", R.color.text_tertiary);
        ApiClient.get().checkHealth(appContext(), url, new ApiClient.Callback<Health>() {
            @Override
            public void onSuccess(Health data) {
                testing = false;
                if (!isAdded() || getView() == null) {
                    return;
                }
                btnTestConnection.setEnabled(true);
                boolean saved = url.equals(AppPrefs.getBaseUrl(appContext()));
                String status = "Подключено · PlantCare API " + data.version + " · сервер доступен"
                        + (saved ? "" : " · не забудьте сохранить адрес");
                setConnectionStatus(status, R.color.success);
                if (loadedSettings == null) {
                    loadSettings(true);
                }
            }

            @Override
            public void onError(String message) {
                testing = false;
                if (!isAdded() || getView() == null) {
                    return;
                }
                btnTestConnection.setEnabled(true);
                setConnectionStatus("Не удалось подключиться: " + message, R.color.error);
            }
        });
    }

    private void saveServerUrl() {
        String url = AppPrefs.normalizeBaseUrl(textOf(etServerUrl));
        if (!AppPrefs.isValidBaseUrl(url)) {
            setConnectionStatus("Некорректный адрес. Пример: http://192.168.1.10:8000", R.color.error);
            return;
        }
        AppPrefs.setBaseUrl(appContext(), url);
        etServerUrl.setText(url);
        dirty = false;
        loadedSettings = null;
        btnSaveSettings.setEnabled(false);
        setConnectionStatus("Адрес сохранён: " + url + ". Загружаем настройки…", R.color.text_tertiary);
        loadSettings(true);
    }

    private static String textOf(TextInputEditText editText) {
        Editable editable = editText.getText();
        return editable == null ? "" : editable.toString();
    }

    private void setConnectionStatus(String text, int colorRes) {
        tvConnectionStatus.setText(text);
        tvConnectionStatus.setTextColor(ContextCompat.getColor(requireContext(), colorRes));
    }
}
