package com.keepdata.app;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.textfield.TextInputEditText;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public class MainActivity extends AppCompatActivity implements ShellClient.Listener {

    private static final int REQ_SHIZUKU = 4021;

    /** AOSP 的 UserHandle.PER_USER_RANGE，公开 SDK 里没有这个常量。 */
    private static final int PER_USER_RANGE = 100000;

    private final Handler main = new Handler(Looper.getMainLooper());
    // 多线程：上传/下载卡住时不能把列表加载也堵死
    private final ExecutorService io = Executors.newFixedThreadPool(3);

    private final List<AppEntry> allApps = new ArrayList<>();
    private final List<AppEntry> shownApps = new ArrayList<>();
    private final List<RemovedRecord> removed = new ArrayList<>();

    private final Shizuku.OnBinderReceivedListener binderReceivedListener =
            () -> main.post(() -> {
                bindRetries = 0;
                refreshShizuku();
            });
    private final Shizuku.OnBinderDeadListener binderDeadListener =
            () -> main.post(() -> {
                bindRetries = 0;
                refreshShizuku();
            });
    private final Shizuku.OnRequestPermissionResultListener permissionListener =
            (requestCode, grantResult) -> main.post(() -> {
                bindRetries = 0;
                refreshShizuku();
            });

    private ShellClient shell;
    private RecordStore store;
    private AppListAdapter appAdapter;
    private RemovedAdapter removedAdapter;

    private View root;
    private View dotState;
    private TextView tvState;
    private TextView tvStateDesc;
    private MaterialButton btnStateAction;
    private TabLayout tabs;
    private RecyclerView listView;
    private View emptyView;
    private TextView emptyText;
    private View loadingView;
    private TextView tvStats;
    private TextInputEditText etSearch;

    private int tab = 0;
    private String query = "";
    private int bindRetries = 0;
    private String lastStateLog;

    private Map<String, Long> dataSizes = new HashMap<>();
    private final Map<String, Long> backupSizes = new HashMap<>();
    private View cardState;
    private LinearLayout cardContent;
    private SharedPreferences filters;
    private Set<String> cloudPkgs = new HashSet<>();
    private boolean cloudLoading = false;
    private boolean showSystem = false;
    private boolean showFramework = false;
    private boolean appsLoading = true;
    private boolean statsLoading = false;
    private boolean statsLoaded = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        root = findViewById(R.id.root);
        dotState = findViewById(R.id.dot_state);
        tvState = findViewById(R.id.tv_state);
        tvStateDesc = findViewById(R.id.tv_state_desc);
        btnStateAction = findViewById(R.id.btn_state_action);
        tabs = findViewById(R.id.tabs);
        listView = findViewById(R.id.list);
        emptyView = findViewById(R.id.empty_view);
        emptyText = findViewById(R.id.empty_text);
        loadingView = findViewById(R.id.loading);
        tvStats = findViewById(R.id.tv_stats);
        cardState = findViewById(R.id.card_state);
        cardContent = findViewById(R.id.card_content);
        cardState.setOnClickListener(v -> onStateAction());

        filters = getSharedPreferences("filters", MODE_PRIVATE);
        showSystem = filters.getBoolean("show_system", false);
        showFramework = filters.getBoolean("show_framework", false);
        etSearch = findViewById(R.id.et_search);
        tvStats.setOnClickListener(v -> {
            if (!Store.hasPublicAccess(this)) {
                showStorageDialog();
            }
        });

        store = new RecordStore(this);
        shell = new ShellClient(this);
        shell.setListener(this);

        appAdapter = new AppListAdapter(shownApps, this::showAppActions);
        removedAdapter = new RemovedAdapter(removed, this::showRemovedActions);

        listView.setLayoutManager(new LinearLayoutManager(this));
        listView.setAdapter(appAdapter);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setOnMenuItemClickListener(this::onMenuItem);
        syncFilterMenu(toolbar);
        tintMenuIcon(toolbar);

        tabs.addTab(tabs.newTab().setText(R.string.tab_installed));
        tabs.addTab(tabs.newTab().setText(R.string.tab_removed));
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                setTab(tab.getPosition());
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });

        btnStateAction.setOnClickListener(v -> onStateAction());

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s == null ? "" : s.toString().trim().toLowerCase();
                applyFilter();
            }
        });

        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
            Shizuku.addBinderDeadListener(binderDeadListener);
            Shizuku.addRequestPermissionResultListener(permissionListener);
        } catch (Throwable ignored) {
        }

        LogFile.write(this, "app start v" + BuildConfig.VERSION_NAME);
        setTab(0);
        loadInstalledApps();
        refreshShizuku();
    }

    @Override
    protected void onResume() {
        super.onResume();
        store.migrateIfNeeded();
        refreshShizuku();
        loadCloudState();
        pruneRestored();
        maybePromptStorage();
    }

    @Override
    protected void onDestroy() {
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener);
            Shizuku.removeBinderDeadListener(binderDeadListener);
            Shizuku.removeRequestPermissionResultListener(permissionListener);
        } catch (Throwable ignored) {
        }
        shell.unbind();
        io.shutdownNow();
        super.onDestroy();
    }

    /** 工具栏图标跟随主题着色，深色模式下才不会是一坨黑 */
    private void tintMenuIcon(MaterialToolbar toolbar) {
        int color = MaterialColors.getColor(toolbar, com.google.android.material.R.attr.colorOnSurface);
        MenuItem settings = toolbar.getMenu().findItem(R.id.action_settings);
        if (settings != null && settings.getIcon() != null) {
            Drawable icon = settings.getIcon().mutate();
            DrawableCompat.setTint(icon, color);
            settings.setIcon(icon);
        }
    }

    private void syncFilterMenu(MaterialToolbar toolbar) {
        Menu menu = toolbar.getMenu();
        MenuItem systemItem = menu.findItem(R.id.action_show_system);
        if (systemItem != null) {
            systemItem.setChecked(showSystem);
        }
        MenuItem frameworkItem = menu.findItem(R.id.action_show_framework);
        if (frameworkItem != null) {
            frameworkItem.setChecked(showFramework);
        }
    }

    private boolean onMenuItem(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_help) {
            showHelp();
            return true;
        }
        if (id == R.id.action_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        }
        if (id == R.id.action_show_system) {
            showSystem = !showSystem;
            item.setChecked(showSystem);
            filters.edit().putBoolean("show_system", showSystem).apply();
            applyFilter();
            return true;
        }
        if (id == R.id.action_show_framework) {
            showFramework = !showFramework;
            item.setChecked(showFramework);
            filters.edit().putBoolean("show_framework", showFramework).apply();
            applyFilter();
            return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- Shizuku

    @Override
    public void onShellStateChanged() {
        main.post(this::refreshShizuku);
    }

    private void refreshShizuku() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        ShizukuBridge.State state = ShizukuBridge.state(this);
        int colorRes;
        String title;
        String desc;
        String action;

        switch (state) {
            case NOT_INSTALLED:
                colorRes = R.color.md_error;
                title = "未检测到 Shizuku";
                desc = "先安装并启动 Shizuku（可用 adb 或无线调试启动），再回来授权。";
                action = "了解";
                break;
            case NOT_RUNNING:
                colorRes = R.color.md_warning;
                title = "Shizuku 未运行";
                desc = "打开 Shizuku 启动服务。手机重启后需要重新启动一次。";
                action = "打开";
                break;
            case NO_PERMISSION:
                colorRes = R.color.md_warning;
                title = "需要授权";
                desc = "允许本应用借用 Shizuku 的 shell 权限，才能卸载其它应用。";
                action = "授权";
                break;
            default:
                boolean ready = shell.isReady();
                colorRes = ready ? R.color.md_success : R.color.md_warning;
                title = ready ? "Shizuku 已连接" : "已授权，正在连接 shell…";
                desc = ready
                        ? "卸载时应用数据会留在系统里，重装同包名应用后自动恢复。"
                        : "第一次连接需要 1~2 秒。";
                action = "刷新";
                if (ready) {
                    bindRetries = 0;
                    loadStorageStats();
                } else if (bindRetries < 4) {
                    bindRetries++;
                    shell.bind();
                    main.postDelayed(this::refreshShizuku, 1200);
                } else {
                    desc = "连接超时，点「刷新」再试一次。";
                }
                break;
        }

        if (!state.name().equals(lastStateLog)) {
            lastStateLog = state.name();
            LogFile.write(this, "shizuku " + state + " shellReady=" + shell.isReady());
        }

        dotState.setBackgroundTintList(ColorStateList.valueOf(getColor(colorRes)));
        tvState.setText(title);
        tvStateDesc.setText(desc);
        btnStateAction.setText(action);

        // 连上以后收成一行，别占地方；点它可以直接刷新
        setCardCompact(state == ShizukuBridge.State.READY && shell.isReady());
    }

    private void setCardCompact(boolean compact) {
        if (cardContent == null) {
            return;
        }
        int pad = compact ? dp(10) : dp(16);
        cardContent.setPadding(pad, pad, pad, pad);
        tvStateDesc.setVisibility(compact ? View.GONE : View.VISIBLE);
        btnStateAction.setVisibility(compact ? View.GONE : View.VISIBLE);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void onStateAction() {
        ShizukuBridge.State state = ShizukuBridge.state(this);
        if (state == ShizukuBridge.State.NOT_INSTALLED) {
            openUrl("https://shizuku.rikka.app/download/");
            return;
        }
        if (state == ShizukuBridge.State.NOT_RUNNING) {
            openShizuku();
            return;
        }
        if (state == ShizukuBridge.State.NO_PERMISSION) {
            try {
                ShizukuBridge.requestPermission(REQ_SHIZUKU);
            } catch (Throwable t) {
                Ui.snack(root, "无法发起授权：" + t);
            }
            return;
        }
        bindRetries = 0;
        statsLoaded = false;
        refreshShizuku();
        loadInstalledApps();
        loadStorageStats();
    }

    private void openShizuku() {
        try {
            Intent intent = getPackageManager().getLaunchIntentForPackage(ShizukuBridge.SHIZUKU_PACKAGE);
            if (intent != null) {
                startActivity(intent);
                return;
            }
        } catch (Throwable ignored) {
        }
        openUrl("https://shizuku.rikka.app/download/");
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Ui.snack(root, "没有能打开链接的应用");
        }
    }

    // ------------------------------------------------------------------ lists

    private void loadInstalledApps() {
        appsLoading = true;
        updateEmpty();
        io.execute(() -> {
            List<AppEntry> list = AppRepository.load(this);
            main.post(() -> {
                allApps.clear();
                allApps.addAll(list);
                appsLoading = false;
                applyFilter();
            });
        });
    }

    private void pruneRestored() {
        List<RemovedRecord> records = store.all();
        if (records.isEmpty()) {
            return;
        }
        PackageManager pm = getPackageManager();
        for (RemovedRecord record : records) {
            boolean installed = true;
            try {
                pm.getPackageInfo(record.pkg, 0);
            } catch (Throwable t) {
                installed = false;
            }
            if (installed) {
                store.remove(record.pkg);
            }
        }
        applyFilter();
    }

    private void applyFilter() {
        shownApps.clear();
        for (AppEntry entry : allApps) {
            if (!isVisible(entry)) {
                continue;
            }
            if (query.isEmpty()
                    || entry.label.toLowerCase().contains(query)
                    || entry.pkg.toLowerCase().contains(query)) {
                shownApps.add(entry);
            }
        }
        appAdapter.notifyDataSetChanged();

        removed.clear();
        for (RemovedRecord record : store.all()) {
            if (query.isEmpty()
                    || record.label.toLowerCase().contains(query)
                    || record.pkg.toLowerCase().contains(query)) {
                removed.add(record);
            }
        }
        backupSizes.clear();
        for (RemovedRecord record : removed) {
            backupSizes.put(record.pkg, ApkBackup.totalSize(this, record.pkg));
        }
        removedAdapter.setCloudPackages(cloudPkgs);
        removedAdapter.setBackupSizes(backupSizes);
        updateStats();
        updateEmpty();
    }

    /** 系统应用、框架应用默认不显示，各自一个开关控制。 */
    private boolean isVisible(AppEntry entry) {
        if (entry.framework) {
            return showFramework;
        }
        if (entry.system) {
            return showSystem;
        }
        return true;
    }

    private void setTab(int index) {
        tab = index;
        listView.setAdapter(index == 0 ? appAdapter : removedAdapter);
        updateStats();
        updateEmpty();
    }

    private int countHiddenMatches() {
        int count = 0;
        for (AppEntry entry : allApps) {
            if (isVisible(entry)) {
                continue;
            }
            if (entry.label.toLowerCase().contains(query)
                    || entry.pkg.toLowerCase().contains(query)) {
                count++;
            }
        }
        return count;
    }

    private void updateEmpty() {
        if (tab == 0 && appsLoading) {
            loadingView.setVisibility(View.VISIBLE);
            emptyView.setVisibility(View.GONE);
            listView.setVisibility(View.GONE);
            tvStats.setText("正在读取应用列表…");
            return;
        }
        loadingView.setVisibility(View.GONE);

        boolean empty;
        String text;
        if (tab == 0) {
            empty = shownApps.isEmpty();
            text = query.isEmpty() ? getString(R.string.empty_apps) : getString(R.string.empty_search);
            if (empty && !query.isEmpty()) {
                int hidden = countHiddenMatches();
                if (hidden > 0) {
                    text += "（" + hidden + " 个系统/框架应用被开关隐藏）";
                }
            }
        } else {
            empty = removed.isEmpty();
            text = query.isEmpty() ? getString(R.string.empty_removed) : getString(R.string.empty_search);
        }
        emptyText.setText(text);
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void loadStorageStats() {
        if (statsLoading || statsLoaded || !shell.isReady()) {
            return;
        }
        statsLoading = true;
        io.execute(() -> {
            Map<String, Long> sizes = StorageStats.query(shell);
            main.post(() -> {
                statsLoading = false;
                statsLoaded = true;
                dataSizes = sizes;
                appAdapter.setDataSizes(sizes);
                removedAdapter.setDataSizes(sizes);
                updateStats();
            });
        });
    }

    private void updateStats() {
        if (tvStats == null) {
            return;
        }
        if (tab == 0 && appsLoading) {
            tvStats.setText("正在读取应用列表…");
            return;
        }
        if (tab == 0) {
            long total = 0L;
            boolean known = false;
            for (AppEntry entry : shownApps) {
                Long size = dataSizes.get(entry.pkg);
                if (size != null) {
                    total += size;
                    known = true;
                }
            }
            StringBuilder text = new StringBuilder(shownApps.size() + " 个应用");
            if (known) {
                text.append("  ·  数据合计 ").append(Ui.formatSize(total));
            }
            tvStats.setText(text.toString());
        } else {
            long data = 0L;
            long backup = 0L;
            boolean known = false;
            for (RemovedRecord record : removed) {
                Long size = dataSizes.get(record.pkg);
                if (size != null) {
                    data += size;
                    known = true;
                }
                Long apk = backupSizes.get(record.pkg);
                if (apk != null) {
                    backup += apk;
                }
            }
            StringBuilder text = new StringBuilder(removed.size() + " 条记录");
            if (known) {
                text.append("  ·  数据 ").append(Ui.formatSize(data));
            }
            if (backup > 0) {
                text.append("  ·  备份 ").append(Ui.formatSize(backup));
            }
            tvStats.setText(text.toString());
        }
        if (!Store.hasPublicAccess(this)) {
            tvStats.append("  ·  存在应用内");
        }
    }

    // -------------------------------------------------------------- actions UI

    private void showAppActions(AppEntry entry) {
        BottomSheetDialog sheet = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_actions, null);
        bindSheetHeader(view, entry.icon, entry.label,
                entry.version.isEmpty() ? entry.pkg : entry.pkg + "  ·  " + entry.version);
        LinearLayout container = view.findViewById(R.id.sheet_container);
        boolean webdav = WebDavConfig.isConfigured(this);

        addAction(container, R.drawable.ic_archive, "卸载（保留数据）", "只删应用本体，数据留在系统里",
                () -> {
                    sheet.dismiss();
                    confirmUninstall(entry, false, true);
                });
        addAction(container, R.drawable.ic_download, "备份安装包并卸载",
                webdav ? "备份后上传 WebDAV，本地不留" : "先把 APK 备份到本应用目录",
                () -> {
                    sheet.dismiss();
                    confirmUninstall(entry, true, true);
                });
        addAction(container, R.drawable.ic_delete, "彻底卸载（清除数据）", "应用和数据一起删除，不可恢复",
                () -> {
                    sheet.dismiss();
                    confirmUninstall(entry, false, false);
                });
        addAction(container, R.drawable.ic_info, "应用信息", null,
                () -> {
                    sheet.dismiss();
                    openAppInfo(entry.pkg);
                });

        sheet.setContentView(view);
        sheet.show();
    }

    private void showRemovedActions(RemovedRecord record) {
        List<File> files = ApkBackup.existing(this, record.pkg);
        BottomSheetDialog sheet = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_actions, null);
        bindSheetHeader(view, getDrawable(R.drawable.ic_archive), record.label,
                record.pkg + "  ·  卸载于 " + Ui.formatTime(record.time));
        LinearLayout container = view.findViewById(R.id.sheet_container);

        if (!files.isEmpty() || WebDavConfig.isConfigured(this)) {
            addAction(container, R.drawable.ic_restore, "重新安装",
                    files.isEmpty() ? "从 WebDAV 下载后安装" : "数据会自动恢复",
                    () -> {
                        sheet.dismiss();
                        doReinstall(record);
                    });
        }
        if (WebDavConfig.isConfigured(this) && !cloudPkgs.contains(record.pkg) && !files.isEmpty()) {
            addAction(container, R.drawable.ic_cloud_upload, "上传到 WebDAV",
                    WebDavConfig.deleteLocal(this) ? "上传后删掉本地那份" : null,
                    () -> {
                        sheet.dismiss();
                        uploadRecord(record);
                    });
        }
        addAction(container, R.drawable.ic_copy, "复制包名", null,
                () -> {
                    sheet.dismiss();
                    copy(record.pkg);
                });
        addAction(container, R.drawable.ic_close, "移除这条记录", "只删记录，不删数据",
                () -> {
                    sheet.dismiss();
                    confirmRemoveRecord(record);
                });

        sheet.setContentView(view);
        sheet.show();
    }

    private void bindSheetHeader(View view, Drawable icon, String title, String subtitle) {
        ImageView iconView = view.findViewById(R.id.sheet_icon);
        iconView.setImageDrawable(icon);
        ((TextView) view.findViewById(R.id.sheet_title)).setText(title);
        ((TextView) view.findViewById(R.id.sheet_sub)).setText(subtitle);
    }

    private void addAction(LinearLayout container, int iconRes, String title, String subtitle,
                           Runnable action) {
        View row = getLayoutInflater().inflate(R.layout.item_action, container, false);
        ((ImageView) row.findViewById(R.id.action_icon)).setImageResource(iconRes);
        ((TextView) row.findViewById(R.id.action_title)).setText(title);
        TextView sub = row.findViewById(R.id.action_sub);
        if (subtitle == null || subtitle.isEmpty()) {
            sub.setVisibility(View.GONE);
        } else {
            sub.setVisibility(View.VISIBLE);
            sub.setText(subtitle);
        }
        row.setOnClickListener(v -> action.run());
        container.addView(row);
    }

    private static long totalSize(List<File> files) {
        long total = 0L;
        for (File file : files) {
            total += file.length();
        }
        return total;
    }

    private void loadCloudState() {
        if (!WebDavConfig.isConfigured(this) || cloudLoading) {
            return;
        }
        cloudLoading = true;
        io.execute(() -> {
            Set<String> packages = new HashSet<>();
            try {
                WebDavClient client = WebDavConfig.client(this);
                if (client != null) {
                    BackupIndex index = BackupSync.fetchIndex(client);
                    for (BackupIndex.Item item : index.items) {
                        packages.add(item.pkg);
                    }
                }
            } catch (Throwable ignored) {
            }
            final Set<String> result = packages;
            main.post(() -> {
                cloudLoading = false;
                cloudPkgs = result;
                applyFilter();
            });
        });
    }

    /** 手动把本地备份传上去（老记录、或上次上传失败时用） */
    private void uploadRecord(RemovedRecord record) {
        final List<File> files = ApkBackup.existing(this, record.pkg);
        if (files.isEmpty()) {
            Ui.snack(root, "本地没有安装包了，没法上传");
            return;
        }
        final WebDavClient client = WebDavConfig.client(this);
        if (client == null) {
            Ui.snack(root, "先在设置里启用 WebDAV");
            return;
        }

        final Progress progress = showProgress("正在上传…", true, client::cancel);
        LogFile.write(this, "upload start " + record.pkg + " files=" + files.size()
                + " bytes=" + totalSize(files) + " -> " + client.baseUrl());

        io.execute(() -> {
            String error = null;
            long start = System.currentTimeMillis();
            try {
                BackupSync.upload(this, client, record.pkg, record.label, record.version, files,
                        (uploaded, size) -> main.post(() -> progress.setText(
                                "正在上传 " + Ui.formatSize(uploaded) + " / " + Ui.formatSize(size))));
                if (WebDavConfig.deleteLocal(this)) {
                    ApkBackup.delete(this, record.pkg);
                }
            } catch (Throwable t) {
                error = Ui.error(t);
            }
            LogFile.write(this, "upload end " + record.pkg + " error=" + error
                    + " cost=" + (System.currentTimeMillis() - start) + "ms");
            final String finalError = error;
            main.post(() -> {
                progress.dismiss();
                if (finalError != null) {
                    showFailure("上传失败", finalError);
                    return;
                }
                cloudPkgs.add(record.pkg);
                applyFilter();
                Ui.snack(root, WebDavConfig.deleteLocal(this)
                        ? "已上传，本地安装包已删除" : "已上传");
            });
        });
    }

    // -------------------------------------------------------------- uninstall

    private void confirmUninstall(AppEntry entry, boolean backupFirst, boolean keepData) {
        StringBuilder message = new StringBuilder();
        if (keepData) {
            message.append("只移除应用本体，数据（登录状态、设置、文件）会保留在系统里。\n")
                    .append("重新安装同包名的应用后，数据会自动恢复。");
        } else {
            message.append("应用和数据都会被删除，无法恢复。");
        }
        if (entry.framework) {
            message.append("\n\n这是系统框架包（跑在系统共享 UID 上），卸载可能导致系统异常甚至开不了机。");
        } else if (entry.system) {
            message.append("\n\n这是系统应用：可能只能卸载更新，也可能直接失败。");
        }
        if (backupFirst) {
            message.append(WebDavConfig.isConfigured(this)
                    ? "\n\n会先备份安装包并上传到 WebDAV，本地不留。"
                    : "\n\n会先把安装包备份到本应用的私有目录。");
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("卸载「" + entry.label + "」？")
                .setMessage(message.toString())
                .setNegativeButton("取消", null)
                .setPositiveButton("卸载", (dialog, which) -> doUninstall(entry, backupFirst, keepData))
                .show();
    }

    private void doUninstall(AppEntry entry, boolean backupFirst, boolean keepData) {
        if (!shell.isReady()) {
            Ui.snack(root, "Shizuku 还没就绪，请稍等或点「刷新」");
            refreshShizuku();
            return;
        }

        boolean upload = WebDavConfig.isConfigured(this);
        final Progress progress = showProgress(!backupFirst ? "正在卸载…"
                : upload ? "正在备份并上传…" : "正在备份并卸载…");
        // UserHandle.getUserId() 是 @hide 的系统 API，公开 SDK 里编译不过；
        // AOSP 的实现就是 uid / PER_USER_RANGE，这里用公开 API 等价实现。
        final int userId = Process.myUid() / PER_USER_RANGE;

        io.execute(() -> {
            String error = null;
            String output = "";
            boolean success = false;
            boolean uploaded = false;
            String uploadNote = null;
            try {
                if (backupFirst) {
                    List<File> local = ApkBackup.backup(this, entry.pkg);
                    WebDavClient dav = WebDavConfig.client(this);
                    if (dav != null) {
                        try {
                            BackupSync.upload(this, dav, entry.pkg, entry.label, entry.version, local);
                            uploaded = true;
                            if (WebDavConfig.deleteLocal(this)) {
                                ApkBackup.delete(this, entry.pkg);
                            }
                        } catch (Throwable t) {
                            uploadNote = "上传失败，安装包留在本地：" + Ui.error(t);
                        }
                    }
                }
                String command = "pm uninstall " + (keepData ? "-k " : "")
                        + "--user " + userId + " " + entry.pkg + " 2>&1";
                ShellClient.Result result = shell.exec(command);
                output = result.output;
                success = result.ok();
            } catch (Throwable t) {
                error = String.valueOf(t);
            }
            LogFile.write(this, "uninstall " + entry.pkg + " ok=" + success
                    + " uploaded=" + uploaded + " error=" + error
                    + " out=" + (output == null ? "" : output.trim()));

            final String finalError = error;
            final String finalOutput = output;
            final boolean finalSuccess = success;
            final boolean finalUploaded = uploaded;
            final String finalUploadNote = uploadNote;
            main.post(() -> {
                progress.dismiss();
                if (finalSuccess) {
                    if (keepData) {
                        if (finalUploaded) {
                            cloudPkgs.add(entry.pkg);
                        }
                        boolean backedUp = finalUploaded || !ApkBackup.existing(this, entry.pkg).isEmpty();
                        store.add(new RemovedRecord(entry.pkg, entry.label, entry.version,
                                backedUp, System.currentTimeMillis()));
                    }
                    loadInstalledApps();
                    applyFilter();
                    statsLoaded = false;
                    loadStorageStats();
                    if (finalUploadNote != null) {
                        Ui.snack(root, finalUploadNote);
                    } else if (finalUploaded) {
                        Ui.snack(root, "已卸载，安装包已传到 WebDAV");
                    } else {
                        Ui.snack(root, keepData ? "已卸载，数据已保留" : "已彻底卸载");
                    }
                    if (keepData) {
                        TabLayout.Tab removedTab = tabs.getTabAt(1);
                        if (removedTab != null) {
                            removedTab.select();
                        }
                    }
                } else {
                    showFailure("卸载失败", finalError != null ? finalError : finalOutput);
                }
            });
        });
    }

    // ---------------------------------------------------------------- restore

    private void confirmRemoveRecord(RemovedRecord record) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("移除这条记录？")
                .setMessage("只删除这条记录，不会删除应用数据。数据仍然留在系统里。")
                .setNegativeButton("取消", null)
                .setPositiveButton("移除", (dialog, which) -> {
                    store.remove(record.pkg);
                    applyFilter();
                })
                .show();
    }

    private void doReinstall(RemovedRecord record) {
        final List<File> local = ApkBackup.existing(this, record.pkg);
        final boolean canDownload = local.isEmpty() && WebDavConfig.isConfigured(this);
        if (local.isEmpty() && !canDownload) {
            Ui.snack(root, "没有安装包备份");
            return;
        }
        if (!shell.isReady()) {
            Ui.snack(root, "Shizuku 还没就绪");
            refreshShizuku();
            return;
        }

        final Progress progress = showProgress(canDownload ? "正在下载并安装…" : "正在重新安装…");

        io.execute(() -> {
            String error = null;
            String output = "";
            boolean success = false;
            boolean downloaded = false;
            try {
                List<File> files = local;
                if (files.isEmpty()) {
                    files = BackupSync.download(this, record.pkg);
                    downloaded = true;
                }
                // 私有目录里的 apk shell 读不到，先拷到它能读的位置
                List<File> ready = ApkBackup.forShell(this, files);
                StringBuilder command = new StringBuilder();
                if (ready.size() == 1) {
                    command.append("pm install -r \"")
                            .append(ready.get(0).getAbsolutePath())
                            .append("\" 2>&1");
                } else {
                    command.append("pm install-multiple -r ");
                    for (File file : ready) {
                        command.append('"').append(file.getAbsolutePath()).append("\" ");
                    }
                    command.append("2>&1");
                }
                ShellClient.Result result = shell.exec(command.toString());
                output = result.output;
                success = result.ok();
            } catch (Throwable t) {
                error = String.valueOf(t);
            }
            LogFile.write(this, "install " + record.pkg + " ok=" + success
                    + " error=" + error + " out=" + (output == null ? "" : output.trim()));

            final String finalError = error;
            final String finalOutput = output;
            final boolean finalSuccess = success;
            final boolean finalDownloaded = downloaded;
            main.post(() -> {
                progress.dismiss();
                if (finalSuccess) {
                    store.remove(record.pkg);
                    if (finalDownloaded) {
                        // 从云端临时拉下来的，装完就删，省空间
                        ApkBackup.delete(this, record.pkg);
                    }
                    loadInstalledApps();
                    applyFilter();
                    statsLoaded = false;
                    loadStorageStats();
                    Ui.snack(root, "已重新安装，数据已恢复");
                    TabLayout.Tab installedTab = tabs.getTabAt(0);
                    if (installedTab != null) {
                        installedTab.select();
                    }
                } else {
                    showFailure("安装失败", finalError != null ? finalError : finalOutput);
                }
            });
        });
    }

    // --------------------------------------------------------------- storage

    private void maybePromptStorage() {
        if (Store.hasPublicAccess(this)) {
            return;
        }
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            // Android 10 上分区存储绕不开，提示也没用
            return;
        }
        if (getSharedPreferences("ui", MODE_PRIVATE).getBoolean("storage_notice", false)) {
            return;
        }
        getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("storage_notice", true).apply();
        showStorageDialog();
    }

    private void showStorageDialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle("数据放在哪");
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            builder.setMessage("现在数据在：" + Store.describeRoot(this) + "\n\n"
                    + "这是应用私有目录，卸载本应用会一起删掉。Android 10 不允许应用直接写公开目录，"
                    + "只能这样，卸载前记得先导出。")
                    .setPositiveButton("知道了", null);
        } else {
            builder.setMessage("现在数据在：" + Store.describeRoot(this) + "\n\n"
                    + "如果这是应用私有目录，卸载本应用时记录和安装包备份会一起被删掉。\n"
                    + "授权「所有文件访问」后改存到 /sdcard/Download/KeepData/，卸载也不删。")
                    .setNegativeButton("暂不", null)
                    .setPositiveButton("去授权", (dialog, which) -> Store.requestAccess(this));
        }
        builder.show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == Store.REQ_STORAGE) {
            store.migrateIfNeeded();
            applyFilter();
        }
    }

    // ------------------------------------------------------------------ misc

    private static final class Progress {
        final AlertDialog dialog;
        final TextView text;

        Progress(AlertDialog dialog, TextView text) {
            this.dialog = dialog;
            this.text = text;
        }

        void setText(String message) {
            if (text != null) {
                text.setText(message);
            }
        }

        void dismiss() {
            try {
                dialog.dismiss();
            } catch (Throwable ignored) {
            }
        }
    }

    private Progress showProgress(String message) {
        return showProgress(message, false, null);
    }

    private Progress showProgress(String message, boolean cancelable, Runnable onCancel) {
        View view = getLayoutInflater().inflate(R.layout.dialog_progress, null);
        TextView text = view.findViewById(R.id.tv_progress);
        text.setText(message);
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this).setView(view);
        if (cancelable) {
            builder.setCancelable(true);
            builder.setNegativeButton("取消", (dialog, which) -> {
                if (onCancel != null) {
                    onCancel.run();
                }
            });
        } else {
            builder.setCancelable(false);
        }
        AlertDialog dialog = builder.create();
        dialog.show();
        return new Progress(dialog, text);
    }

    private void showFailure(String title, String detail) {
        String text = detail == null || detail.trim().isEmpty() ? "未知错误" : detail.trim();
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage(text)
                .setNegativeButton("关闭", null)
                .setPositiveButton("复制输出", (dialog, which) -> copy(text))
                .show();
    }

    private void copy(String text) {
        try {
            ClipboardManager manager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (manager != null) {
                manager.setPrimaryClip(ClipData.newPlainText("text", text));
                Ui.snack(root, "已复制");
            }
        } catch (Throwable ignored) {
        }
    }

    private void openAppInfo(String pkg) {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + pkg)));
        } catch (Throwable t) {
            Ui.snack(root, "打不开应用信息");
        }
    }

    private void showHelp() {
        String text = "为什么能保留数据\n"
                + "应用的数据（登录状态、设置、数据库）放在 /data/data/<包名>。"
                + "命令 pm uninstall -k 只删除应用本体，不删这个目录，"
                + "重装同包名应用后系统会自动把数据接回去。\n\n"
                + "权限从哪来\n"
                + "普通应用没有卸载其它应用的权限。Shizuku 通过 adb 或无线调试"
                + "启动一个 shell 身份的服务，本应用借它的权限执行 pm 命令。\n\n"
                + "注意事项\n"
                + "· 手机重启后 Shizuku 需要重新启动一次\n"
                + "· 部分系统的「空间清理」可能清掉已卸载应用留下的数据\n"
                + "· 换签名重装同名应用也能读到旧数据，只装可信来源\n"
                + "· 系统应用可能只能卸载更新，或者直接失败\n"
                + "· 「系统应用 / 框架应用」在右上角菜单里，默认关，打开后才会列出对应类别\n"
                + "  （框架应用指跑在系统共享 UID 上的核心包，卸了容易出问题）\n\n"
                + "数据放哪\n"
                + "· 已授权「所有文件访问」：/sdcard/Download/KeepData/，卸载本应用也不删\n"
                + "· 没授权：应用私有目录，卸载或清除数据会一起删掉";
        new MaterialAlertDialogBuilder(this)
                .setTitle("说明")
                .setMessage(text)
                .setPositiveButton("知道了", null)
                .show();
    }
}
