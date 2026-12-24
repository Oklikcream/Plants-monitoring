package ru.plantcare.monitor.ui;

import android.app.Activity;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.Locale;

import ru.plantcare.monitor.MainActivity;
import ru.plantcare.monitor.R;
import ru.plantcare.monitor.api.ApiClient;
import ru.plantcare.monitor.model.Settings;
import ru.plantcare.monitor.model.SystemState;
import ru.plantcare.monitor.util.Formats;

/** Экран управления поливом и исполнительными устройствами. */
public class ControlFragment extends BaseFragment {
    private SwipeRefreshLayout swipeRefresh;
    private TextView tvControlMoisture;
    private TextView tvControlMoistureHint;
    private TextView tvAutoStateBadge;
    private TextView tvPumpRuntime;
    private TextView tvAutoSummary;
    private TextView tvClimateMode;
    private LinearProgressIndicator progressPump;
    private MaterialButtonToggleGroup durationGroup;
    private MaterialButton btnStartPump;
    private MaterialButton btnStopPump;
    private MaterialButton btnEditThresholds;
    private MaterialSwitch switchAutoWatering;
    private MaterialSwitch switchGrowLight;
    private MaterialSwitch switchFan;

    private SystemState lastState;
    private int selectedDuration = 10;
    private boolean bindingUi;
    private boolean loading;
    private boolean pumpCommandInFlight;
    private int pendingRequests;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        return inflater.inflate(R.layout.fragment_control, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        swipeRefresh = view.findViewById(R.id.swipeRefreshControl);
        tvControlMoisture = view.findViewById(R.id.tvControlMoisture);
        tvControlMoistureHint = view.findViewById(R.id.tvControlMoistureHint);
        tvAutoStateBadge = view.findViewById(R.id.tvAutoStateBadge);
        tvPumpRuntime = view.findViewById(R.id.tvPumpRuntime);
        tvAutoSummary = view.findViewById(R.id.tvAutoSummary);
        tvClimateMode = view.findViewById(R.id.tvClimateMode);
        progressPump = view.findViewById(R.id.progressPump);
        durationGroup = view.findViewById(R.id.durationGroup);
        btnStartPump = view.findViewById(R.id.btnStartPump);
        btnStopPump = view.findViewById(R.id.btnStopPump);
        btnEditThresholds = view.findViewById(R.id.btnEditThresholds);
        switchAutoWatering = view.findViewById(R.id.switchAutoWatering);
        switchGrowLight = view.findViewById(R.id.switchGrowLight);
        switchFan = view.findViewById(R.id.switchFan);

        swipeRefresh.setColorSchemeResources(R.color.primary, R.color.water);
        swipeRefresh.setOnRefreshListener(() -> loadState(true));

        durationGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            if (checkedId == R.id.btnDuration5) {
                selectedDuration = 5;
            } else if (checkedId == R.id.btnDuration10) {
                selectedDuration = 10;
            } else if (checkedId == R.id.btnDuration20) {
                selectedDuration = 20;
            } else if (checkedId == R.id.btnDuration30) {
                selectedDuration = 30;
            }
        });

        btnStartPump.setOnClickListener(v -> startManualPump());
        btnStopPump.setOnClickListener(v -> stopPump());
        btnEditThresholds.setOnClickListener(v -> {
            Activity activity = getActivity();
            if (activity instanceof MainActivity) {
                ((MainActivity) activity).navigateTo(R.id.nav_settings);
            }
        });

        switchAutoWatering.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!bindingUi) {
                updateAutoWatering(isChecked);
            }
        });
        switchGrowLight.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!bindingUi) {
                updateDevice("grow_light", isChecked);
            }
        });
        switchFan.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!bindingUi) {
                updateDevice("fan", isChecked);
            }
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        loadState(false);
        startPolling(2000L, () -> loadState(false));
    }

    @Override
    public void onPause() {
        stopPolling();
        super.onPause();
    }

    private void loadState(boolean userInitiated) {
        if (loading || pendingRequests > 0) {
            if (swipeRefresh != null) {
                swipeRefresh.setRefreshing(false);
            }
            return;
        }
        loading = true;
        if (userInitiated && swipeRefresh != null) {
            swipeRefresh.setRefreshing(true);
        }
        ApiClient.get().getState(appContext(), new ApiClient.Callback<SystemState>() {
            @Override
            public void onSuccess(SystemState data) {
                loading = false;
                if (!isAdded() || getView() == null) {
                    return;
                }
                if (swipeRefresh != null) {
                    swipeRefresh.setRefreshing(false);
                }
                bindState(data);
            }

            @Override
            public void onError(String message) {
                loading = false;
                if (!isAdded() || getView() == null) {
                    return;
                }
                if (swipeRefresh != null) {
                    swipeRefresh.setRefreshing(false);
                }
                if (userInitiated || lastState == null) {
                    showSnack(message);
                }
            }
        });
    }

    private void bindState(SystemState state) {
        lastState = state;
        bindingUi = true;

        tvControlMoisture.setText(Formats.fmtMoisture(state.sensors.soilMoisture));
        tvControlMoistureHint.setText(Formats.moistureStatusLabel(state.plant.moisture, state.pump.on));
        tvAutoStateBadge.setText(state.auto.wateringEnabled ? R.string.auto_on : R.string.auto_off);

        boolean pumpOn = state.pump.on;
        if (pumpOn) {
            String source = "auto".equals(state.pump.source) ? "авто" : "вручную";
            double remaining = state.pump.remainingSec != null ? state.pump.remainingSec : 0.0;
            tvPumpRuntime.setText("Насос: " + source + " · осталось " + Formats.fmtSeconds(remaining));
            progressPump.setVisibility(View.VISIBLE);
            double limit = state.pump.durationLimitSec != null && state.pump.durationLimitSec > 0.0
                    ? state.pump.durationLimitSec : 1.0;
            int progress = (int) Math.round(Math.max(0.0, Math.min(100.0, remaining / limit * 100.0)));
            progressPump.setProgressCompat(progress, true);
        } else if ("cooldown".equals(state.auto.wateringPhase)) {
            tvPumpRuntime.setText("Пауза перед поливом · осталось "
                    + Formats.fmtSeconds(state.auto.cooldownRemainingSec));
            progressPump.setVisibility(View.GONE);
        } else {
            tvPumpRuntime.setText(R.string.pump_off_state);
            progressPump.setVisibility(View.GONE);
        }

        boolean canStart = !pumpOn && !pumpCommandInFlight;
        boolean canStop = pumpOn && !pumpCommandInFlight;
        btnStartPump.setEnabled(canStart);
        btnStartPump.setAlpha(canStart ? 1f : 0.45f);
        btnStopPump.setEnabled(canStop);
        btnStopPump.setAlpha(canStop ? 1f : 0.45f);
        setDurationButtonsEnabled(!pumpOn && !pumpCommandInFlight);

        switchAutoWatering.setChecked(state.auto.wateringEnabled);
        switchAutoWatering.setEnabled(true);
        tvAutoSummary.setText(String.format(
                Locale.getDefault(),
                "Включение ниже %.0f%% · отключение при %.0f%% · максимум %d с · пауза %d с",
                state.settings.moistureLowThreshold,
                state.settings.moistureHighThreshold,
                state.settings.maxWateringDurationSec,
                state.settings.wateringCooldownSec
        ));

        boolean climateAuto = state.auto.climateEnabled;
        switchGrowLight.setChecked(state.devices.growLight.on);
        switchFan.setChecked(state.devices.fan.on);
        switchGrowLight.setEnabled(!climateAuto);
        switchFan.setEnabled(!climateAuto);
        tvClimateMode.setText(climateAuto ? R.string.climate_mode_auto : R.string.climate_mode_manual);

        bindingUi = false;
    }

    private void setDurationButtonsEnabled(boolean enabled) {
        for (int i = 0; i < durationGroup.getChildCount(); i++) {
            durationGroup.getChildAt(i).setEnabled(enabled);
        }
    }

    private void startManualPump() {
        if (pumpCommandInFlight || lastState == null) {
            return;
        }
        pumpCommandInFlight = true;
        pendingRequests++;
        btnStartPump.setEnabled(false);
        btnStopPump.setEnabled(false);
        setDurationButtonsEnabled(false);

        final int duration = selectedDuration;
        ApiClient.get().pumpOn(appContext(), duration, new ApiClient.Callback<SystemState>() {
            @Override
            public void onSuccess(SystemState data) {
                pumpCommandInFlight = false;
                pendingRequests = Math.max(0, pendingRequests - 1);
                if (!isAdded() || getView() == null) {
                    return;
                }
                bindState(data);
                showSnack("Полив запущен на " + duration + " с");
            }

            @Override
            public void onError(String message) {
                pumpCommandInFlight = false;
                pendingRequests = Math.max(0, pendingRequests - 1);
                if (!isAdded() || getView() == null) {
                    return;
                }
                showSnack(message);
                loadState(false);
            }
        });
    }

    private void stopPump() {
        if (pumpCommandInFlight || lastState == null) {
            return;
        }
        pumpCommandInFlight = true;
        pendingRequests++;
        btnStartPump.setEnabled(false);
        btnStopPump.setEnabled(false);
        setDurationButtonsEnabled(false);

        ApiClient.get().pumpOff(appContext(), new ApiClient.Callback<SystemState>() {
            @Override
            public void onSuccess(SystemState data) {
                pumpCommandInFlight = false;
                pendingRequests = Math.max(0, pendingRequests - 1);
                if (!isAdded() || getView() == null) {
                    return;
                }
                bindState(data);
                showSnack("Полив остановлен");
            }

            @Override
            public void onError(String message) {
                pumpCommandInFlight = false;
                pendingRequests = Math.max(0, pendingRequests - 1);
                if (!isAdded() || getView() == null) {
                    return;
                }
                showSnack(message);
                loadState(false);
            }
        });
    }

    private void updateAutoWatering(boolean enabled) {
        if (lastState == null) {
            return;
        }
        final Settings payload = lastState.settings.copy();
        payload.autoWateringEnabled = enabled;
        pendingRequests++;
        switchAutoWatering.setEnabled(false);

        ApiClient.get().updateSettings(appContext(), payload, new ApiClient.Callback<Settings>() {
            @Override
            public void onSuccess(Settings data) {
                pendingRequests = Math.max(0, pendingRequests - 1);
                if (!isAdded() || getView() == null) {
                    return;
                }
                if (lastState != null) {
                    lastState.settings = data;
                }
                showSnack(enabled ? "Автополив включён" : "Автополив выключен");
                loadState(false);
            }

            @Override
            public void onError(String message) {
                pendingRequests = Math.max(0, pendingRequests - 1);
                if (!isAdded() || getView() == null) {
                    return;
                }
                bindingUi = true;
                switchAutoWatering.setChecked(!enabled);
                bindingUi = false;
                switchAutoWatering.setEnabled(true);
                showSnack(message);
                loadState(false);
            }
        });
    }

    private void updateDevice(String device, boolean on) {
        if (lastState == null) {
            return;
        }
        final MaterialSwitch target = "grow_light".equals(device) ? switchGrowLight : switchFan;
        pendingRequests++;
        target.setEnabled(false);

        ApiClient.get().setDevice(appContext(), device, on, new ApiClient.Callback<SystemState>() {
            @Override
            public void onSuccess(SystemState data) {
                pendingRequests = Math.max(0, pendingRequests - 1);
                if (!isAdded() || getView() == null) {
                    return;
                }
                bindState(data);
            }

            @Override
            public void onError(String message) {
                pendingRequests = Math.max(0, pendingRequests - 1);
                if (!isAdded() || getView() == null) {
                    return;
                }
                bindingUi = true;
                target.setChecked(!on);
                bindingUi = false;
                target.setEnabled(lastState == null || !lastState.auto.climateEnabled);
                showSnack(message);
                loadState(false);
            }
        });
    }
}
