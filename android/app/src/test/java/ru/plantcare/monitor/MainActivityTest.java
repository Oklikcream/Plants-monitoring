package ru.plantcare.monitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Dialog;
import android.os.Looper;

import androidx.fragment.app.Fragment;
import androidx.test.core.app.ApplicationProvider;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.textfield.TextInputEditText;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import ru.plantcare.monitor.ui.SensorSimulationDialog;

/** Проверка запуска Activity, инфляции всех вкладок и диалога демонстрации датчиков. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class MainActivityTest {

    @Test
    public void appLaunchesAndAllTabsInflate() {
        AppPrefs.setBaseUrl(ApplicationProvider.getApplicationContext(), "http://127.0.0.1:9");

        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = controller.get();
            BottomNavigationView bottomNav = activity.findViewById(R.id.bottom_nav);
            assertNotNull(bottomNav);
            assertNotNull(activity.findViewById(R.id.swipeRefresh));
            assertNotNull(activity.findViewById(R.id.tvOverall));
            assertNotNull(activity.findViewById(R.id.tvMoistureValue));
            idle();

            bottomNav.setSelectedItemId(R.id.nav_control);
            idle();
            assertNotNull(activity.findViewById(R.id.switchAutoWatering));
            assertNotNull(activity.findViewById(R.id.btnStartPump));
            assertNotNull(activity.findViewById(R.id.switchFan));

            bottomNav.setSelectedItemId(R.id.nav_history);
            idle();
            assertNotNull(activity.findViewById(R.id.chartView));
            assertNotNull(activity.findViewById(R.id.rvMeasurements));
            assertNotNull(activity.findViewById(R.id.rvWatering));

            bottomNav.setSelectedItemId(R.id.nav_settings);
            idle();
            TextInputEditText url = activity.findViewById(R.id.etServerUrl);
            assertNotNull(url);
            assertEquals("http://127.0.0.1:9", url.getText().toString());
            assertNotNull(activity.findViewById(R.id.sliderLow));
            assertNotNull(activity.findViewById(R.id.sliderTempHigh));
            assertTrue(activity.findViewById(R.id.btnTestConnection).isEnabled());
            assertTrue(activity.findViewById(R.id.btnSaveUrl).isEnabled());
            assertFalse(activity.findViewById(R.id.btnSaveSettings).isEnabled());

            activity.navigateTo(R.id.nav_dashboard);
            idle();
            assertNotNull(activity.findViewById(R.id.tvOverall));
            controller.pause().stop().destroy();
        }
    }

    @Test
    public void sensorSimulationDialogInflates() {
        AppPrefs.setBaseUrl(ApplicationProvider.getApplicationContext(), "http://127.0.0.1:9");

        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = controller.get();
            idle();
            SensorSimulationDialog dialog = SensorSimulationDialog.newInstance(42.0, 27.5, 500.0);
            dialog.show(activity.getSupportFragmentManager(), "sensor_simulation");
            idle();

            Dialog latest = ShadowDialog.getLatestDialog();
            assertNotNull(latest);
            assertTrue(latest.isShowing());
            assertNotNull(latest.findViewById(R.id.sliderDialogMoisture));
            assertNotNull(latest.findViewById(R.id.btnApplySensors));
            assertNotNull(latest.findViewById(R.id.btnResetSimulation));
            Fragment fragment = activity.getSupportFragmentManager().findFragmentByTag("sensor_simulation");
            assertTrue(fragment instanceof SensorSimulationDialog);
            dialog.dismiss();
            idle();
            controller.pause().stop().destroy();
        }
    }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
}
