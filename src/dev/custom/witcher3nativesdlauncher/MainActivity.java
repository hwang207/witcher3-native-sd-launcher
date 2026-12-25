package dev.custom.witcher3nativesdlauncher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final String TARGET_PKG = "dev.ess.witcher3native";
    private static final String TARGET_ACT = "dev.ess.witcher3native.Witcher3NativeActivity";
    private static final int REQ_PICK_NSP_DIR = 1001;

    private static final String PREFS = "w3sd_prefs";
    private static final String KEY_NSP_DIR = "nsp_dir";
    private static final String KEY_DATA_ROOT = "data_root";
    private static final String KEY_DATA_CUSTOM = "data_custom";
    private static final String KEY_AUTOLAUNCH = "autolaunch";

    private static final int COL_BG = Color.parseColor("#0F1117");
    private static final int COL_CARD = Color.parseColor("#181C26");
    private static final int COL_BORDER = Color.parseColor("#2A3040");
    private static final int COL_GOLD = Color.parseColor("#D4A843");
    private static final int COL_GOLD_DARK = Color.parseColor("#9C7828");
    private static final int COL_TEXT = Color.parseColor("#E8ECF2");
    private static final int COL_MUTED = Color.parseColor("#9AA3B2");
    private static final int COL_OK = Color.parseColor("#4ADE80");
    private static final int COL_WARN = Color.parseColor("#FBBF24");
    private static final int COL_ERR = Color.parseColor("#F87171");
    private static final int COL_BTN_SEC = Color.parseColor("#262C3B");

    private SharedPreferences prefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private TextView tvAutoLaunchBanner;
    private LinearLayout autoLaunchBanner;
    private TextView tvAppStatus;
    private TextView tvPermStatus;
    private Button btnGrantPerm;
    private TextView tvSetupStatus;
    private TextView tvNspPath;
    private EditText etDataRoot;
    private Button btnPickFolder;
    private Button btnEditNspPath;
    private Button btnSetup;
    private Button btnLaunch;
    private CheckBox cbAutoLaunch;
    private TextView tvLog;
    private ScrollView logScroll;

    private boolean isSettingUp = false;
    private boolean suppressDataWatcher = false;
    private boolean autoLaunchScheduled = false;
    private Runnable autoLaunchRunnable;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        buildUi();
        loadPrefs();
        refreshStatus();

        boolean skipAuto = getIntent() != null && getIntent().getBooleanExtra("skip_autolaunch", false);
        if (!skipAuto && cbAutoLaunch.isChecked()) {
            maybeScheduleAutoLaunch();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    @Override
    protected void onDestroy() {
        cancelAutoLaunch();
        executor.shutdownNow();
        super.onDestroy();
    }

    private void buildUi() {
        ScrollView rootScroll = new ScrollView(this);
        rootScroll.setBackgroundColor(COL_BG);
        rootScroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(24));
        rootScroll.addView(root);

        // Header
        TextView title = new TextView(this);
        title.setText(R.string.header_title);
        title.setTextColor(COL_GOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText(R.string.header_subtitle);
        subtitle.setTextColor(COL_MUTED);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        subtitle.setPadding(0, dp(2), 0, dp(14));
        root.addView(subtitle);

        // Auto-launch countdown banner (hidden unless active)
        autoLaunchBanner = makeCard(COL_GOLD_DARK, COL_GOLD);
        autoLaunchBanner.setOrientation(LinearLayout.HORIZONTAL);
        autoLaunchBanner.setGravity(Gravity.CENTER_VERTICAL);
        autoLaunchBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams bannerLp = cardParams();
        root.addView(autoLaunchBanner, bannerLp);

        tvAutoLaunchBanner = new TextView(this);
        tvAutoLaunchBanner.setText(R.string.banner_launching);
        tvAutoLaunchBanner.setTextColor(Color.WHITE);
        tvAutoLaunchBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams bTextLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        autoLaunchBanner.addView(tvAutoLaunchBanner, bTextLp);

        Button btnCancelAuto = makeButton(getString(R.string.btn_cancel_configure), COL_BTN_SEC, COL_TEXT);
        btnCancelAuto.setOnClickListener(v -> {
            cancelAutoLaunch();
            appendLog(getString(R.string.log_autolaunch_cancelled));
        });
        autoLaunchBanner.addView(btnCancelAuto);

        // Status Card
        LinearLayout statusCard = makeCard(COL_CARD, COL_BORDER);
        root.addView(statusCard, cardParams());
        statusCard.addView(makeSectionTitle(getString(R.string.section_status)));

        tvAppStatus = makeStatusLine();
        statusCard.addView(tvAppStatus);

        tvPermStatus = makeStatusLine();
        statusCard.addView(tvPermStatus);

        btnGrantPerm = makeButton(getString(R.string.btn_grant_perm), COL_BTN_SEC, COL_GOLD);
        btnGrantPerm.setOnClickListener(v -> openAllFilesPermissionSettings());
        LinearLayout.LayoutParams permBtnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        permBtnLp.topMargin = dp(8);
        permBtnLp.bottomMargin = dp(6);
        statusCard.addView(btnGrantPerm, permBtnLp);

        tvSetupStatus = makeStatusLine();
        statusCard.addView(tvSetupStatus);

        // Folder Selection Card
        LinearLayout folderCard = makeCard(COL_CARD, COL_BORDER);
        root.addView(folderCard, cardParams());
        folderCard.addView(makeSectionTitle(getString(R.string.section_folders)));

        TextView lblNsp = new TextView(this);
        lblNsp.setText(R.string.label_nsp_folder);
        lblNsp.setTextColor(COL_TEXT);
        lblNsp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        lblNsp.setTypeface(Typeface.DEFAULT_BOLD);
        folderCard.addView(lblNsp);

        tvNspPath = new TextView(this);
        tvNspPath.setTextColor(COL_MUTED);
        tvNspPath.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvNspPath.setTypeface(Typeface.MONOSPACE);
        tvNspPath.setPadding(0, dp(4), 0, dp(8));
        folderCard.addView(tvNspPath);

        LinearLayout pickRow = new LinearLayout(this);
        pickRow.setOrientation(LinearLayout.HORIZONTAL);
        folderCard.addView(pickRow);

        btnPickFolder = makeButton(getString(R.string.btn_pick_folder), COL_GOLD, Color.parseColor("#111318"));
        btnPickFolder.setOnClickListener(v -> openFolderPicker());
        LinearLayout.LayoutParams pickLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pickLp.rightMargin = dp(8);
        pickRow.addView(btnPickFolder, pickLp);

        btnEditNspPath = makeButton(getString(R.string.btn_edit_path), COL_BTN_SEC, COL_TEXT);
        btnEditNspPath.setOnClickListener(v -> showEditNspPathDialog());
        pickRow.addView(btnEditNspPath);

        View divider = new View(this);
        divider.setBackgroundColor(COL_BORDER);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        divLp.topMargin = dp(14);
        divLp.bottomMargin = dp(12);
        folderCard.addView(divider, divLp);

        TextView lblData = new TextView(this);
        lblData.setText(R.string.label_data_folder);
        lblData.setTextColor(COL_TEXT);
        lblData.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        lblData.setTypeface(Typeface.DEFAULT_BOLD);
        folderCard.addView(lblData);

        etDataRoot = new EditText(this);
        etDataRoot.setTextColor(COL_TEXT);
        etDataRoot.setHintTextColor(COL_MUTED);
        etDataRoot.setHint("/storage/XXXX-XXXX/W3Data");
        etDataRoot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        etDataRoot.setTypeface(Typeface.MONOSPACE);
        etDataRoot.setSingleLine(true);
        etDataRoot.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etDataRoot.setBackground(makeRoundedBg(Color.parseColor("#10131B"), COL_BORDER, 8));
        etDataRoot.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        etLp.topMargin = dp(6);
        folderCard.addView(etDataRoot, etLp);

        etDataRoot.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (suppressDataWatcher) return;
                prefs.edit()
                        .putString(KEY_DATA_ROOT, s.toString().trim())
                        .putBoolean(KEY_DATA_CUSTOM, true)
                        .apply();
                refreshStatus();
            }
        });

        TextView dataHint = new TextView(this);
        dataHint.setText(R.string.hint_data_folder);
        dataHint.setTextColor(COL_MUTED);
        dataHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        dataHint.setPadding(0, dp(6), 0, 0);
        folderCard.addView(dataHint);

        // Actions Card
        LinearLayout actCard = makeCard(COL_CARD, COL_BORDER);
        root.addView(actCard, cardParams());
        actCard.addView(makeSectionTitle(getString(R.string.section_actions)));

        btnSetup = makeButton(getString(R.string.btn_setup), COL_BTN_SEC, COL_GOLD);
        btnSetup.setOnClickListener(v -> startSetup());
        LinearLayout.LayoutParams setupLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        setupLp.bottomMargin = dp(10);
        actCard.addView(btnSetup, setupLp);

        btnLaunch = makeButton(getString(R.string.btn_launch), COL_GOLD, Color.parseColor("#111318"));
        btnLaunch.setOnClickListener(v -> launchGame());
        LinearLayout.LayoutParams launchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        launchLp.bottomMargin = dp(10);
        actCard.addView(btnLaunch, launchLp);

        cbAutoLaunch = new CheckBox(this);
        cbAutoLaunch.setText(R.string.cb_autolaunch);
        cbAutoLaunch.setTextColor(COL_TEXT);
        cbAutoLaunch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        cbAutoLaunch.setOnCheckedChangeListener((btn, checked) -> {
            prefs.edit().putBoolean(KEY_AUTOLAUNCH, checked).apply();
            if (!checked) cancelAutoLaunch();
        });
        actCard.addView(cbAutoLaunch);

        // Log Card
        LinearLayout logCard = makeCard(COL_CARD, COL_BORDER);
        root.addView(logCard, cardParams());
        logCard.addView(makeSectionTitle(getString(R.string.section_log)));

        logScroll = new ScrollView(this);
        logScroll.setBackground(makeRoundedBg(Color.parseColor("#0B0D12"), COL_BORDER, 8));
        LinearLayout.LayoutParams lsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(190));
        logCard.addView(logScroll, lsLp);

        tvLog = new TextView(this);
        tvLog.setTextColor(Color.parseColor("#C7D0E0"));
        tvLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setPadding(dp(10), dp(10), dp(10), dp(10));
        tvLog.setTextIsSelectable(true);
        tvLog.setText(R.string.log_initial);
        logScroll.addView(tvLog);

        setContentView(rootScroll);
    }

    private void loadPrefs() {
        String nspDir = prefs.getString(KEY_NSP_DIR, "");
        String dataRoot = prefs.getString(KEY_DATA_ROOT, "");
        boolean autoLaunch = prefs.getBoolean(KEY_AUTOLAUNCH, false);

        tvNspPath.setText(nspDir.isEmpty() ? getString(R.string.nsp_not_selected) : nspDir);
        setDataRootText(dataRoot);
        cbAutoLaunch.setChecked(autoLaunch);
    }

    private void setDataRootText(String text) {
        suppressDataWatcher = true;
        etDataRoot.setText(text);
        etDataRoot.setSelection(text.length());
        suppressDataWatcher = false;
    }

    private void refreshStatus() {
        boolean installed = isTargetAppInstalled();
        if (installed) {
            tvAppStatus.setText(R.string.status_app_installed);
            tvAppStatus.setTextColor(COL_OK);
        } else {
            tvAppStatus.setText(getString(R.string.status_app_not_installed, TARGET_PKG));
            tvAppStatus.setTextColor(COL_ERR);
        }

        boolean hasAllFiles = Environment.isExternalStorageManager();
        if (hasAllFiles) {
            tvPermStatus.setText(R.string.status_perm_granted);
            tvPermStatus.setTextColor(COL_OK);
            btnGrantPerm.setVisibility(View.GONE);
        } else {
            tvPermStatus.setText(R.string.status_perm_required);
            tvPermStatus.setTextColor(COL_WARN);
            btnGrantPerm.setVisibility(View.VISIBLE);
        }

        String dataRoot = etDataRoot.getText().toString().trim();
        if (!dataRoot.isEmpty() && !StoragePathResolver.isValidDataRootPath(dataRoot)) {
            tvSetupStatus.setText(R.string.status_data_invalid);
            tvSetupStatus.setTextColor(COL_ERR);
        } else if (dataRoot.isEmpty()) {
            tvSetupStatus.setText(R.string.status_setup_pick_first);
            tvSetupStatus.setTextColor(COL_MUTED);
        } else {
            PkgSetup.ConfigStatus cs = PkgSetup.inspectExistingConfig(new File(dataRoot));
            tvSetupStatus.setText(formatConfigStatus(cs));
            if (!cs.ready || cs.missingNspCount > 0) {
                tvSetupStatus.setTextColor(COL_WARN);
            } else {
                tvSetupStatus.setTextColor(COL_OK);
            }
        }
    }

    private String formatConfigStatus(PkgSetup.ConfigStatus cs) {
        if (cs.readError != null) {
            return getString(R.string.status_setup_read_error, cs.readError);
        }
        if (!cs.ready) {
            if (cs.summary != null && cs.summary.contains("missing base game")) {
                return getString(R.string.status_setup_missing_base);
            }
            return getString(R.string.status_setup_not_ready);
        }
        StringBuilder details = new StringBuilder();
        details.append(getString(R.string.status_part_base));
        if (cs.hasUpdate) {
            details.append(" + ").append(getString(R.string.status_part_update));
        }
        details.append(", ").append(getString(R.string.status_part_dlc, cs.dlcCount));
        if (cs.hasLosslessDll) {
            details.append(", ").append(getString(R.string.status_part_lossless));
        }
        String id = (cs.programId == null || cs.programId.isEmpty())
                ? getString(R.string.status_part_configured)
                : cs.programId;
        String text = getString(R.string.status_setup_ready, id, details.toString());
        if (cs.missingNspCount > 0) {
            text += " — " + getString(R.string.status_missing_nsp_warn, cs.missingNspCount);
        }
        return text;
    }

    private boolean isTargetAppInstalled() {
        try {
            getPackageManager().getPackageInfo(TARGET_PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void openAllFilesPermissionSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Exception ex) {
                Toast.makeText(this, getString(R.string.toast_cannot_open_settings, ex.getMessage()),
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void openFolderPicker() {
        cancelAutoLaunch();
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, REQ_PICK_NSP_DIR);
        } catch (Exception e) {
            appendLog(getString(R.string.log_err_picker_open, e.getMessage()));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_NSP_DIR && resultCode == RESULT_OK && data != null) {
            Uri treeUri = data.getData();
            if (treeUri == null) return;
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            String resolved = StoragePathResolver.resolveTreeDocId(docId);
            appendLog(getString(R.string.log_picked_docid, docId));
            if (resolved == null) {
                appendLog(getString(R.string.log_resolve_failed));
                return;
            }
            applyNspDir(resolved);
        }
    }

    private void applyNspDir(String path) {
        prefs.edit().putString(KEY_NSP_DIR, path).apply();
        tvNspPath.setText(path);
        appendLog(getString(R.string.log_nsp_set, path));

        boolean customData = prefs.getBoolean(KEY_DATA_CUSTOM, false);
        String currentData = etDataRoot.getText().toString().trim();
        if (!customData || currentData.isEmpty()) {
            String defData = StoragePathResolver.defaultDataRootForNspPath(path);
            setDataRootText(defData);
            prefs.edit().putString(KEY_DATA_ROOT, defData).putBoolean(KEY_DATA_CUSTOM, false).apply();
            appendLog(getString(R.string.log_data_defaulted, defData));
        }
        refreshStatus();
    }

    private void showEditNspPathDialog() {
        cancelAutoLaunch();
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setTypeface(Typeface.MONOSPACE);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        String current = prefs.getString(KEY_NSP_DIR, "");
        input.setText(current);
        input.setHint("/storage/XXXX-XXXX/Games/Witcher3");

        new AlertDialog.Builder(this)
                .setTitle(R.string.dialog_edit_nsp_title)
                .setView(input)
                .setPositiveButton(R.string.btn_save, (d, w) -> {
                    String p = input.getText().toString().trim();
                    if (!p.isEmpty()) {
                        applyNspDir(p);
                    }
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void startSetup() {
        cancelAutoLaunch();
        if (isSettingUp) return;

        if (!Environment.isExternalStorageManager()) {
            appendLog(getString(R.string.log_err_grant_perm));
            openAllFilesPermissionSettings();
            return;
        }
        String nspPath = prefs.getString(KEY_NSP_DIR, "").trim();
        String dataRoot = etDataRoot.getText().toString().trim();
        if (nspPath.isEmpty()) {
            appendLog(getString(R.string.log_err_pick_folder));
            return;
        }
        if (!StoragePathResolver.isValidDataRootPath(dataRoot)) {
            appendLog(getString(R.string.log_err_data_invalid));
            return;
        }

        prefs.edit().putString(KEY_DATA_ROOT, dataRoot).apply();
        setBusy(true);
        appendLog(getString(R.string.log_setup_start));

        executor.execute(() -> {
            try {
                PkgSetup.setup(new File(nspPath), new File(dataRoot), nspPath,
                        msg -> mainHandler.post(() -> appendLog(msg)));
                mainHandler.post(() -> {
                    Toast.makeText(this, R.string.toast_setup_complete, Toast.LENGTH_SHORT).show();
                    setBusy(false);
                    refreshStatus();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    appendLog(getString(R.string.log_setup_err, e.getMessage()));
                    Toast.makeText(this, getString(R.string.toast_setup_failed, e.getMessage()),
                            Toast.LENGTH_LONG).show();
                    setBusy(false);
                    refreshStatus();
                });
            }
        });
    }

    private void setBusy(boolean busy) {
        isSettingUp = busy;
        btnSetup.setEnabled(!busy);
        btnLaunch.setEnabled(!busy);
        btnPickFolder.setEnabled(!busy);
        btnEditNspPath.setEnabled(!busy);
        etDataRoot.setEnabled(!busy);
        btnSetup.setText(busy ? R.string.btn_setting_up : R.string.btn_setup);
    }

    private void launchGame() {
        cancelAutoLaunch();
        if (!isTargetAppInstalled()) {
            appendLog(getString(R.string.log_err_not_installed, TARGET_PKG));
            Toast.makeText(this, R.string.toast_install_first, Toast.LENGTH_LONG).show();
            return;
        }
        String dataRoot = etDataRoot.getText().toString().trim();
        if (!StoragePathResolver.isValidDataRootPath(dataRoot)) {
            appendLog(getString(R.string.log_err_data_invalid));
            return;
        }
        PkgSetup.ConfigStatus cs = PkgSetup.inspectExistingConfig(new File(dataRoot));
        if (!cs.ready) {
            appendLog(getString(R.string.log_err_run_setup_first, formatConfigStatus(cs)));
            Toast.makeText(this, R.string.toast_run_setup_first, Toast.LENGTH_LONG).show();
            return;
        }

        prefs.edit().putString(KEY_DATA_ROOT, dataRoot).apply();
        try {
            Intent intent = new Intent();
            intent.setComponent(new ComponentName(TARGET_PKG, TARGET_ACT));
            intent.putExtra("env", "LARECOMP_DATA_ROOT=" + dataRoot);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            appendLog(getString(R.string.log_launching, dataRoot));
            startActivity(intent);
        } catch (Exception e) {
            appendLog(getString(R.string.log_err_launch_failed, e.getMessage()));
            Toast.makeText(this, getString(R.string.toast_launch_failed, e.getMessage()),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void maybeScheduleAutoLaunch() {
        if (autoLaunchScheduled || !isTargetAppInstalled()) return;
        String dataRoot = etDataRoot.getText().toString().trim();
        if (!StoragePathResolver.isValidDataRootPath(dataRoot)) return;
        PkgSetup.ConfigStatus cs = PkgSetup.inspectExistingConfig(new File(dataRoot));
        if (!cs.ready || cs.missingNspCount > 0) return;

        autoLaunchScheduled = true;
        autoLaunchBanner.setVisibility(View.VISIBLE);
        tvAutoLaunchBanner.setText(R.string.banner_autolaunch_countdown);
        autoLaunchRunnable = () -> {
            autoLaunchScheduled = false;
            autoLaunchBanner.setVisibility(View.GONE);
            launchGame();
        };
        mainHandler.postDelayed(autoLaunchRunnable, 1200);
    }

    private void cancelAutoLaunch() {
        if (autoLaunchRunnable != null) {
            mainHandler.removeCallbacks(autoLaunchRunnable);
            autoLaunchRunnable = null;
        }
        autoLaunchScheduled = false;
        if (autoLaunchBanner != null) {
            autoLaunchBanner.setVisibility(View.GONE);
        }
    }

    private void appendLog(String line) {
        tvLog.append(line + "\n");
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    private LinearLayout makeCard(int bgColor, int strokeColor) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(makeRoundedBg(bgColor, strokeColor, 12));
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        return card;
    }

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        return lp;
    }

    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COL_GOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setLetterSpacing(0.12f);
        tv.setPadding(0, 0, 0, dp(8));
        return tv;
    }

    private TextView makeStatusLine() {
        TextView tv = new TextView(this);
        tv.setTextColor(COL_TEXT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setPadding(0, dp(2), 0, dp(2));
        return tv;
    }

    private Button makeButton(String text, int bgColor, int fgColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(fgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(makeRoundedBg(bgColor, Color.TRANSPARENT, 8));
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        b.setMinimumHeight(dp(44));
        return b;
    }

    private GradientDrawable makeRoundedBg(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != Color.TRANSPARENT) {
            gd.setStroke(dp(1), strokeColor);
        }
        return gd;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}
