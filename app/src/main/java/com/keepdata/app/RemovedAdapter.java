package com.keepdata.app;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.Collections;
import java.util.List;
import java.util.Map;

public class RemovedAdapter extends RecyclerView.Adapter<RemovedAdapter.Holder> {

    public interface OnItemClickListener {
        void onItemClick(RemovedRecord record);
    }

    private final List<RemovedRecord> items;
    private final OnItemClickListener listener;
    private Map<String, Long> dataSizes = Collections.emptyMap();
    private Map<String, Long> backupSizes = Collections.emptyMap();

    public RemovedAdapter(List<RemovedRecord> items, OnItemClickListener listener) {
        this.items = items;
        this.listener = listener;
    }

    public void setDataSizes(Map<String, Long> sizes) {
        this.dataSizes = sizes == null ? Collections.emptyMap() : sizes;
        notifyDataSetChanged();
    }

    public void setBackupSizes(Map<String, Long> sizes) {
        this.backupSizes = sizes == null ? Collections.emptyMap() : sizes;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_removed, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        RemovedRecord record = items.get(position);
        holder.name.setText(record.label);
        holder.chip.setText(record.backedUp ? "有安装包" : "无备份");
        holder.pkg.setText(record.pkg);

        StringBuilder meta = new StringBuilder(Ui.formatTime(record.time)).append(" 卸载");
        Long data = dataSizes.get(record.pkg);
        if (data != null && data > 0) {
            meta.append("  ·  数据 ").append(Ui.formatSize(data));
        }
        Long backup = backupSizes.get(record.pkg);
        if (backup != null && backup > 0) {
            meta.append("  ·  备份 ").append(Ui.formatSize(backup));
        }
        holder.meta.setText(meta.toString());

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onItemClick(record);
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView chip;
        final TextView pkg;
        final TextView meta;

        Holder(@NonNull View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.r_name);
            chip = itemView.findViewById(R.id.r_chip);
            pkg = itemView.findViewById(R.id.r_pkg);
            meta = itemView.findViewById(R.id.r_meta);
        }
    }
}
