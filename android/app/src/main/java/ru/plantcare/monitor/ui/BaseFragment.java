package ru.plantcare.monitor.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.fragment.app.Fragment;

import com.google.android.material.snackbar.Snackbar;

import ru.plantcare.monitor.R;

/** Базовый фрагмент с периодическим опросом сервера и показом сообщений. */
public abstract class BaseFragment extends Fragment {
    protected final Handler pollHandler = new Handler(Looper.getMainLooper());
    private Runnable pollRunnable;

    protected void startPolling(long intervalMs, Runnable task) {
        stopPolling();
        pollRunnable = new Runnable() {
            @Override
            public void run() {
                if (!isAdded()) {
                    return;
                }
                task.run();
                pollHandler.postDelayed(this, intervalMs);
            }
        };
        pollHandler.post(pollRunnable);
    }

    protected void stopPolling() {
        if (pollRunnable != null) {
            pollHandler.removeCallbacks(pollRunnable);
            pollRunnable = null;
        }
    }

    @Override
    public void onDestroyView() {
        stopPolling();
        super.onDestroyView();
    }

    protected Context appContext() {
        return requireContext().getApplicationContext();
    }

    protected void showSnack(String message) {
        View view = getView();
        if (view != null && isAdded()) {
            Snackbar snackbar = Snackbar.make(view, message, Snackbar.LENGTH_LONG);
            // Показываем плашку НАД нижним меню, а не поверх него.
            if (getActivity() != null) {
                View bottomNav = getActivity().findViewById(R.id.bottom_nav);
                if (bottomNav != null) {
                    snackbar.setAnchorView(bottomNav);
                }
            }
            snackbar.show();
        }
    }
}
