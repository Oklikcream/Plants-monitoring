package ru.plantcare.monitor;

import android.graphics.Color;
import android.os.Bundle;
import android.view.View;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.bottomnavigation.BottomNavigationView;

import ru.plantcare.monitor.ui.ControlFragment;
import ru.plantcare.monitor.ui.DashboardFragment;
import ru.plantcare.monitor.ui.HistoryFragment;
import ru.plantcare.monitor.ui.SettingsFragment;

/** Главный экран приложения с нижней навигацией по четырём разделам. */
public class MainActivity extends AppCompatActivity {
    private static final String KEY_TAB = "selected_tab";

    private BottomNavigationView bottomNav;
    private int selectedTab = R.id.nav_dashboard;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Единообразный edge-to-edge на всех поддерживаемых версиях Android.
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(true);
        controller.setAppearanceLightNavigationBars(true);

        setContentView(R.layout.activity_main);
        bottomNav = findViewById(R.id.bottom_nav);
        final View root = findViewById(R.id.main_root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(bars.left, bars.top, bars.right, 0);
            bottomNav.setPadding(0, 0, 0, bars.bottom);
            return insets;
        });

        if (savedInstanceState == null) {
            selectedTab = R.id.nav_dashboard;
            showFragment(selectedTab);
            bottomNav.setSelectedItemId(selectedTab);
        } else {
            // Фрагмент и выбранный пункт меню восстанавливаются автоматически.
            selectedTab = savedInstanceState.getInt(KEY_TAB, R.id.nav_dashboard);
        }

        bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == selectedTab) {
                return true;
            }
            selectedTab = id;
            showFragment(id);
            return true;
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (selectedTab != R.id.nav_dashboard) {
                    navigateTo(R.id.nav_dashboard);
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });
    }

    /** Перейти на вкладку по id пункта нижнего меню. */
    public void navigateTo(int itemId) {
        if (bottomNav == null) {
            return;
        }
        if (bottomNav.getSelectedItemId() == itemId) {
            if (getSupportFragmentManager().findFragmentById(R.id.fragment_container) == null) {
                selectedTab = itemId;
                showFragment(itemId);
            }
        } else {
            bottomNav.setSelectedItemId(itemId);
        }
    }

    private void showFragment(int itemId) {
        Fragment fragment;
        if (itemId == R.id.nav_control) {
            fragment = new ControlFragment();
        } else if (itemId == R.id.nav_history) {
            fragment = new HistoryFragment();
        } else if (itemId == R.id.nav_settings) {
            fragment = new SettingsFragment();
        } else {
            fragment = new DashboardFragment();
        }
        getSupportFragmentManager()
                .beginTransaction()
                .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
                .replace(R.id.fragment_container, fragment, "tab_" + itemId)
                .commit();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_TAB, selectedTab);
    }
}
