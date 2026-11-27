package com.keepdata.app;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

public class RemovedAdapter extends RecyclerView.Adapter<RemovedAdapter.Holder> {

    public interface OnItemClickListener {
        void onItemClick(RemovedRecord record);
    }

    private final List<RemovedRecord> items;
    private final OnItemClickListener listener;

    public RemovedAdapter(List<RemovedRecord> items, OnItemClickListener listener) {
        this.items = items;
        this.listener = listener;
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
        holder.meta.setText(Ui.formatTime(record.time) + " 卸载 · 数据仍在系统里");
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
