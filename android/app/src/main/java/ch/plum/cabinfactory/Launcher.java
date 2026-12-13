package ch.plum.cabinfactory;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.Locale;

/** Start screen: locates or imports The Cabin Factory PC data (internal, SD card, SAF folder/ZIP) and launches the game. */
public class Launcher extends Activity {
    private static final int PICK_FOLDER = 1, PICK_PACK = 2, PICK_DRIVER = 3, PICK_EXPORT_LOG = 4;
    private static final String PLUM_GITHUB_URL = "https://github.com/zwaetschge";
    static final String PREFS = "cabinfactory";
    static final String PREF_FULL_RES = "full_res";
    static final String PREF_GYRO_MODE = "gyro_mode";
    static final String PREF_GYRO_SENS = "gyro_sens";
    private static final int[] GYRO_SENS_CHOICES = { 50, 100, 150, 200 };

    private TextView status;
    private ProgressBar bar;
    private Button play, importBtn, packBtn;
    private Button gyroBtn, gyroSensBtn;
    private Button clearJitBtn, driverBtn, downloadDdBtn, importDrvBtn, removeDrvBtn, copyLogBtn, exportLogBtn;
    private CustomDriverManager customDrivers;
    private android.os.ParcelFileDescriptor packFd;
    private GameImporter importer;
    private boolean driverBusy = false;
    private final Handler ui = new Handler(Looper.getMainLooper());

    /** Default internal app-specific game directory. */
    static File importDir(Activity a) { return new File(a.getExternalFilesDir(null), "game"); }
    /** Plum Hub / OBB companion directory. */
    static File obbDir(Activity a) { return a.getObbDir(); }

    /**
     * Locates an installed The Cabin Factory folder across primary external files,
     * removable SD cards (getExternalFilesDirs), and OBB directories.
     */
    static File gameDir(Activity a) {
        File[] extDirs = a.getExternalFilesDirs(null);
        if (extDirs != null) {
            for (File root : extDirs) {
                if (root == null) continue;
                File g = new File(root, "game");
                if (GameImporter.installed(g)) return g;
            }
        }
        File[] obbs = a.getObbDirs();
        if (obbs != null) {
            for (File obb : obbs) {
                if (obb != null && GameImporter.installed(obb)) return obb;
            }
        }
        return importDir(a);
    }

    /** Picks the external files volume with the most free space (supports microSD). */
    static File bestImportDir(Activity a) {
        File best = importDir(a);
        long bestFree = GameImporter.freeBytes(best);
        File[] extDirs = a.getExternalFilesDirs(null);
        if (extDirs != null) {
            for (File root : extDirs) {
                if (root == null) continue;
                File cand = new File(root, "game");
                try {
                    long free = GameImporter.freeBytes(cand);
                    if (free > bestFree + (1L << 30)) {
                        best = cand;
                        bestFree = free;
                    }
                } catch (Exception ignored) { }
            }
        }
        return best;
    }

    static File userDir(Activity a) { return new File(a.getExternalFilesDir(null), "user"); }
    static File jitCacheDir(Activity a) { return new File(userDir(a), "jit_cache"); }

    private int dp(int v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }
    private SharedPreferences prefs() { return getSharedPreferences(PREFS, MODE_PRIVATE); }

    private boolean hasGyroscope() {
        SensorManager sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        return sm != null && sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null;
    }

    private static long dirSize(File f) {
        if (f == null || !f.exists()) return 0L;
        if (f.isFile()) return f.length();
        File[] list = f.listFiles();
        if (list == null) return 0L;
        long s = 0L;
        for (File c : list) s += dirSize(c);
        return s;
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] list = f.listFiles();
        if (list != null) for (File c : list) deleteRecursive(c);
        f.delete();
    }

    private String gyroLabel(String mode) {
        if ("aim".equals(mode)) return getString(R.string.gyro_aim);
        if ("always".equals(mode)) return getString(R.string.gyro_always);
        return getString(R.string.gyro_off);
    }

    private void updateGyroControls() {
        SharedPreferences sp = prefs();
        String gyro = sp.getString(PREF_GYRO_MODE, "off");
        int gyroSens = sp.getInt(PREF_GYRO_SENS, 100);
        if (gyroBtn != null) gyroBtn.setText(getString(R.string.btn_gyro, gyroLabel(gyro)));
        if (gyroSensBtn != null) {
            gyroSensBtn.setText(getString(R.string.btn_gyro_sens, gyroSens));
            gyroSensBtn.setEnabled(!"off".equals(gyro));
        }
    }

    private void updateJitCacheButton() {
        if (clearJitBtn == null) return;
        long bytes = dirSize(jitCacheDir(this));
        String sz = bytes <= 0L
                ? getString(R.string.status_jit_cache_empty)
                : String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        clearJitBtn.setText(getString(R.string.btn_clear_jit_cache, sz));
        clearJitBtn.setEnabled(bytes > 0L);
    }

    private void updateDriverControls() {
        if (driverBtn == null || customDrivers == null) return;
        String mode = customDrivers.getMode();
        String modeLabel;
        if ("system".equals(mode)) {
            modeLabel = getString(R.string.drv_mode_system);
        } else if ("turnip".equals(mode)) {
            modeLabel = customDrivers.hasDdTurnip()
                    ? getString(R.string.drv_mode_turnip, customDrivers.getDdVersion())
                    : getString(R.string.drv_mode_turnip_none);
        } else if ("custom".equals(mode)) {
            modeLabel = customDrivers.hasInstalled()
                    ? getString(R.string.drv_mode_custom, customDrivers.getName())
                    : getString(R.string.drv_mode_custom_none);
        } else {
            modeLabel = customDrivers.hasDdTurnip()
                    ? getString(R.string.drv_mode_auto_dd, customDrivers.getDdVersion())
                    : getString(R.string.drv_mode_auto);
        }
        driverBtn.setText(getString(R.string.btn_vulkan_driver, modeLabel));
        driverBtn.setEnabled(!driverBusy);

        if (downloadDdBtn != null) {
            if (customDrivers.hasDdTurnip()) {
                downloadDdBtn.setText(getString(R.string.btn_update_turnip, customDrivers.getDdVersion()));
            } else {
                downloadDdBtn.setText(R.string.btn_download_turnip);
            }
            downloadDdBtn.setEnabled(!driverBusy);
        }
        if (importDrvBtn != null) importDrvBtn.setEnabled(!driverBusy);
        if (removeDrvBtn != null) {
            boolean has = customDrivers.hasInstalled();
            removeDrvBtn.setVisibility(has ? View.VISIBLE : View.GONE);
            if (has) removeDrvBtn.setText(getString(R.string.btn_remove_driver, customDrivers.getName()));
            removeDrvBtn.setEnabled(!driverBusy);
        }
    }

    private void cycleDriverMode() {
        String[] modes = { "auto", "turnip", "system", "custom" };
        String cur = customDrivers.getMode();
        int idx = 0;
        for (int i = 0; i < modes.length; i++) if (modes[i].equals(cur)) idx = i;
        customDrivers.setMode(modes[(idx + 1) % modes.length]);
        updateDriverControls();
    }

    private void downloadDroidDeckTurnip() {
        if (driverBusy) return;
        driverBusy = true;
        updateDriverControls();
        bar.setVisibility(View.VISIBLE);
        bar.setProgress(0);
        status.setText(R.string.drv_downloading);
        new Thread(() -> {
            CustomDriverManager.Result r = customDrivers.downloadLatestDroidDeckTurnip((msg, pct) -> ui.post(() -> {
                status.setText(msg);
                bar.setProgress(Math.max(0, Math.min(1000, pct * 10)));
            }));
            ui.post(() -> {
                driverBusy = false;
                bar.setVisibility(View.GONE);
                updateDriverControls();
                status.setText(r.message);
            });
        }, "dd-turnip-dl").start();
    }

    private void pickCustomDriver() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(i, PICK_DRIVER);
        } catch (Exception e) {
            status.setText(getString(R.string.drv_err_read, String.valueOf(e.getMessage())));
        }
    }

    private String buildDiagnosticHeader() {
        String abi = android.os.Build.SUPPORTED_ABIS.length > 0 ? android.os.Build.SUPPORTED_ABIS[0] : "?";
        String ddInfo = customDrivers.hasDdTurnip()
                ? (customDrivers.getDdName() + " [" + customDrivers.getDdDescription() + "]")
                : "not installed";
        String customInfo = customDrivers.hasInstalled()
                ? (customDrivers.getName() + " (" + customDrivers.getPath() + ")")
                : "none";
        String lastNative = readSmallFile(new File(userDir(this), "vk_driver_last.txt"), "(not started yet)").trim();
        SharedPreferences sp = prefs();
        boolean fullRes = sp.getBoolean(PREF_FULL_RES, false);
        String gyro = sp.getString(PREF_GYRO_MODE, "off");
        int gyroSens = sp.getInt(PREF_GYRO_SENS, 100);
        return "=== CabinFactory Diagnostics ===\n"
                + "App: " + BuildConfig.VERSION_NAME + " (versionCode=" + BuildConfig.VERSION_CODE
                + ", mode=" + (BuildConfig.LAZY_JIT ? "Lazy JIT" : "AOT + Lazy JIT") + ")\n"
                + "Device: " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                + " (Android " + android.os.Build.VERSION.RELEASE + ", SDK " + android.os.Build.VERSION.SDK_INT + ", ABI " + abi + ")\n"
                + "Resolution: " + (fullRes ? "Full native" : ("max " + CabinActivity.RENDER_MAX + "px"))
                + " | Gyro: " + gyro + "(" + gyroSens + "%)\n"
                + "Vulkan Driver Config: " + customDrivers.getMode() + " | DD-Turnip: " + ddInfo + " | Custom: " + customInfo + "\n"
                + "Vulkan Driver Last Active: " + lastNative + "\n"
                + "Game Dir: " + gameDir(this).getAbsolutePath() + "\n"
                + "================================\n";
    }

    private void copyDiagnosticLog() {
        String header = buildDiagnosticHeader();
        String body = LogExporter.readFilteredTail(new File(userDir(this), "runtime.log"), 100);
        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("CabinFactory log", header + body));
        }
        status.setText(R.string.status_log_copied);
    }

    private void exportDiagnosticLog() {
        Intent i = LogExporter.createExportIntent("cabinfactory");
        try {
            startActivityForResult(i, PICK_EXPORT_LOG);
        } catch (Exception e) {
            status.setText(getString(R.string.status_log_export_failed, String.valueOf(e.getMessage())));
        }
    }

    private static String readSmallFile(File f, String fallback) {
        if (!f.isFile()) return fallback;
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(f.length(), 2048L)];
            int n = in.read(buf);
            return n > 0 ? new String(buf, 0, n, java.nio.charset.StandardCharsets.UTF_8) : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    private boolean checkBootFallbackNotice() {
        File fb = new File(userDir(this), ".vk_boot_fallback");
        if (!fb.isFile()) return false;
        String skipped = readSmallFile(fb, "Vulkan driver").trim();
        fb.delete();
        status.setText(getString(R.string.drv_boot_fallback, skipped.isEmpty() ? "Vulkan driver" : skipped));
        return true;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!isTaskRoot() && Intent.ACTION_MAIN.equals(getIntent().getAction())
                && getIntent().hasCategory(Intent.CATEGORY_LAUNCHER)) {
            finish();
            return;
        }
        importDir(this).mkdirs();
        userDir(this).mkdirs();
        customDrivers = new CustomDriverManager(this, prefs());

        int bgColor = Color.rgb(18, 24, 20);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        final int padH = dp(24), padV = dp(16);
        col.setPadding(padH, padV, padH, padV);
        col.setBackgroundColor(bgColor);

        /* Top hero: on wide/landscape displays place title + status + Play/Import on the left
         * and the trimmed transparent Plum Productions logo (>= 185 dp tall so the embedded
         * https://github.com/zwaetschge URL is clearly legible) on the right; stack on portrait. */
        boolean wide = getResources().getConfiguration().screenWidthDp >= 560;
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(0, 0, 0, dp(6));

        LinearLayout heroLeft = new LinearLayout(this);
        heroLeft.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextColor(Color.rgb(232, 184, 109));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        heroLeft.addView(title);

        TextView sub = new TextView(this);
        sub.setText(getString(BuildConfig.LAZY_JIT ? R.string.subtitle_lazy : R.string.subtitle_aot, BuildConfig.VERSION_NAME));
        sub.setTextColor(Color.rgb(168, 184, 172));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        heroLeft.addView(sub);

        status = new TextView(this);
        status.setTextColor(Color.rgb(232, 238, 232));
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        status.setPadding(0, dp(6), 0, dp(6));
        heroLeft.addView(status);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setVisibility(View.GONE);
        heroLeft.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(12)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBaselineAligned(false);
        row.setPadding(0, dp(4), 0, 0);
        play = new Button(this);
        play.setText(R.string.btn_play);
        play.setOnClickListener(v -> startGame());
        importBtn = new Button(this);
        importBtn.setText(R.string.btn_import_folder);
        importBtn.setOnClickListener(v -> pickFolder());
        packBtn = new Button(this);
        packBtn.setText(R.string.btn_import_pack);
        packBtn.setOnClickListener(v -> pickPack());
        row.addView(play, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.9f));
        row.addView(importBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f));
        row.addView(packBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.2f));
        heroLeft.addView(row);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.plum_productions_logo);
        logo.setAdjustViewBounds(true);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setContentDescription(getString(R.string.plum_logo_desc));
        logo.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(PLUM_GITHUB_URL)));
            } catch (Exception ignored) { }
        });

        if (wide) {
            hero.addView(heroLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(186));
            llp.leftMargin = dp(16);
            hero.addView(logo, llp);
        } else {
            hero.addView(heroLeft, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(180));
            llp.gravity = Gravity.CENTER_HORIZONTAL;
            llp.topMargin = dp(10);
            hero.addView(logo, llp);
        }
        col.addView(hero);

        CheckBox fullRes = new CheckBox(this);
        fullRes.setText(getString(R.string.cb_full_res, CabinActivity.RENDER_MAX));
        fullRes.setTextColor(Color.rgb(232, 238, 232));
        fullRes.setPadding(dp(4), dp(8), 0, 0);
        fullRes.setChecked(prefs().getBoolean(PREF_FULL_RES, false));
        fullRes.setOnCheckedChangeListener((v, on) ->
                prefs().edit().putBoolean(PREF_FULL_RES, on).apply());
        col.addView(fullRes);

        if (hasGyroscope()) {
            LinearLayout gyroRow = new LinearLayout(this);
            gyroRow.setOrientation(LinearLayout.HORIZONTAL);
            gyroRow.setBaselineAligned(false);
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glp.topMargin = dp(6);
            gyroBtn = new Button(this);
            gyroBtn.setOnClickListener(v -> {
                String cur = prefs().getString(PREF_GYRO_MODE, "off");
                String next = "off".equals(cur) ? "aim" : ("aim".equals(cur) ? "always" : "off");
                prefs().edit().putString(PREF_GYRO_MODE, next).apply();
                updateGyroControls();
            });
            gyroSensBtn = new Button(this);
            gyroSensBtn.setOnClickListener(v -> {
                int cur = prefs().getInt(PREF_GYRO_SENS, 100);
                int idx = 1;
                for (int i = 0; i < GYRO_SENS_CHOICES.length; i++) if (GYRO_SENS_CHOICES[i] == cur) idx = i;
                prefs().edit().putInt(PREF_GYRO_SENS, GYRO_SENS_CHOICES[(idx + 1) % GYRO_SENS_CHOICES.length]).apply();
                updateGyroControls();
            });
            gyroRow.addView(gyroBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.2f));
            gyroRow.addView(gyroSensBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f));
            col.addView(gyroRow, glp);
            updateGyroControls();
        }

        LinearLayout drvRow = new LinearLayout(this);
        drvRow.setOrientation(LinearLayout.HORIZONTAL);
        drvRow.setBaselineAligned(false);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(6);
        driverBtn = new Button(this);
        driverBtn.setOnClickListener(v -> cycleDriverMode());
        downloadDdBtn = new Button(this);
        downloadDdBtn.setOnClickListener(v -> downloadDroidDeckTurnip());
        importDrvBtn = new Button(this);
        importDrvBtn.setText(R.string.btn_import_driver);
        importDrvBtn.setOnClickListener(v -> pickCustomDriver());
        removeDrvBtn = new Button(this);
        removeDrvBtn.setOnClickListener(v -> {
            customDrivers.removeCustom();
            updateDriverControls();
            status.setText(R.string.drv_removed);
        });
        drvRow.addView(driverBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.25f));
        drvRow.addView(downloadDdBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.15f));
        drvRow.addView(importDrvBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f));
        drvRow.addView(removeDrvBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.85f));
        col.addView(drvRow, dlp);
        updateDriverControls();

        LinearLayout utilRow = new LinearLayout(this);
        utilRow.setOrientation(LinearLayout.HORIZONTAL);
        utilRow.setBaselineAligned(false);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ulp.topMargin = dp(6);
        if (BuildConfig.LAZY_JIT) {
            clearJitBtn = new Button(this);
            clearJitBtn.setOnClickListener(v -> {
                deleteRecursive(jitCacheDir(this));
                updateJitCacheButton();
                status.setText(R.string.status_jit_cache_cleared);
            });
            utilRow.addView(clearJitBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.1f));
            updateJitCacheButton();
        }
        copyLogBtn = new Button(this);
        copyLogBtn.setText(R.string.btn_copy_log);
        copyLogBtn.setOnClickListener(v -> copyDiagnosticLog());
        utilRow.addView(copyLogBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f));
        exportLogBtn = new Button(this);
        exportLogBtn.setText(R.string.btn_export_log);
        exportLogBtn.setOnClickListener(v -> exportDiagnosticLog());
        utilRow.addView(exportLogBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f));
        col.addView(utilRow, ulp);

        TextView help = new TextView(this);
        help.setTextColor(Color.rgb(156, 172, 160));
        help.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        help.setPadding(0, dp(14), 0, 0);
        help.setText(getString(R.string.help_text,
                importDir(this).getAbsolutePath(),
                obbDir(this) != null ? obbDir(this).getAbsolutePath() : "Android/obb/ch.plum.cabinfactory",
                userDir(this).getAbsolutePath()));
        col.addView(help);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(bgColor);
        sv.addView(col);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            sv.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets sys = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                col.setPadding(padH + sys.left, padV + sys.top, padH + sys.right, padV + sys.bottom);
                return insets;
            });
        }
        setContentView(sv);
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        updateJitCacheButton();
        updateDriverControls();
        updateGyroControls();
        boolean showedFallback = checkBootFallbackNotice();
        if (play != null && importer == null && !showedFallback) refresh();
    }

    private void refresh() {
        File gdir = gameDir(this);
        boolean ok = GameImporter.installed(gdir);
        File pack = ok ? null : GameImporter.findPack(obbDir(this), GameImporter.HUB_FALLBACK);
        if (pack != null && importer == null) { unpack(pack, pack::delete); return; }
        play.setEnabled(ok);
        if (ok) {
            String src;
            if (gdir.equals(importDir(this))) {
                src = getString(R.string.status_source_imported);
            } else if (obbDir(this) != null && gdir.equals(obbDir(this))) {
                src = getString(R.string.status_source_hub);
            } else {
                src = getString(R.string.status_source_sdcard);
            }
            status.setText(getString(R.string.status_data_found, src));
        } else {
            status.setText(R.string.status_no_data);
        }
    }

    private void unpack(File pack, Runnable afterwards) {
        play.setEnabled(false);
        importBtn.setEnabled(false);
        packBtn.setEnabled(false);
        bar.setVisibility(View.VISIBLE);
        File target = bestImportDir(this);
        importer = new GameImporter(this, target, (file, done, total, bps) -> ui.post(() -> {
            bar.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
            String rate = bps > 0 ? String.format(Locale.ROOT, " (%.0f MB/s)", bps / 1e6) : "";
            status.setText(getString(R.string.progress_extracting, file, done / 1e9, total / 1e9, rate));
        }));
        final GameImporter imp = importer;
        final android.os.ParcelFileDescriptor pfd = packFd;
        new Thread(() -> {
            GameImporter.Result r;
            if (pfd != null) {
                try (java.io.FileInputStream fis = new java.io.FileInputStream(pfd.getFileDescriptor())) {
                    r = imp.extractPack(fis.getChannel(), afterwards);
                } catch (Exception e) {
                    r = new GameImporter.Result(false, getString(R.string.imp_extract_failed, String.valueOf(e.getMessage())));
                }
            } else {
                r = imp.extractPack(pack, afterwards);
            }
            final GameImporter.Result res = r;
            ui.post(() -> {
                importer = null;
                if (packFd != null) { try { packFd.close(); } catch (Exception ignored) { } packFd = null; }
                bar.setVisibility(View.GONE);
                importBtn.setEnabled(true);
                packBtn.setEnabled(true);
                boolean ok = GameImporter.installed(gameDir(this));
                play.setEnabled(ok);
                status.setText(ok ? getString(R.string.status_ready_to_play, res.message) : res.message);
            });
        }, "unpack").start();
    }

    private void startGame() {
        startActivity(new Intent(this, CabinActivity.class));
    }

    private void pickPack() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "application/zip", "application/x-zip-compressed", "application/octet-stream" });
        startActivityForResult(i, PICK_PACK);
    }

    private void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        startActivityForResult(i, PICK_FOLDER);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == PICK_EXPORT_LOG) {
            if (res != RESULT_OK || data == null || data.getData() == null) return;
            final Uri dst = data.getData();
            final String hdr = buildDiagnosticHeader();
            final File udir = userDir(this);
            status.setText(R.string.status_log_exporting);
            new Thread(() -> {
                try {
                    String content = LogExporter.buildFullExport(hdr, udir, "runtime.log");
                    long n = LogExporter.writeToUri(getContentResolver(), dst, content);
                    ui.post(() -> status.setText(getString(R.string.status_log_exported, Math.max(1L, (n + 1023L) / 1024L))));
                } catch (Exception e) {
                    ui.post(() -> status.setText(getString(R.string.status_log_export_failed, String.valueOf(e.getMessage()))));
                }
            }, "log-export").start();
            return;
        }
        if (req == PICK_DRIVER) {
            if (res != RESULT_OK || data == null || data.getData() == null) return;
            final Uri drvUri = data.getData();
            status.setText(R.string.drv_importing);
            new Thread(() -> {
                CustomDriverManager.Result r = customDrivers.importUri(drvUri);
                ui.post(() -> {
                    updateDriverControls();
                    status.setText(r.message);
                });
            }, "drv-import").start();
            return;
        }
        if (req == PICK_PACK && res == RESULT_OK && data != null && data.getData() != null) {
            Uri doc = data.getData();
            try {
                packFd = getContentResolver().openFileDescriptor(doc, "r");
                if (packFd == null) { status.setText(R.string.status_pack_unreadable); return; }
                unpack(null, () -> {
                    try { android.provider.DocumentsContract.deleteDocument(getContentResolver(), doc); } catch (Exception ignored) { }
                });
            } catch (Exception e) {
                status.setText(getString(R.string.status_pack_unreadable_err, String.valueOf(e.getMessage())));
            }
            return;
        }
        if (req != PICK_FOLDER || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        play.setEnabled(false);
        importBtn.setEnabled(false);
        packBtn.setEnabled(false);
        bar.setVisibility(View.VISIBLE);
        importer = new GameImporter(this, bestImportDir(this), (file, done, total, bps) -> ui.post(() -> {
            bar.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
            String rate = bps > 0 ? String.format(Locale.ROOT, " (%.0f MB/s)", bps / 1e6) : "";
            status.setText(getString(R.string.progress_copying, file, done / 1e9, total / 1e9, rate));
        }));
        new Thread(() -> {
            GameImporter.Result r = importer.importTree(tree);
            ui.post(() -> {
                importer = null;
                bar.setVisibility(View.GONE);
                importBtn.setEnabled(true);
                packBtn.setEnabled(true);
                refresh();
                if (!r.ok || !GameImporter.installed(gameDir(this))) status.setText(r.message);
                else status.setText(getString(R.string.status_ready_to_play, r.message));
            });
        }, "import").start();
    }
}
