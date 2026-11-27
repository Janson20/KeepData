package com.keepdata.app;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/** 上传队列：只看排队、进度和失败原因，操作都在条目的弹窗里。 */
public class QueueActivity extends AppCompatActivity implements UploadQueue.Listener {

    private QueueAdapter adapter;
    private RecyclerView list;
    private TextView empty;
    private TextView subtitle;
    private UploadQueue queue;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_queue);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_clear_done) {
                queue.clearFinished();
                return true;
            }
            return false;
        });

        list = findViewById(R.id.queue_list);
        empty = findViewById(R.id.queue_empty);
        subtitle = findViewById(R.id.queue_subtitle);

        queue = UploadQueue.get(this);
        adapter = new QueueAdapter(this::showItemActions);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);
        queue.addListener(this);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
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

    private void showItemActions(UploadQueue.Item item) {
        String[] actions;
        if (item.state == UploadQueue.State.FAILED) {
            actions = new String[]{"重试", "移除"};
        } else if (item.state == UploadQueue.State.DONE || item.state == UploadQueue.State.WAITING) {
            actions = new String[]{"移除"};
        } else {
            actions = new String[]{"上传中，无法操作"};
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(item.label)
                .setItems(actions, (dialog, which) -> {
                    if ("重试".equals(actions[which])) {
                        queue.retry(item);
                    } else if ("移除".equals(actions[which])) {
                        queue.remove(item);
                    }
                })
                .show();
    }
}
