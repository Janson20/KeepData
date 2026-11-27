package com.keepdata.app;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.drawable.DrawableCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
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

    private final ExecutorService io = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        Drawable nav = toolbar.getNavigationIcon();
        if (nav != null) {
            nav = nav.mutate();
            DrawableCompat.setTint(nav,
                    MaterialColors.getColor(toolbar, com.google.android.material.R.attr.colorOnSurface));
            toolbar.setNavigationIcon(nav);
        }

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
