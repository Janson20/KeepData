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

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.textfield.TextInputEditText;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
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

    private final TaskQueue.Listener queueListener = () -> main.post(() -> {
        // 队列空下来再刷新，避免每个进度事件都刷新界面、发网络请求
        if (TaskQueue.get(this).pendingCount() == 0) {
            // 队列里可能刚卸载完一个包：记录、数据大小都要重取
            statsLoaded = false;
            loadInstalledApps();
            loadCloudState();
            loadStorageStats();
            applyFilter();
        }
    });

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

    private MaterialToolbar toolbar;
    /** 多选模式：长按进入，选中的包准备批量卸载 */
    private boolean selecting;
    private final Set<String> selected = new HashSet<>();
    /** 探到的「数据目录还在」的包；null = 没探到，界面不标丢失 */
    private Set<String> dataAlive;
    /** 那次探测覆盖了哪些包，新加进来的记录不算丢失 */
    private Set<String> probedPkgs;
    private String sortMode = "name";
    private long minSize;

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
    private boolean githubSearching = false;
    private boolean appsRefreshing = false;
    private String appsSignature = "";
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
        sortMode = filters.getString("sort", "name");
        minSize = filters.getLong("min_size", 0L);
        etSearch = findViewById(R.id.et_search);
        tvStats.setOnClickListener(v -> {
            if (!Store.hasPublicAccess(this)) {
                showStorageDialog();
                return;
            }
            if (dataSizes == null || dataSizes.isEmpty()) {
                if (!Store.hasUsageAccess(this)) {
                    Store.requestUsageAccess(this);
                } else {
                    Ui.snack(root, "还是没读到，重新打开本应用再试一次");
                }
            }
        });

        store = new RecordStore(this);
        TaskQueue.get(this).addListener(queueListener);
        shell = new ShellClient(this);
        shell.setListener(this);

        appAdapter = new AppListAdapter(this, shownApps, this::onAppClick);
        appAdapter.setOnItemLongClickListener(this::onAppLongClick);
        removedAdapter = new RemovedAdapter(removed, this::showRemovedActions);

        listView.setLayoutManager(new LinearLayoutManager(this));
        listView.setAdapter(appAdapter);

        toolbar = findViewById(R.id.toolbar);
        toolbar.setOnMenuItemClickListener(this::onMenuItem);
        syncFilterMenu(toolbar);
        Ui.tintToolbarIcons(toolbar);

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

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (selecting) {
                    exitSelection();
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
            }
        });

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

        // 先用上次的缓存把列表铺出来，再后台刷新
        List<AppEntry> cached = AppCache.load(this);
        if (!cached.isEmpty()) {
            allApps.addAll(cached);
            appsLoading = false;
            appsSignature = signature(cached);
        }
        setTab(0);
        applyFilter();
        loadInstalledApps();
        refreshShizuku();
    }

    @Override
    protected void onResume() {
        super.onResume();
        store.migrateIfNeeded();
        refreshShizuku();
        loadCloudState();
        loadInstalledApps();
        TaskQueue.get(this).autoEnqueue();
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
        TaskQueue.get(this).removeListener(queueListener);
        shell.unbind();
        io.shutdownNow();
        super.onDestroy();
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
        MenuItem sortName = menu.findItem(R.id.action_sort_name);
        if (sortName != null) {
            sortName.setChecked(!"size".equals(sortMode));
        }
        MenuItem sortSize = menu.findItem(R.id.action_sort_size);
        if (sortSize != null) {
            sortSize.setChecked("size".equals(sortMode));
        }
        MenuItem bigOnly = menu.findItem(R.id.action_filter_big);
        if (bigOnly != null) {
            bigOnly.setChecked(minSize > 0);
        }
    }

    private boolean onMenuItem(MenuItem item) {
        int id = item.getItemId();
        if (selecting) {
            if (id == R.id.action_select_all) {
                selectAllVisible();
                return true;
            }
            if (id == R.id.action_select_cancel) {
                exitSelection();
                return true;
            }
            if (id == R.id.action_batch_uninstall) {
                showBatchActions();
                return true;
            }
            return false;
        }
        if (id == R.id.action_sort_name) {
            sortMode = "name";
            item.setChecked(true);
            filters.edit().putString("sort", sortMode).apply();
            applyFilter();
            return true;
        }
        if (id == R.id.action_sort_size) {
            sortMode = "size";
            item.setChecked(true);
            filters.edit().putString("sort", sortMode).apply();
            applyFilter();
            return true;
        }
        if (id == R.id.action_filter_big) {
            minSize = minSize > 0 ? 0L : 100L * 1024 * 1024;
            item.setChecked(minSize > 0);
            filters.edit().putLong("min_size", minSize).apply();
            applyFilter();
            return true;
        }
        if (id == R.id.action_select_mode) {
            if (tab != 0) {
                Ui.snack(root, "多选只用在「已安装」里");
                return true;
            }
            startSelection();
            return true;
        }
        if (id == R.id.action_help) {
            showHelp();
            return true;
        }
        if (id == R.id.action_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        }
        if (id == R.id.action_queue) {
            startActivity(new Intent(this, QueueActivity.class));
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
        if (appsRefreshing) {
            return;
        }
        appsRefreshing = true;
        if (allApps.isEmpty()) {
            appsLoading = true;
            updateEmpty();
        }
        io.execute(() -> {
            List<AppEntry> list = AppCache.refresh(this);
            String signature = signature(list);
            main.post(() -> {
                appsRefreshing = false;
                appsLoading = false;
                if (signature.equals(appsSignature) && !allApps.isEmpty()) {
                    return;   // 和缓存一致，不用重绘
                }
                appsSignature = signature;
                allApps.clear();
                allApps.addAll(list);
                applyFilter();
            });
        });
    }

    private static String signature(List<AppEntry> apps) {
        StringBuilder builder = new StringBuilder();
        for (AppEntry entry : apps) {
            builder.append(entry.pkg).append('|');
        }
        return Integer.toHexString(builder.toString().hashCode()) + ":" + apps.size();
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
            if (!isVisible(entry) || !matchesQuery(entry.label, entry.pkg)
                    || !passesSizeFilter(entry.pkg)) {
                continue;
            }
            shownApps.add(entry);
        }
        sortApps(shownApps);
        appAdapter.notifyDataSetChanged();

        removed.clear();
        for (RemovedRecord record : store.all()) {
            if (!matchesQuery(record.label, record.pkg) || !passesSizeFilter(record.pkg)) {
                continue;
            }
            removed.add(record);
        }
        sortRemoved(removed);
        backupSizes.clear();
        for (RemovedRecord record : removed) {
            backupSizes.put(record.pkg, ApkBackup.totalSize(this, record.pkg));
        }
        removedAdapter.setCloudPackages(cloudPkgs);
        removedAdapter.setBackupSizes(backupSizes);
        removedAdapter.setLostData(lostData());
        updateStats();
        updateEmpty();
    }

    private boolean matchesQuery(String label, String pkg) {
        return query.isEmpty()
                || label.toLowerCase().contains(query)
                || pkg.toLowerCase().contains(query);
    }

    /** 没读到数据大小时不过滤，否则 Shizuku 没连上会把列表刷成空的 */
    private boolean passesSizeFilter(String pkg) {
        if (minSize <= 0 || dataSizes == null || dataSizes.isEmpty()) {
            return true;
        }
        Long size = dataSizes.get(pkg);
        return size != null && size >= minSize;
    }

    private long sizeOf(String pkg) {
        Long size = dataSizes == null ? null : dataSizes.get(pkg);
        return size == null ? -1L : size;
    }

    private void sortApps(List<AppEntry> list) {
        if ("size".equals(sortMode)) {
            Collections.sort(list, (a, b) -> {
                long sa = sizeOf(a.pkg);
                long sb = sizeOf(b.pkg);
                if (sa != sb) {
                    return Long.compare(sb, sa);
                }
                return a.label.compareToIgnoreCase(b.label);
            });
            return;
        }
        Collections.sort(list, (a, b) -> a.label.compareToIgnoreCase(b.label));
    }

    private void sortRemoved(List<RemovedRecord> list) {
        if ("size".equals(sortMode)) {
            Collections.sort(list, (a, b) -> {
                long sa = sizeOf(a.pkg);
                long sb = sizeOf(b.pkg);
                if (sa != sb) {
                    return Long.compare(sb, sa);
                }
                return a.label.compareToIgnoreCase(b.label);
            });
            return;
        }
        Collections.sort(list, (a, b) -> a.label.compareToIgnoreCase(b.label));
    }

    /** 探测覆盖过、但现在目录没了的包 */
    private boolean isLost(RemovedRecord record) {
        return dataAlive != null && probedPkgs != null
                && probedPkgs.contains(record.pkg) && !dataAlive.contains(record.pkg);
    }

    private Set<String> lostData() {
        Set<String> lost = new HashSet<>();
        for (RemovedRecord record : removed) {
            if (isLost(record)) {
                lost.add(record.pkg);
            }
        }
        return lost;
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
        if (selecting) {
            exitSelection();
        }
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
        if (statsLoading || !shell.isReady()) {
            return;
        }
        if (statsLoaded && dataSizes != null && !dataSizes.isEmpty()) {
            return;
        }
        final List<String> installed = new ArrayList<>();
        for (AppEntry entry : allApps) {
            installed.add(entry.pkg);
        }
        statsLoading = true;
        io.execute(() -> {
            Map<String, Long> sizes = new HashMap<>();
            Set<String> alive = null;
            Set<String> probed = null;
            String source = "dumpsys";
            String error = null;
            long started = System.currentTimeMillis();
            try {
                sizes = StorageStats.query(shell, this);
                if (sizes.isEmpty()) {
                    // dumpsys 读不到（有些 ROM 就是这么干的）就换 StorageStatsManager，
                    // 这条路要用户在「使用情况访问」里授权
                    sizes = StorageStats.queryByManager(this, installed);
                    source = "manager";
                }
                List<String> pkgs = new ArrayList<>();
                for (RemovedRecord record : store.all()) {
                    pkgs.add(record.pkg);
                }
                // 探不出结果时是 null：宁可啥也不标，也不要误报「数据已丢失」
                alive = StorageStats.alive(shell, pkgs, getPackageName());
                probed = alive == null ? null : new HashSet<>(pkgs);
            } catch (Throwable t) {
                error = Ui.error(t);
            }
            final Map<String, Long> resultSizes = sizes;
            final Set<String> resultAlive = alive;
            final Set<String> resultProbed = probed;
            final String resultError = error;
            final String resultSource = source;
            final long elapsed = System.currentTimeMillis() - started;
            main.post(() -> {
                statsLoading = false;
                // 没读到就留着下次再试（onResume / 状态刷新时会被叫到）
                statsLoaded = !resultSizes.isEmpty();
                dataSizes = resultSizes;
                dataAlive = resultAlive;
                probedPkgs = resultProbed;
                if (resultError != null) {
                    LogFile.write(this, "stats failed: " + resultError);
                } else {
                    LogFile.write(this, "stats " + resultSizes.size() + " via " + resultSource
                            + " (" + elapsed + "ms)");
                }
                appAdapter.setDataSizes(resultSizes);
                removedAdapter.setDataSizes(resultSizes);
                removedAdapter.setLostData(lostData());
                updateStats();
                updateEmpty();
                if (resultSizes.isEmpty()) {
                    maybePromptUsageAccess();
                }
            });
        });
    }

    /** 两条路都读不到占用时，说明缺「使用情况访问」，提示一次 */
    private void maybePromptUsageAccess() {
        if (Store.hasUsageAccess(this)) {
            return;
        }
        SharedPreferences ui = getSharedPreferences("ui", MODE_PRIVATE);
        if (ui.getBoolean("usage_notice", false)) {
            return;
        }
        ui.edit().putBoolean("usage_notice", true).apply();
        new MaterialAlertDialogBuilder(this)
                .setTitle("读不到应用占多少空间")
                .setMessage("Android 不允许应用直接查别的应用的数据大小。"
                        + "本应用先用 Shizuku 问系统，读不到就得靠「使用情况访问」。\n\n"
                        + "授权后列表才会显示每个应用的占用，按大小排序和"
                        + "「只看大于 100 MB」也才有意义。")
                .setNegativeButton("暂不", null)
                .setPositiveButton("去授权", (dialog, which) -> Store.requestUsageAccess(this))
                .show();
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
            int lost = lostData().size();
            if (lost > 0) {
                text.append("  ·  ").append(lost).append(" 条数据已丢失");
            }
            tvStats.setText(text.toString());
        }
        if (dataSizes == null || dataSizes.isEmpty()) {
            if (!shell.isReady()) {
                tvStats.append("  ·  Shizuku 未连接，读不到占用");
            } else if (!Store.hasUsageAccess(this)) {
                tvStats.append("  ·  没读到占用，点这行去授权");
            } else {
                tvStats.append("  ·  没读到占用");
            }
        }
        if (minSize > 0 && (dataSizes == null || dataSizes.isEmpty())) {
            tvStats.append("  ·  筛选没生效");
        }
        if (!Store.hasPublicAccess(this)) {
            tvStats.append("  ·  存在应用内");
        }
    }

    // -------------------------------------------------------------- 多选批量

    private void onAppClick(AppEntry entry) {
        if (selecting) {
            toggleSelected(entry.pkg);
            return;
        }
        showAppActions(entry);
    }

    /** 长按进入多选，再点别的行就是加选 */
    private void onAppLongClick(AppEntry entry) {
        if (tab != 0) {
            return;
        }
        if (!selecting) {
            startSelection();
        }
        toggleSelected(entry.pkg);
    }

    /** 右上角菜单「多选卸载」和长按都走这里 */
    private void startSelection() {
        if (selecting) {
            return;
        }
        selecting = true;
        selected.clear();
        enterSelectionUi();
        Ui.snack(root, "点应用开始选，可以多选；返回键退出");
    }

    private void toggleSelected(String pkg) {
        if (!selected.remove(pkg)) {
            selected.add(pkg);
        }
        if (selected.isEmpty()) {
            exitSelection();
            return;
        }
        updateSelectionTitle();
        appAdapter.setSelection(selected, true);
    }

    private void updateSelectionTitle() {
        toolbar.setTitle(selected.isEmpty()
                ? "选择要卸载的应用"
                : "已选 " + selected.size() + " 项");
    }

    private void enterSelectionUi() {
        toolbar.setNavigationIcon(R.drawable.ic_close);
        toolbar.setNavigationOnClickListener(v -> exitSelection());
        toolbar.setSubtitle(null);
        toolbar.getMenu().clear();
        toolbar.inflateMenu(R.menu.menu_select);
        Ui.tintToolbarIcons(toolbar);
        updateSelectionTitle();
        appAdapter.setSelection(selected, true);
    }

    private void exitSelection() {
        if (!selecting && selected.isEmpty()) {
            return;
        }
        selecting = false;
        selected.clear();
        appAdapter.setSelection(selected, false);
        toolbar.setNavigationIcon(null);
        toolbar.setNavigationOnClickListener(null);
        toolbar.setTitle(R.string.app_name);
        toolbar.setSubtitle(R.string.app_subtitle);
        toolbar.getMenu().clear();
        toolbar.inflateMenu(R.menu.menu_main);
        syncFilterMenu(toolbar);
        Ui.tintToolbarIcons(toolbar);
    }

    private void selectAllVisible() {
        selected.clear();
        for (AppEntry entry : shownApps) {
            selected.add(entry.pkg);
        }
        if (selected.isEmpty()) {
            exitSelection();
            return;
        }
        updateSelectionTitle();
        appAdapter.setSelection(selected, true);
    }

    /** 多选后的「卸载」按钮，先给和单个应用一样的三种方式 */
    private void showBatchActions() {
        List<AppEntry> targets = selectedEntries();
        if (targets.isEmpty()) {
            Ui.snack(root, "还没有选中应用");
            return;
        }
        BottomSheetDialog sheet = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_actions, null);
        bindSheetHeader(view, getDrawable(R.drawable.ic_archive),
                "卸载选中的 " + targets.size() + " 个应用", "先选一种卸载方式");
        LinearLayout container = view.findViewById(R.id.sheet_container);
        boolean webdav = WebDavConfig.isConfigured(this);

        addAction(container, R.drawable.ic_archive, "卸载（保留数据）", "只删应用本体，数据留在系统里",
                () -> {
                    sheet.dismiss();
                    confirmBatchUninstall(false, true);
                });
        addAction(container, R.drawable.ic_download, "备份安装包并卸载",
                webdav ? "备份后上传 WebDAV，本地不留" : "先把 APK 备份到本应用目录",
                () -> {
                    sheet.dismiss();
                    confirmBatchUninstall(true, true);
                });
        addAction(container, R.drawable.ic_delete, "彻底卸载（清除数据）", "应用和数据一起删除，不可恢复",
                () -> {
                    sheet.dismiss();
                    confirmBatchUninstall(false, false);
                });

        sheet.setContentView(view);
        sheet.show();
    }

    private List<AppEntry> selectedEntries() {
        List<AppEntry> targets = new ArrayList<>();
        for (AppEntry entry : allApps) {
            if (selected.contains(entry.pkg)) {
                targets.add(entry);
            }
        }
        return targets;
    }

    private void confirmBatchUninstall(boolean backupFirst, boolean keepData) {
        List<AppEntry> targets = selectedEntries();
        if (targets.isEmpty()) {
            Ui.snack(root, "还没有选中应用");
            return;
        }

        StringBuilder message = new StringBuilder();
        if (keepData) {
            message.append("只移除应用本体，数据（登录状态、设置、文件）会留在系统里，")
                    .append("重装同包名应用后自动恢复。\n\n");
        } else {
            message.append("应用和数据都会被删除，无法恢复。\n\n");
        }
        message.append("卸载选中的 ").append(targets.size()).append(" 个应用？");
        boolean risky = false;
        for (AppEntry entry : targets) {
            if (entry.framework || entry.system) {
                risky = true;
                break;
            }
        }
        if (risky) {
            message.append("\n\n其中包含系统/框架应用：可能只能卸载更新，也可能直接失败。");
        }
        if (backupFirst) {
            message.append(WebDavConfig.isConfigured(this)
                    ? "\n\n先备份安装包并上传 WebDAV，再卸载，全部丢进任务队列。"
                    : "\n\n先备份安装包再卸载，全部丢进任务队列。");
        } else {
            message.append("\n\n全部丢进任务队列，一个一个跑。");
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle(keepData ? "批量卸载" : "批量彻底卸载")
                .setMessage(message.toString())
                .setNegativeButton("取消", null)
                .setPositiveButton("开始", (dialog, which) -> {
                    ensureNotificationPermission();
                    int queued = 0;
                    int skipped = 0;
                    for (AppEntry entry : targets) {
                        TaskQueue.Item item = TaskQueue.get(this).enqueueUninstall(
                                entry.pkg, entry.label, entry.version, backupFirst, keepData);
                        if (item == null) {
                            skipped++;
                        } else {
                            queued++;
                        }
                    }
                    exitSelection();
                    StringBuilder text = new StringBuilder("已加入队列 ").append(queued).append(" 个");
                    if (skipped > 0) {
                        text.append("，跳过 ").append(skipped).append(" 个（已在队列里）");
                    }
                    Ui.snack(root, text.toString());
                })
                .show();
    }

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
        String subtitle = record.pkg + "  ·  卸载于 " + Ui.formatTime(record.time);
        if (isLost(record)) {
            subtitle += "\n数据目录已被系统清理，重装也回不来";
        }
        bindSheetHeader(view, getDrawable(R.drawable.ic_archive), record.label, subtitle);
        LinearLayout container = view.findViewById(R.id.sheet_container);

        boolean lost = isLost(record);
        boolean hasBackup = !files.isEmpty() || WebDavConfig.isConfigured(this);
        if (hasBackup) {
            addAction(container, R.drawable.ic_restore, "重新安装",
                    lost ? "数据已经没了，只会装回应用"
                            : files.isEmpty() ? "从 WebDAV 下载后安装" : "数据会自动恢复",
                    () -> {
                        sheet.dismiss();
                        doReinstall(record);
                    });
        }
        addAction(container, R.drawable.ic_download,
                hasBackup ? "从 GitHub 装" : "去 GitHub 找安装包",
                hasBackup ? "按名称搜 releases，挑一个装（包名不对会被拦下）"
                        : "没有备份：先按名称搜 releases，找不到再去商店",
                () -> {
                    sheet.dismiss();
                    findOnGithub(record);
                });
        addAction(container, R.drawable.ic_search, "去应用商店", "按包名打开商店的详情页",
                () -> {
                    sheet.dismiss();
                    openStore(record.pkg);
                });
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

    /** Android 13+ 要有通知权限，常驻进度条才显示得出来 */
    private void ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 4403);
        }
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

    /** 只入队，真正的上传在 TaskQueue 的后台线程里跑，不挡界面 */
    private void uploadRecord(RemovedRecord record) {
        List<File> files = ApkBackup.existing(this, record.pkg);
        if (files.isEmpty()) {
            Ui.snack(root, "本地没有安装包了，没法上传");
            return;
        }
        if (!WebDavConfig.isConfigured(this)) {
            Ui.snack(root, "先在设置里启用 WebDAV");
            return;
        }
        ensureNotificationPermission();
        TaskQueue.Item item = TaskQueue.get(this)
                .enqueue(TaskQueue.Type.UPLOAD, record.pkg, record.label, record.version);
        Ui.snack(root, item == null ? "已经在队列里了" : "已加入任务队列");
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
                    ? "\n\n会加入任务队列：先备份安装包并上传到 WebDAV，再卸载，本地不留。"
                    : "\n\n会加入任务队列：先备份安装包，再卸载。");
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

        if (backupFirst) {
            // 备份 + 上传比较慢，整条流程交给任务队列，不挡前台
            ensureNotificationPermission();
            TaskQueue.Item item = TaskQueue.get(this).enqueueUninstall(
                    entry.pkg, entry.label, entry.version, true, keepData);
            Ui.snack(root, item == null ? "已经在队列里了" : "已加入任务队列，进度看通知");
            return;
        }

        final Progress progress = showProgress("正在卸载…");
        final int userId = Process.myUid() / PER_USER_RANGE;

        io.execute(() -> {
            String error = null;
            String output = "";
            boolean success = false;
            try {
                String command = "pm uninstall " + (keepData ? "-k " : "")
                        + "--user " + userId + " " + entry.pkg + " 2>&1";
                ShellClient.Result result = shell.exec(command);
                output = result.output;
                success = result.ok();
            } catch (Throwable t) {
                error = String.valueOf(t);
            }
            LogFile.write(this, "uninstall " + entry.pkg + " ok=" + success
                    + " error=" + error + " out=" + (output == null ? "" : output.trim()));

            final String finalError = error;
            final String finalOutput = output;
            final boolean finalSuccess = success;
            main.post(() -> {
                progress.dismiss();
                if (finalSuccess) {
                    if (keepData) {
                        boolean backedUp = !ApkBackup.existing(this, entry.pkg).isEmpty();
                        store.add(new RemovedRecord(entry.pkg, entry.label, entry.version,
                                backedUp, System.currentTimeMillis()));
                    }
                    loadInstalledApps();
                    applyFilter();
                    statsLoaded = false;
                    loadStorageStats();
                    Ui.snack(root, keepData ? "已卸载，数据已保留" : "已彻底卸载");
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

    // ---------------------------------------------------------------- GitHub

    /** 没有安装包备份时，按名称去 GitHub 找 releases */
    private void findOnGithub(RemovedRecord record) {
        if (githubSearching) {
            Ui.snack(root, "上一个搜索还没回来");
            return;
        }
        githubSearching = true;
        Progress progress = showProgress("正在搜 GitHub…");
        io.execute(() -> {
            List<GithubFinder.Candidate> found = null;
            String error = null;
            try {
                found = GithubFinder.find(this, record.label, record.pkg);
            } catch (Throwable t) {
                error = Ui.error(t);
            }
            final List<GithubFinder.Candidate> result = found;
            final String finalError = error;
            main.post(() -> {
                githubSearching = false;
                progress.dismiss();
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (finalError != null) {
                    showFailure("搜 GitHub 失败", finalError);
                    return;
                }
                if (result == null || result.isEmpty()) {
                    promptStore(record);
                    return;
                }
                showGithubCandidates(record, result);
            });
        });
    }

    private void showGithubCandidates(RemovedRecord record, List<GithubFinder.Candidate> found) {
        BottomSheetDialog sheet = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_actions, null);
        bindSheetHeader(view, getDrawable(R.drawable.ic_download), "可能是这些项目",
                "按「" + record.label + "」搜出来的，装之前会核对包名");
        LinearLayout container = view.findViewById(R.id.sheet_container);

        for (GithubFinder.Candidate candidate : found) {
            String title = candidate.fullName()
                    + (candidate.stars > 0 ? "  ·  ★" + candidate.stars : "");
            StringBuilder sub = new StringBuilder();
            if (candidate.description != null && !candidate.description.isEmpty()) {
                sub.append(candidate.description).append('\n');
            }
            sub.append(candidate.apkName);
            if (candidate.apkSize > 0) {
                sub.append("  ·  ").append(Ui.formatSize(candidate.apkSize));
            }
            addAction(container, R.drawable.ic_download, title, sub.toString(), () -> {
                sheet.dismiss();
                installFromGithub(record, candidate);
            });
        }

        addAction(container, R.drawable.ic_search, "都不是，去应用商店", null, () -> {
            sheet.dismiss();
            openStore(record.pkg);
        });

        sheet.setContentView(view);
        sheet.show();
    }

    private void installFromGithub(RemovedRecord record, GithubFinder.Candidate candidate) {
        ensureNotificationPermission();
        // 4 线程：GitHub 的下载地址要先跳一次，开太多并发容易被打回
        TaskQueue.Item item = TaskQueue.get(this).enqueueDownload(candidate.apkUrl, 4, record.pkg);
        Ui.snack(root, item == null ? "已经在下载队列里了" : "已加入队列，装完数据会自动回来");
    }

    private void promptStore(RemovedRecord record) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("GitHub 上没找到")
                .setMessage("没有搜到带安装包、又对得上「" + record.label + "」的项目。"
                        + "可以去应用商店按包名看看。")
                .setNegativeButton("取消", null)
                .setPositiveButton("去应用商店", (dialog, which) -> openStore(record.pkg))
                .show();
    }

    private void openStore(String pkg) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg)));
            return;
        } catch (Throwable ignored) {
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=" + pkg)));
        } catch (Throwable t) {
            Ui.snack(root, "没有能打开应用商店的应用");
        }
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
        List<File> local = ApkBackup.existing(this, record.pkg);
        boolean canDownload = local.isEmpty() && WebDavConfig.isConfigured(this);
        if (local.isEmpty() && !canDownload) {
            Ui.snack(root, "没有安装包备份");
            return;
        }
        ensureNotificationPermission();
        TaskQueue.Item item = TaskQueue.get(this)
                .enqueue(TaskQueue.Type.INSTALL, record.pkg, record.label, record.version);
        Ui.snack(root, item == null ? "已经在队列里了" : "已加入任务队列，去队列页看进度");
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
                + "· 部分系统的「空间清理」可能清掉已卸载应用留下的数据；"
                + "本应用会去探 /data/data 还在不在，被清掉的记录会标红\n"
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
