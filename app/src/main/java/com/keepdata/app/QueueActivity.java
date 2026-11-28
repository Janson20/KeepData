package com.keepdata.app;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/** 任务队列：只看排队、进度和失败原因，操作都在条目的弹窗里。 */
public class QueueActivity extends AppCompatActivity implements TaskQueue.Listener {

    /** 通知栏的「取消」按钮带这个 extra 过来 */
    public static final String EXTRA_CANCEL = "cancel";

    private QueueAdapter adapter;
    private RecyclerView list;
    private TextView empty;
    private TextView subtitle;
    private TaskQueue queue;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_queue);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        Ui.tintToolbarIcons(toolbar);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_add_download) {
                showAddDownloadDialog();
                return true;
            }
            if (item.getItemId() == R.id.action_clear_done) {
                queue.clearFinished();
                return true;
            }
            return false;
        });

        list = findViewById(R.id.queue_list);
        empty = findViewById(R.id.queue_empty);
        subtitle = findViewById(R.id.queue_subtitle);

        queue = TaskQueue.get(this);
        adapter = new QueueAdapter(this::showItemActions);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);
        queue.addListener(this);
        render();
        handleCancelIntent();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleCancelIntent();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    /** 从通知栏点了「取消」：进来先把正在跑的那个掐掉 */
    private void handleCancelIntent() {
        Intent intent = getIntent();
        if (intent == null || !intent.getBooleanExtra(EXTRA_CANCEL, false)) {
            return;
        }
        intent.removeExtra(EXTRA_CANCEL);
        TaskQueue.Item running = queue.running();
        if (running != null && queue.cancel(running)) {
            Ui.snack(findViewById(android.R.id.content), "已取消");
        }
    }

    @Override
    protected void onDestroy() {
        queue.removeListener(this);
        super.onDestroy();
    }

    @Override
    public void onQueueChanged() {
        runOnUiThread(this::render);
    }

    private void render() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        adapter.setItems(queue.snapshot());
        boolean isEmpty = queue.snapshot().isEmpty();
        empty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        list.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        int pending = queue.pendingCount();
        subtitle.setText(pending == 0 ? "空闲" : "还有 " + pending + " 个在排队");
    }

    /** 右上角「+」：贴一个 apk 直链，多线程下载后直接装 */
    private void showAddDownloadDialog() {
        View view = getLayoutInflater().inflate(R.layout.dialog_download, null);
        EditText url = view.findViewById(R.id.et_download_url);
        EditText threads = view.findViewById(R.id.et_download_threads);
        threads.setText("16");

        new MaterialAlertDialogBuilder(this)
                .setTitle("下载并安装 APK")
                .setView(view)
                .setNegativeButton("取消", null)
                .setPositiveButton("开始", (dialog, which) -> {
                    String link = url.getText() == null ? "" : url.getText().toString().trim();
                    View anchor = findViewById(android.R.id.content);
                    if (!link.startsWith("http://") && !link.startsWith("https://")) {
                        Ui.snack(anchor, "链接要以 http:// 或 https:// 开头");
                        return;
                    }
                    int count = 16;
                    try {
                        count = Integer.parseInt(threads.getText().toString().trim());
                    } catch (Throwable ignored) {
                    }
                    count = Math.max(1, Math.min(ApkDownloader.MAX_THREADS, count));
                    TaskQueue.get(this).enqueueDownload(link, count);
                    Ui.snack(anchor, "已加入任务队列，进度看通知");
                })
                .show();
    }

    private void showItemActions(TaskQueue.Item item) {
        final String[] actions;
        if (item.state == TaskQueue.State.RUNNING) {
            actions = new String[]{"取消"};
        } else if (item.state == TaskQueue.State.WAITING) {
            actions = new String[]{"取消", "移除"};
        } else if (item.state == TaskQueue.State.FAILED
                || item.state == TaskQueue.State.CANCELLED) {
            actions = new String[]{"重试", "移除"};
        } else {
            actions = new String[]{"移除"};
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(item.label)
                .setItems(actions, (dialog, which) -> {
                    String action = actions[which];
                    if ("重试".equals(action)) {
                        queue.retry(item);
                    } else if ("移除".equals(action)) {
                        queue.remove(item);
                    } else if ("取消".equals(action)) {
                        boolean ok = queue.cancel(item);
                        Ui.snack(findViewById(android.R.id.content),
                                ok ? "已取消" : "这个任务已经结束了");
                    }
                })
                .show();
    }
}
