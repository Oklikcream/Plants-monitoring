package ru.plantcare.monitor.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import ru.plantcare.monitor.R;
import ru.plantcare.monitor.model.WateringEvent;
import ru.plantcare.monitor.util.Formats;

/** Список событий полива (новые сверху). */
public class WateringAdapter extends RecyclerView.Adapter<WateringAdapter.ViewHolder> {
    private final List<WateringEvent> items = new ArrayList<>();

    public void submit(List<WateringEvent> newItems) {
        items.clear();
        items.addAll(newItems);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_watering, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        WateringEvent item = items.get(position);
        Context context = holder.itemView.getContext();

        holder.tvTitle.setText(Formats.wateringTitle(item.trigger));
        holder.tvDate.setText(Formats.formatTime(item.startedAt, "d MMM, HH:mm"));
        holder.tvStatus.setText(Formats.wateringStatusLabel(item));
        holder.tvDetails.setText(Formats.wateringDetails(item));
        holder.tvMoisture.setText(Formats.wateringMoisture(item));
        holder.tvReason.setText(Formats.wateringReason(item));

        if ("active".equals(item.status)) {
            holder.tvStatus.setBackgroundResource(R.drawable.bg_pill_blue);
            holder.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.water));
        } else if ("interrupted".equals(item.status)) {
            holder.tvStatus.setBackgroundResource(R.drawable.bg_pill_amber);
            holder.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.warning));
        } else {
            holder.tvStatus.setBackgroundResource(R.drawable.bg_pill_green);
            holder.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.success));
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView tvTitle;
        final TextView tvDate;
        final TextView tvStatus;
        final TextView tvDetails;
        final TextView tvMoisture;
        final TextView tvReason;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            tvTitle = itemView.findViewById(R.id.tvWateringTitle);
            tvDate = itemView.findViewById(R.id.tvWateringDate);
            tvStatus = itemView.findViewById(R.id.tvWateringStatus);
            tvDetails = itemView.findViewById(R.id.tvWateringDetails);
            tvMoisture = itemView.findViewById(R.id.tvWateringMoisture);
            tvReason = itemView.findViewById(R.id.tvWateringReason);
        }
    }
}
