package com.keepdata.app;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** WebDAV 备份设置。默认关闭，打开并填好地址后才会真正上传。 */
public class SettingsActivity extends AppCompatActivity {

    private MaterialSwitch switchEnable;
    private MaterialSwitch switchInsecure;
    private MaterialSwitch switchDelete;
    private TextInputLayout layoutUrl;
    private TextInputLayout layoutUser;
    private TextInputLayout layoutPass;
    private TextInputEditText etUrl;
    private TextInputEditText etUser;
    private TextInputEditText etPass;
    private MaterialSwitch switchAutoQueue;
    private MaterialButton btnTest;
    private MaterialButton btnBattery;
    private TextView tvBattery;
    private TextView tvStatus;
    private TextInputEditText etGithubToken;
    private TextInputEditText etGithubProxy;
    private MaterialButton btnMigrateUp;
    private MaterialButton btnMigrateDown;
    private TextView tvMigrate;

    private final ExecutorService io = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        Ui.tintToolbarIcons(toolbar);

        switchEnable = findViewById(R.id.switch_enable);
        switchInsecure = findViewById(R.id.switch_insecure);
        switchDelete = findViewById(R.id.switch_delete_local);
        layoutUrl = findViewById(R.id.layout_url);
        layoutUser = findViewById(R.id.layout_user);
        layoutPass = findViewById(R.id.layout_pass);
        etUrl = findViewById(R.id.et_url);
        etUser = findViewById(R.id.et_user);
        etPass = findViewById(R.id.et_pass);
        btnTest = findViewById(R.id.btn_test);
        btnBattery = findViewById(R.id.btn_battery);
        tvBattery = findViewById(R.id.tv_battery);
        tvStatus = findViewById(R.id.tv_status);
        switchAutoQueue = findViewById(R.id.switch_auto_queue);
        etGithubToken = findViewById(R.id.et_github_token);
        etGithubToken.setText(GithubFinder.token(this));
        etGithubToken.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                GithubFinder.prefs(SettingsActivity.this).edit()
                        .putString("token", s == null ? "" : s.toString().trim()).apply();
            }
        });
        etGithubProxy = findViewById(R.id.et_github_proxy);
        etGithubProxy.setText(GithubFinder.proxy(this));
        etGithubProxy.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                GithubFinder.prefs(SettingsActivity.this).edit()
                        .putString("proxy", s == null ? "" : s.toString().trim()).apply();
            }
        });
        btnMigrateUp = findViewById(R.id.btn_migrate_up);
        btnMigrateDown = findViewById(R.id.btn_migrate_down);
        tvMigrate = findViewById(R.id.tv_migrate);

        SharedPreferences prefs = WebDavConfig.prefs(this);
        switchEnable.setChecked(prefs.getBoolean("enabled", false));
        switchInsecure.setChecked(prefs.getBoolean("insecure", false));
        switchDelete.setChecked(prefs.getBoolean("delete_local", true));
        etUrl.setText(prefs.getString("url", ""));
        etUser.setText(prefs.getString("user", ""));
        etPass.setText(prefs.getString("pass", ""));

        switchEnable.setOnCheckedChangeListener((button, checked) -> {
            WebDavConfig.prefs(this).edit().putBoolean("enabled", checked).apply();
            updateEnabledState();
        });
        switchInsecure.setOnCheckedChangeListener((button, checked) ->
                WebDavConfig.prefs(this).edit().putBoolean("insecure", checked).apply());
        switchDelete.setOnCheckedChangeListener((button, checked) ->
                WebDavConfig.prefs(this).edit().putBoolean("delete_local", checked).apply());

        watch(etUrl);
        watch(etUser);
        watch(etPass);

        switchAutoQueue.setChecked(WebDavConfig.autoQueue(this));
        switchAutoQueue.setOnCheckedChangeListener((button, checked) ->
                WebDavConfig.prefs(this).edit().putBoolean("auto_queue", checked).apply());

        btnBattery.setOnClickListener(v -> requestBackgroundPermission());
        btnTest.setOnClickListener(v -> testConnection());
        btnMigrateUp.setOnClickListener(v -> migrate(true));
        btnMigrateDown.setOnClickListener(v -> migrate(false));
        updateEnabledState();
        updateBatteryState();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateBatteryState();
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private void updateBatteryState() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean allowed = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        tvBattery.setText(allowed
                ? "已允许后台活动，上传队列可以继续跑"
                : "未允许：息屏后系统可能冻结上传队列");
    }

    private void requestBackgroundPermission() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
            Ui.snack(btnBattery, "已经在后台白名单里了");
            return;
        }
        try {
            startActivity(new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
            return;
        } catch (Throwable ignored) {
        }
        try {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (Throwable t) {
            Ui.snack(btnBattery, "打不开系统设置，请手动允许后台活动");
        }
    }

    private void watch(TextInputEditText field) {
        field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                save();
            }
        });
    }

    private void save() {
        WebDavConfig.prefs(this).edit()
                .putString("url", text(etUrl))
                .putString("user", text(etUser))
                .putString("pass", text(etPass))
                .apply();
    }

    private static String text(TextInputEditText field) {
        CharSequence value = field.getText();
        return value == null ? "" : value.toString().trim();
    }

    private void updateEnabledState() {
        boolean enabled = switchEnable.isChecked();
        layoutUrl.setEnabled(enabled);
        layoutUser.setEnabled(enabled);
        layoutPass.setEnabled(enabled);
        switchInsecure.setEnabled(enabled);
        switchDelete.setEnabled(enabled);
        btnTest.setEnabled(enabled);
        tvStatus.setText(enabled ? "填好地址后点「测试连接」验证" : "未启用，卸载时不会上传");
    }

    /** 换手机：把记录 + 设置塞进云端一个 JSON，或者反过来拉回来 */
    private void migrate(boolean upload) {
        if (!WebDavConfig.isConfigured(this)) {
            tvMigrate.setText("先在上面启用 WebDAV 并填好地址");
            return;
        }
        if (!upload) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("从云端恢复？")
                    .setMessage("会把云端的记录合并进来（同包名的跳过），"
                            + "并用云端的设置覆盖这一页，包括账号密码。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("恢复", (dialog, which) -> runMigrate(false))
                    .show();
            return;
        }
        runMigrate(true);
    }

    private void runMigrate(final boolean upload) {
        save();
        btnMigrateUp.setEnabled(false);
        btnMigrateDown.setEnabled(false);
        tvMigrate.setText(upload ? "正在上传…" : "正在下载…");
        io.execute(() -> {
            String message;
            try {
                if (upload) {
                    Migrate.Result result = Migrate.exportTo(this, WebDavConfig.client(this));
                    message = "已上传 " + result.records + " 条记录和设置";
                } else {
                    Migrate.Result result = Migrate.importFrom(this);
                    message = "云端 " + result.records + " 条记录，新增 " + result.added
                            + " 条；设置已覆盖";
                }
            } catch (Throwable t) {
                message = "失败：" + Ui.error(t);
            }
            final String text = message;
            runOnUiThread(() -> {
                if (isFinishing()) {
                    return;
                }
                btnMigrateUp.setEnabled(true);
                btnMigrateDown.setEnabled(true);
                tvMigrate.setText(text);
                if (!upload) {
                    reloadFields();
                }
            });
        });
    }

    /** 恢复设置后把这一页刷新一遍，不然看着像没生效 */
    private void reloadFields() {
        SharedPreferences prefs = WebDavConfig.prefs(this);
        switchEnable.setChecked(prefs.getBoolean("enabled", false));
        switchInsecure.setChecked(prefs.getBoolean("insecure", false));
        switchDelete.setChecked(prefs.getBoolean("delete_local", true));
        etUrl.setText(prefs.getString("url", ""));
        etUser.setText(prefs.getString("user", ""));
        etPass.setText(prefs.getString("pass", ""));
        switchAutoQueue.setChecked(WebDavConfig.autoQueue(this));
        updateEnabledState();
    }

    private void testConnection() {
        save();
        final WebDavClient client = WebDavConfig.build(
                this, text(etUrl), text(etUser), text(etPass), switchInsecure.isChecked());
        if (client == null) {
            tvStatus.setText("先把服务器地址填上");
            return;
        }
        btnTest.setEnabled(false);
        tvStatus.setText("正在连接…");
        io.execute(() -> {
            String message;
            try {
                client.test();
                message = "连接成功，可以上传了";
            } catch (Throwable t) {
                String detail = t.getMessage() == null ? t.toString() : t.getMessage();
                message = "失败：" + detail;
            }
            final String result = message;
            runOnUiThread(() -> {
                if (isFinishing()) {
                    return;
                }
                btnTest.setEnabled(true);
                tvStatus.setText(result);
            });
        });
    }
}
