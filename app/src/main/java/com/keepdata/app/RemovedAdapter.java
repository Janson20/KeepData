package com.keepdata.app;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class RemovedAdapter extends RecyclerView.Adapter<RemovedAdapter.Holder> {

    public interface OnItemClickListener {
        void onItemClick(RemovedRecord record);
    }

    private final List<RemovedRecord> items;
    private final OnItemClickListener listener;
    private Map<String, Long> dataSizes = Collections.emptyMap();
    private Map<String, Long> backupSizes = Collections.emptyMap();
    private Set<String> cloudPackages = Collections.emptySet();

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

    /** 已经在 WebDAV 上的包名 */
    public void setCloudPackages(Set<String> packages) {
        this.cloudPackages = packages == null ? Collections.emptySet() : packages;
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
        boolean cloud = cloudPackages.contains(record.pkg);

        holder.name.setText(record.label);
        holder.cloud.setVisibility(cloud ? View.VISIBLE : View.GONE);
        holder.chip.setText(cloud ? "已上传" : record.backedUp ? "仅本地" : "无备份");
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
        final ImageView cloud;

        Holder(@NonNull View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.r_name);
            chip = itemView.findViewById(R.id.r_chip);
            pkg = itemView.findViewById(R.id.r_pkg);
            meta = itemView.findViewById(R.id.r_meta);
            cloud = itemView.findViewById(R.id.r_cloud);
        }
    }
}
