package com.keepdata.app;

import android.content.Context;
import android.graphics.Color;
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

public class AppListAdapter extends RecyclerView.Adapter<AppListAdapter.Holder> {

    public interface OnItemClickListener {
        void onItemClick(AppEntry entry);
    }

    /** 长按进入多选（批量卸载） */
    public interface OnItemLongClickListener {
        void onItemLongClick(AppEntry entry);
    }

    private final Context context;
    private final List<AppEntry> items;
    private final OnItemClickListener listener;
    private OnItemLongClickListener longListener;
    private Map<String, Long> dataSizes = Collections.emptyMap();
    private Set<String> selected = Collections.emptySet();
    private boolean selecting;
    private final int highlightColor;

    public AppListAdapter(Context context, List<AppEntry> items, OnItemClickListener listener) {
        this.context = context.getApplicationContext();
        this.items = items;
        this.listener = listener;
        this.highlightColor = MaterialColors.getColor(context,
                com.google.android.material.R.attr.colorSecondaryContainer, Color.TRANSPARENT);
    }

    public void setOnItemLongClickListener(OnItemLongClickListener listener) {
        this.longListener = listener;
    }

    public void setDataSizes(Map<String, Long> sizes) {
        this.dataSizes = sizes == null ? Collections.emptyMap() : sizes;
        notifyDataSetChanged();
    }

    /** 多选模式：选中的行铺一层 secondaryContainer */
    public void setSelection(Set<String> selected, boolean selecting) {
        this.selected = selected == null ? Collections.emptySet() : selected;
        this.selecting = selecting;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_app, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        AppEntry entry = items.get(position);

        StringBuilder sub = new StringBuilder(entry.pkg);
        if (!entry.version.isEmpty()) {
            sub.append("  ·  ").append(entry.version);
        }
        Long size = dataSizes.get(entry.pkg);
        if (size != null && size > 0) {
            sub.append("  ·  ").append(Ui.formatSize(size));
        }

        holder.name.setText(entry.label);
        holder.pkg.setText(sub.toString());
        if (entry.icon == null) {
            // 缓存里只存元数据，图标绑到这一行时才取
            try {
                entry.icon = context.getPackageManager().getApplicationIcon(entry.pkg);
            } catch (Throwable ignored) {
            }
        }
        holder.icon.setImageDrawable(entry.icon);
        if (entry.framework) {
            holder.tag.setText("框架");
            holder.tag.setVisibility(View.VISIBLE);
        } else if (entry.system) {
            holder.tag.setText("系统");
            holder.tag.setVisibility(View.VISIBLE);
        } else {
            holder.tag.setVisibility(View.GONE);
        }

        boolean checked = selecting && selected.contains(entry.pkg);
        holder.itemView.setBackgroundColor(checked ? highlightColor : Color.TRANSPARENT);

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onItemClick(entry);
            }
        });
        holder.itemView.setOnLongClickListener(v -> {
            if (longListener != null) {
                longListener.onItemLongClick(entry);
                return true;
            }
            return false;
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView name;
        final TextView pkg;
        final TextView tag;

        Holder(@NonNull View itemView) {
            super(itemView);
            icon = itemView.findViewById(R.id.icon);
            name = itemView.findViewById(R.id.name);
            pkg = itemView.findViewById(R.id.pkg);
            tag = itemView.findViewById(R.id.tag);
        }
    }
}
