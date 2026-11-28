package com.keepdata.app;

import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;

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
    /** 探过目录、确认数据已经被系统清理掉的包 */
    private Set<String> lostData = Collections.emptySet();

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

    public void setLostData(Set<String> packages) {
        this.lostData = packages == null ? Collections.emptySet() : packages;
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
        boolean cloud = cloudPackages.contains(record.pkg);
        boolean lost = lostData.contains(record.pkg);

        holder.name.setText(record.label);
        holder.cloud.setVisibility(cloud ? View.VISIBLE : View.GONE);

        if (lost) {
            holder.chip.setText("数据已丢失");
            holder.chip.setBackgroundTintList(ColorStateList.valueOf(
                    MaterialColors.getColor(holder.chip,
                            com.google.android.material.R.attr.colorErrorContainer, 0)));
            holder.chip.setTextColor(MaterialColors.getColor(holder.chip,
                    com.google.android.material.R.attr.colorOnErrorContainer, 0));
        } else {
            holder.chip.setText(cloud ? "已上传" : record.backedUp ? "仅本地" : "无备份");
            holder.chip.setBackgroundTintList(ColorStateList.valueOf(
                    MaterialColors.getColor(holder.chip,
                            com.google.android.material.R.attr.colorSurfaceVariant, 0)));
            holder.chip.setTextColor(MaterialColors.getColor(holder.chip,
                    com.google.android.material.R.attr.colorOnSurfaceVariant, 0));
        }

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
        if (lost) {
            meta.append("  ·  数据目录已被清理");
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
