package com.keepdata.app;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.List;

public class QueueAdapter extends RecyclerView.Adapter<QueueAdapter.Holder> {

    public interface OnItemClickListener {
        void onItemClick(TaskQueue.Item item);
    }

    private final List<TaskQueue.Item> items = new ArrayList<>();
    private final OnItemClickListener listener;

    public QueueAdapter(OnItemClickListener listener) {
        this.listener = listener;
    }

    public void setItems(List<TaskQueue.Item> next) {
        items.clear();
        items.addAll(next);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_queue, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        TaskQueue.Item item = items.get(position);
        boolean upload = item.type == TaskQueue.Type.UPLOAD;
        boolean install = item.type == TaskQueue.Type.INSTALL;
        boolean download = item.type == TaskQueue.Type.DOWNLOAD;

        holder.name.setText(item.label);
        holder.kind.setText(upload ? "上传" : install ? "安装" : download ? "下载" : "卸载");
        holder.pkg.setText(item.pkg);

        switch (item.state) {
            case RUNNING:
                holder.status.setText(item.stage == null ? "处理中…"
                        : item.stage + (item.total > 0
                        ? " " + Math.min(100, item.done * 100 / item.total) + "%" : "…"));
                holder.status.setTextColor(holder.itemView.getContext().getColor(R.color.md_primary));
                holder.progress.setVisibility(View.VISIBLE);
                holder.progress.setIndeterminate(item.total <= 0);
                if (item.total > 0) {
                    holder.progress.setMax(100);
                    holder.progress.setProgress((int) Math.min(100, item.done * 100 / item.total));
                }
                break;
            case DONE:
                holder.status.setText("已完成");
                holder.status.setTextColor(holder.itemView.getContext().getColor(R.color.md_success));
                holder.progress.setVisibility(View.GONE);
                break;
            case FAILED:
                holder.status.setText("失败");
                holder.status.setTextColor(holder.itemView.getContext().getColor(R.color.md_error));
                holder.progress.setVisibility(View.GONE);
                break;
            case CANCELLED:
                holder.status.setText("已取消");
                holder.status.setTextColor(holder.itemView.getContext()
                        .getColor(R.color.md_on_surface_variant));
                holder.progress.setVisibility(View.GONE);
                break;
            default:
                holder.status.setText(upload ? "等待上传"
                        : install ? "等待安装" : download ? "等待下载" : "等待卸载");
                holder.status.setTextColor(holder.itemView.getContext()
                        .getColor(R.color.md_on_surface_variant));
                holder.progress.setVisibility(View.GONE);
                break;
        }

        if (item.state == TaskQueue.State.FAILED && item.error != null) {
            holder.pkg.setText(item.pkg + "\n" + item.error);
        }

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onItemClick(item);
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView kind;
        final TextView pkg;
        final TextView status;
        final LinearProgressIndicator progress;

        Holder(@NonNull View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.q_name);
            kind = itemView.findViewById(R.id.q_kind);
            pkg = itemView.findViewById(R.id.q_pkg);
            status = itemView.findViewById(R.id.q_status);
            progress = itemView.findViewById(R.id.q_progress);
        }
    }
}
