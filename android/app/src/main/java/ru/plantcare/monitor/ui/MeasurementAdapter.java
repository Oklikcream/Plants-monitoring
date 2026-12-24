package ru.plantcare.monitor.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import ru.plantcare.monitor.R;
import ru.plantcare.monitor.model.Measurement;
import ru.plantcare.monitor.util.Formats;

/** Список последних измерений (новые сверху). */
public class MeasurementAdapter extends RecyclerView.Adapter<MeasurementAdapter.ViewHolder> {
    private final List<Measurement> items = new ArrayList<>();

    public void submit(List<Measurement> newItems) {
        items.clear();
        items.addAll(newItems);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_measurement, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Measurement item = items.get(position);
        holder.tvTime.setText(Formats.formatTime(item.timestamp, "HH:mm:ss"));
        holder.tvDate.setText(Formats.formatTime(item.timestamp, "d MMM"));
        holder.tvValues.setText(Formats.measurementValues(item));

        String flags = Formats.measurementFlags(item);
        if (flags.isEmpty()) {
            holder.tvFlags.setVisibility(View.GONE);
        } else {
            holder.tvFlags.setVisibility(View.VISIBLE);
            holder.tvFlags.setText(flags);
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView tvTime;
        final TextView tvDate;
        final TextView tvValues;
        final TextView tvFlags;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            tvTime = itemView.findViewById(R.id.tvMeasurementTime);
            tvDate = itemView.findViewById(R.id.tvMeasurementDate);
            tvValues = itemView.findViewById(R.id.tvMeasurementValues);
            tvFlags = itemView.findViewById(R.id.tvMeasurementFlags);
        }
    }
}
