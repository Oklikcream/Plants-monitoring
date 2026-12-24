package ru.plantcare.monitor.ui;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.slider.Slider;
import com.google.android.material.snackbar.Snackbar;

import ru.plantcare.monitor.R;
import ru.plantcare.monitor.api.ApiClient;
import ru.plantcare.monitor.model.SystemState;
import ru.plantcare.monitor.util.Formats;

/** Нижний лист для демонстрационного изменения показаний виртуальных датчиков. */
public class SensorSimulationDialog extends BottomSheetDialogFragment {
    public static final String RESULT_KEY = "sensors_updated";

    private static final String ARG_MOISTURE = "moisture";
    private static final String ARG_TEMPERATURE = "temperature";
    private static final String ARG_LIGHT = "light";

    private Slider sliderMoisture;
    private Slider sliderTemperature;
    private Slider sliderLight;
    private TextView tvMoistureLabel;
    private TextView tvTemperatureLabel;
    private TextView tvLightLabel;
    private MaterialButton btnApply;
    private MaterialButton btnReset;
    private MaterialButton btnCancel;
    private boolean requestInFlight;

    public static SensorSimulationDialog newInstance(double moisture, double temperature, double light) {
        SensorSimulationDialog dialog = new SensorSimulationDialog();
        Bundle args = new Bundle();
        args.putFloat(ARG_MOISTURE, (float) moisture);
        args.putFloat(ARG_TEMPERATURE, (float) temperature);
        args.putFloat(ARG_LIGHT, (float) light);
        dialog.setArguments(args);
        return dialog;
    }

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        return inflater.inflate(R.layout.dialog_sensors, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        sliderMoisture = view.findViewById(R.id.sliderDialogMoisture);
        sliderTemperature = view.findViewById(R.id.sliderDialogTemperature);
        sliderLight = view.findViewById(R.id.sliderDialogLight);
        tvMoistureLabel = view.findViewById(R.id.tvDialogMoistureLabel);
        tvTemperatureLabel = view.findViewById(R.id.tvDialogTemperatureLabel);
        tvLightLabel = view.findViewById(R.id.tvDialogLightLabel);
        btnApply = view.findViewById(R.id.btnApplySensors);
        btnReset = view.findViewById(R.id.btnResetSimulation);
        btnCancel = view.findViewById(R.id.btnCancelDialog);

        Bundle args = getArguments();
        float moisture = args != null ? args.getFloat(ARG_MOISTURE, 55f) : 55f;
        float temperature = args != null ? args.getFloat(ARG_TEMPERATURE, 23.5f) : 23.5f;
        float light = args != null ? args.getFloat(ARG_LIGHT, 650f) : 650f;

        sliderMoisture.setValue(clamp(Math.round(moisture), 0f, 100f));
        sliderTemperature.setValue(clamp(Math.round(temperature * 2f) / 2f, 0f, 45f));
        sliderLight.setValue(clamp(Math.round(light / 50f) * 50f, 0f, 1500f));

        sliderMoisture.addOnChangeListener((slider, value, fromUser) -> updateLabels());
        sliderTemperature.addOnChangeListener((slider, value, fromUser) -> updateLabels());
        sliderLight.addOnChangeListener((slider, value, fromUser) -> updateLabels());
        updateLabels();

        btnApply.setOnClickListener(v -> applySensors());
        btnReset.setOnClickListener(v -> resetSimulation());
        btnCancel.setOnClickListener(v -> dismiss());
    }

    @Override
    public void onStart() {
        super.onStart();
        if (getDialog() instanceof BottomSheetDialog) {
            BottomSheetDialog dialog = (BottomSheetDialog) getDialog();
            View sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet != null) {
                BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(sheet);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setSkipCollapsed(true);
            }
        }
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private void updateLabels() {
        tvMoistureLabel.setText("Влажность почвы: " + Formats.fmtMoisture(sliderMoisture.getValue()));
        tvTemperatureLabel.setText("Температура: " + Formats.fmtTemperature(sliderTemperature.getValue()));
        tvLightLabel.setText("Освещённость: " + Formats.fmtLight(sliderLight.getValue()));
    }

    private void setBusy(boolean busy) {
        btnApply.setEnabled(!busy);
        btnReset.setEnabled(!busy);
        btnCancel.setEnabled(!busy);
        btnApply.setText(busy ? "Применение…" : getString(R.string.apply));
    }

    private void applySensors() {
        if (requestInFlight) {
            return;
        }
        requestInFlight = true;
        setBusy(true);
        final Context context = requireContext().getApplicationContext();
        ApiClient.get().setSensors(
                context,
                (double) sliderMoisture.getValue(),
                (double) sliderTemperature.getValue(),
                (double) sliderLight.getValue(),
                new ApiClient.Callback<SystemState>() {
                    @Override
                    public void onSuccess(SystemState data) {
                        requestInFlight = false;
                        if (!isAdded()) {
                            return;
                        }
                        getParentFragmentManager().setFragmentResult(RESULT_KEY, new Bundle());
                        dismiss();
                    }

                    @Override
                    public void onError(String message) {
                        requestInFlight = false;
                        if (!isAdded() || getView() == null) {
                            return;
                        }
                        setBusy(false);
                        Snackbar.make(requireView(), message, Snackbar.LENGTH_LONG).show();
                    }
                }
        );
    }

    private void resetSimulation() {
        if (requestInFlight) {
            return;
        }
        requestInFlight = true;
        setBusy(true);
        final Context context = requireContext().getApplicationContext();
        ApiClient.get().resetSimulation(context, new ApiClient.Callback<SystemState>() {
            @Override
            public void onSuccess(SystemState data) {
                requestInFlight = false;
                if (!isAdded()) {
                    return;
                }
                getParentFragmentManager().setFragmentResult(RESULT_KEY, new Bundle());
                dismiss();
            }

            @Override
            public void onError(String message) {
                requestInFlight = false;
                if (!isAdded() || getView() == null) {
                    return;
                }
                setBusy(false);
                Snackbar.make(requireView(), message, Snackbar.LENGTH_LONG).show();
            }
        });
    }
}
