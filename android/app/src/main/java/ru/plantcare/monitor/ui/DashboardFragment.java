package ru.plantcare.monitor.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.Locale;

import ru.plantcare.monitor.R;
import ru.plantcare.monitor.api.ApiClient;
import ru.plantcare.monitor.model.SystemState;
import ru.plantcare.monitor.util.Formats;

/** Экран мониторинга: состояние растения, показатели датчиков и оборудование. */
public class DashboardFragment extends BaseFragment {
    private SwipeRefreshLayout swipeRefresh;
    private View connectionPill;
    private View connectionDot;
    private MaterialCardView cardError;
    private MaterialButton btnRetry;
    private MaterialButton btnSimulate;
    private LinearProgressIndicator progressMoisture;

    private TextView tvConnection;
    private TextView tvLastUpdated;
    private TextView tvError;
    private TextView tvOverall;
    private TextView tvOverallHint;
    private TextView tvMoistureValue;
    private TextView tvMoistureStatus;
    private TextView tvMoistureLow;
    private TextView tvMoistureHigh;
    private TextView tvTemperatureValue;
    private TextView tvTemperatureStatus;
    private TextView tvLightValue;
    private TextView tvLightStatus;
    private TextView tvPumpDeviceState;
    private TextView tvLampDeviceState;
    private TextView tvFanDeviceState;
    private TextView tvPumpSummary;
    private TextView tvSimClock;

    private SystemState lastState;
    private boolean loading;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        return inflater.inflate(R.layout.fragment_dashboard, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        swipeRefresh = view.findViewById(R.id.swipeRefresh);
        connectionPill = view.findViewById(R.id.connectionPill);
        connectionDot = view.findViewById(R.id.connectionDot);
        cardError = view.findViewById(R.id.cardError);
        btnRetry = view.findViewById(R.id.btnRetry);
        btnSimulate = view.findViewById(R.id.btnSimulate);
        progressMoisture = view.findViewById(R.id.progressMoisture);

        tvConnection = view.findViewById(R.id.tvConnection);
        tvLastUpdated = view.findViewById(R.id.tvLastUpdated);
        tvError = view.findViewById(R.id.tvError);
        tvOverall = view.findViewById(R.id.tvOverall);
        tvOverallHint = view.findViewById(R.id.tvOverallHint);
        tvMoistureValue = view.findViewById(R.id.tvMoistureValue);
        tvMoistureStatus = view.findViewById(R.id.tvMoistureStatus);
        tvMoistureLow = view.findViewById(R.id.tvMoistureLow);
        tvMoistureHigh = view.findViewById(R.id.tvMoistureHigh);
        tvTemperatureValue = view.findViewById(R.id.tvTemperatureValue);
        tvTemperatureStatus = view.findViewById(R.id.tvTemperatureStatus);
        tvLightValue = view.findViewById(R.id.tvLightValue);
        tvLightStatus = view.findViewById(R.id.tvLightStatus);
        tvPumpDeviceState = view.findViewById(R.id.tvPumpDeviceState);
        tvLampDeviceState = view.findViewById(R.id.tvLampDeviceState);
        tvFanDeviceState = view.findViewById(R.id.tvFanDeviceState);
        tvPumpSummary = view.findViewById(R.id.tvPumpSummary);
        tvSimClock = view.findViewById(R.id.tvSimClock);

        swipeRefresh.setColorSchemeResources(R.color.primary, R.color.water);
        swipeRefresh.setOnRefreshListener(() -> loadState(true));
        btnRetry.setOnClickListener(v -> loadState(true));
        btnSimulate.setOnClickListener(v -> openSimulationDialog());

        getParentFragmentManager().setFragmentResultListener(
                SensorSimulationDialog.RESULT_KEY,
                getViewLifecycleOwner(),
                (requestKey, result) -> loadState(true)
        );
    }

    @Override
    public void onResume() {
        super.onResume();
        loadState(false);
        startPolling(3000L, () -> loadState(false));
    }

    @Override
    public void onPause() {
        stopPolling();
        super.onPause();
    }

    private void loadState(boolean userInitiated) {
        if (loading) {
            if (userInitiated && swipeRefresh != null) {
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
                lastState = data;
                if (swipeRefresh != null) {
                    swipeRefresh.setRefreshing(false);
                }
                bindState(data);
                setOnline(true, "Обновлено в " + Formats.timeOfDayNow());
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
                setOnline(false, message);
                if (userInitiated) {
                    showSnack(message);
                }
            }
        });
    }

    private void setOnline(boolean online, String detail) {
        if (online) {
            connectionPill.setBackgroundResource(R.drawable.bg_pill_green);
            connectionDot.setBackgroundResource(R.drawable.bg_dot_green);
            tvConnection.setText(R.string.status_online);
            tvConnection.setTextColor(color(R.color.success));
            cardError.setVisibility(View.GONE);
            tvLastUpdated.setText(detail);
            tvLastUpdated.setTextColor(color(R.color.text_tertiary));
        } else {
            connectionPill.setBackgroundResource(R.drawable.bg_pill_red);
            connectionDot.setBackgroundResource(R.drawable.bg_dot_red);
            tvConnection.setText(R.string.status_offline);
            tvConnection.setTextColor(color(R.color.error));
            tvError.setText(detail);
            cardError.setVisibility(View.VISIBLE);
            if (lastState != null) {
                tvLastUpdated.setText("Последние данные: " + Formats.formatTime(lastState.timestamp, "HH:mm:ss"));
            } else {
                tvLastUpdated.setText("Данные ещё не получены");
            }
            tvLastUpdated.setTextColor(color(R.color.text_tertiary));
        }
    }

    private void bindState(SystemState state) {
        tvOverall.setText(Formats.overallTitle(state.plant.overall));
        tvOverallHint.setText(Formats.overallHint(state));

        // Влажность почвы.
        tvMoistureValue.setText(Formats.fmtMoisture(state.sensors.soilMoisture));
        tvMoistureStatus.setText(Formats.moistureStatusLabel(state.plant.moisture, state.pump.on));
        int moistureColor;
        if ("dry".equals(state.plant.moisture)) {
            moistureColor = color(R.color.water);
        } else if ("wet".equals(state.plant.moisture)) {
            moistureColor = color(R.color.error);
        } else {
            moistureColor = color(R.color.primary);
        }
        progressMoisture.setIndicatorColor(moistureColor);
        int progress = (int) Math.round(Math.max(0.0, Math.min(100.0, state.sensors.soilMoisture)));
        progressMoisture.setProgressCompat(progress, true);
        tvMoistureStatus.setTextColor("optimal".equals(state.plant.moisture) ? color(R.color.text_tertiary) : moistureColor);
        tvMoistureLow.setText(String.format(Locale.getDefault(), "Порог полива: %.0f%%", state.settings.moistureLowThreshold));
        tvMoistureHigh.setText(String.format(Locale.getDefault(), "Цель: %.0f%%", state.settings.moistureHighThreshold));

        // Температура.
        tvTemperatureValue.setText(Formats.fmtTemperature(state.sensors.temperature));
        tvTemperatureStatus.setText(Formats.temperatureStatusLabel(state.plant.temperature));
        tvTemperatureStatus.setTextColor("comfortable".equals(state.plant.temperature)
                ? color(R.color.text_tertiary) : color(R.color.error));

        // Освещённость.
        tvLightValue.setText(Formats.fmtLight(state.sensors.light));
        tvLightStatus.setText(Formats.lightStatusLabel(state.plant.light));
        tvLightStatus.setTextColor("optimal".equals(state.plant.light)
                ? color(R.color.text_tertiary) : color(R.color.error));

        // Оборудование.
        boolean pumpOn = state.devices.pump.on;
        tvPumpDeviceState.setText(pumpOn ? R.string.device_on : R.string.device_off);
        tvPumpDeviceState.setTextColor(color(pumpOn ? R.color.water : R.color.text_tertiary));

        boolean lampOn = state.devices.growLight.on;
        tvLampDeviceState.setText(lampOn ? R.string.device_lamp_on : R.string.device_lamp_off);
        tvLampDeviceState.setTextColor(color(lampOn ? R.color.light : R.color.text_tertiary));

        boolean fanOn = state.devices.fan.on;
        tvFanDeviceState.setText(fanOn ? R.string.device_on : R.string.device_off);
        tvFanDeviceState.setTextColor(color(fanOn ? R.color.primary : R.color.text_tertiary));

        tvPumpSummary.setText(buildPumpSummary(state));
        tvSimClock.setText("Виртуальное время: " + state.simulation.simTime
                + " (" + Formats.dayPeriodLabel(state.simulation.dayPeriod) + ")");
    }

    private String buildPumpSummary(SystemState state) {
        if (state.pump.on) {
            String source = "auto".equals(state.pump.source) ? "автоматически" : "вручную";
            if (state.pump.remainingSec != null) {
                return "Насос работает " + source + " · осталось " + Formats.fmtSeconds(state.pump.remainingSec);
            }
            return "Насос работает " + source;
        }
        if ("cooldown".equals(state.auto.wateringPhase)) {
            return "Автополив: пауза перед следующим циклом · "
                    + Formats.fmtSeconds(state.auto.cooldownRemainingSec);
        }
        if (state.auto.wateringEnabled) {
            return "Автополив включён · насос ожидает сигнала";
        }
        return "Автополив выключен · насос управляется вручную";
    }

    private void openSimulationDialog() {
        double moisture = lastState != null ? lastState.sensors.soilMoisture : 55.0;
        double temperature = lastState != null ? lastState.sensors.temperature : 23.5;
        double light = lastState != null ? lastState.sensors.light : 650.0;
        SensorSimulationDialog.newInstance(moisture, temperature, light)
                .show(getParentFragmentManager(), "sensor_simulation");
    }

    private int color(int resourceId) {
        return ContextCompat.getColor(requireContext(), resourceId);
    }
}
