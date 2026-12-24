package ru.plantcare.monitor.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.tabs.TabLayout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import ru.plantcare.monitor.R;
import ru.plantcare.monitor.api.ApiClient;
import ru.plantcare.monitor.model.Measurement;
import ru.plantcare.monitor.model.WateringEvent;
import ru.plantcare.monitor.util.Formats;

/** Экран истории: график показаний, список измерений и журнал поливов. */
public class HistoryFragment extends BaseFragment {
    private SwipeRefreshLayout swipeRefresh;
    private View sensorsSection;
    private View wateringSection;
    private LineChartView chartView;
    private TextView tvStatMin;
    private TextView tvStatAvg;
    private TextView tvStatMax;
    private TextView tvMeasurementsEmpty;
    private TextView tvWateringEmpty;
    private RecyclerView rvMeasurements;
    private RecyclerView rvWatering;
    private MeasurementAdapter measurementAdapter;
    private WateringAdapter wateringAdapter;

    private final List<Measurement> measurements = new ArrayList<>();
    private final List<WateringEvent> wateringEvents = new ArrayList<>();
    private int selectedMetric = 0;
    private boolean loading;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        return inflater.inflate(R.layout.fragment_history, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        swipeRefresh = view.findViewById(R.id.swipeRefreshHistory);
        TabLayout tabHistory = view.findViewById(R.id.tabHistory);
        sensorsSection = view.findViewById(R.id.sensorsSection);
        wateringSection = view.findViewById(R.id.wateringSection);
        MaterialButtonToggleGroup metricGroup = view.findViewById(R.id.metricGroup);
        chartView = view.findViewById(R.id.chartView);
        tvStatMin = view.findViewById(R.id.tvStatMin);
        tvStatAvg = view.findViewById(R.id.tvStatAvg);
        tvStatMax = view.findViewById(R.id.tvStatMax);
        tvMeasurementsEmpty = view.findViewById(R.id.tvMeasurementsEmpty);
        tvWateringEmpty = view.findViewById(R.id.tvWateringEmpty);
        rvMeasurements = view.findViewById(R.id.rvMeasurements);
        rvWatering = view.findViewById(R.id.rvWatering);

        measurementAdapter = new MeasurementAdapter();
        wateringAdapter = new WateringAdapter();
        rvMeasurements.setLayoutManager(new LinearLayoutManager(requireContext()));
        rvMeasurements.setAdapter(measurementAdapter);
        rvMeasurements.setNestedScrollingEnabled(false);
        rvWatering.setLayoutManager(new LinearLayoutManager(requireContext()));
        rvWatering.setAdapter(wateringAdapter);
        rvWatering.setNestedScrollingEnabled(false);

        swipeRefresh.setColorSchemeResources(R.color.primary, R.color.water);
        swipeRefresh.setOnRefreshListener(() -> loadAll(true));

        tabHistory.addTab(tabHistory.newTab().setText(R.string.history_tab_sensors));
        tabHistory.addTab(tabHistory.newTab().setText(R.string.history_tab_watering));
        tabHistory.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                boolean sensors = tab.getPosition() == 0;
                sensorsSection.setVisibility(sensors ? View.VISIBLE : View.GONE);
                wateringSection.setVisibility(sensors ? View.GONE : View.VISIBLE);
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });

        metricGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            if (checkedId == R.id.btnMetricMoisture) {
                selectedMetric = 0;
            } else if (checkedId == R.id.btnMetricTemperature) {
                selectedMetric = 1;
            } else if (checkedId == R.id.btnMetricLight) {
                selectedMetric = 2;
            }
            updateChart();
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        loadAll(false);
        startPolling(5000L, () -> loadAll(false));
    }

    @Override
    public void onPause() {
        stopPolling();
        super.onPause();
    }

    private void loadAll(boolean userInitiated) {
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
        ApiClient.get().getMeasurements(appContext(), 100, new ApiClient.Callback<List<Measurement>>() {
            @Override
            public void onSuccess(List<Measurement> data) {
                if (!isAdded() || getView() == null) {
                    loading = false;
                    return;
                }
                measurements.clear();
                measurements.addAll(data);
                List<Measurement> newestFirst = new ArrayList<>(data);
                Collections.reverse(newestFirst);
                measurementAdapter.submit(newestFirst);
                updateChart();
                updateEmptyStates();
                loadWateringEvents(null);
            }

            @Override
            public void onError(String message) {
                if (!isAdded() || getView() == null) {
                    loading = false;
                    return;
                }
                loadWateringEvents(message);
            }
        });
    }

    private void loadWateringEvents(String firstError) {
        ApiClient.get().getWateringEvents(appContext(), 50, new ApiClient.Callback<List<WateringEvent>>() {
            @Override
            public void onSuccess(List<WateringEvent> data) {
                loading = false;
                if (!isAdded() || getView() == null) {
                    return;
                }
                wateringEvents.clear();
                wateringEvents.addAll(data);
                wateringAdapter.submit(data);
                if (swipeRefresh != null) {
                    swipeRefresh.setRefreshing(false);
                }
                updateEmptyStates();
                if (firstError != null) {
                    showSnack(firstError);
                }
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
                updateEmptyStates();
                showSnack(firstError != null ? firstError : message);
            }
        });
    }

    private void updateEmptyStates() {
        boolean noMeasurements = measurements.isEmpty();
        rvMeasurements.setVisibility(noMeasurements ? View.GONE : View.VISIBLE);
        tvMeasurementsEmpty.setVisibility(noMeasurements ? View.VISIBLE : View.GONE);

        boolean noEvents = wateringEvents.isEmpty();
        rvWatering.setVisibility(noEvents ? View.GONE : View.VISIBLE);
        tvWateringEmpty.setVisibility(noEvents ? View.VISIBLE : View.GONE);
    }

    private void updateChart() {
        if (chartView == null) {
            return;
        }
        if (measurements.isEmpty()) {
            chartView.clearData();
            tvStatMin.setText(R.string.stat_placeholder);
            tvStatAvg.setText(R.string.stat_placeholder);
            tvStatMax.setText(R.string.stat_placeholder);
            return;
        }

        int colorRes;
        int decimals;
        String unit;
        if (selectedMetric == 0) {
            colorRes = R.color.water;
            decimals = 0;
            unit = "%";
        } else if (selectedMetric == 1) {
            colorRes = R.color.temperature;
            decimals = 1;
            unit = " °C";
        } else {
            colorRes = R.color.light;
            decimals = 0;
            unit = " лк";
        }

        List<Float> values = new ArrayList<>(measurements.size());
        List<Long> times = new ArrayList<>(measurements.size());
        float min = Float.MAX_VALUE;
        float max = -Float.MAX_VALUE;
        double sum = 0.0;
        for (Measurement item : measurements) {
            float value;
            if (selectedMetric == 0) {
                value = (float) item.soilMoisture;
            } else if (selectedMetric == 1) {
                value = (float) item.temperature;
            } else {
                value = (float) item.light;
            }
            values.add(value);
            times.add(Formats.parseTimestamp(item.timestamp));
            min = Math.min(min, value);
            max = Math.max(max, value);
            sum += value;
        }
        double average = sum / values.size();

        chartView.setData(values, times, ContextCompat.getColor(requireContext(), colorRes), decimals);
        tvStatMin.setText(formatStat(min, decimals, unit));
        tvStatAvg.setText(formatStat(average, decimals, unit));
        tvStatMax.setText(formatStat(max, decimals, unit));
    }

    private String formatStat(double value, int decimals, String unit) {
        String number = decimals == 0
                ? String.format(Locale.getDefault(), "%.0f", value)
                : String.format(Locale.getDefault(), "%.1f", value);
        return number + unit;
    }
}
