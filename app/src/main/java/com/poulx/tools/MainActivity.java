package com.poulx.tools;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.webkit.*;
import android.widget.Toast;
import rikka.shizuku.Shizuku;
import android.util.Log;

public class MainActivity extends Activity {
    private ValueCallback<Uri[]> picker;
    private WebView view;
    private boolean ovOn = false, ovLock = false;
    private final Shizuku.OnRequestPermissionResultListener shizukuListener = (requestCode, grantResult) -> {
        boolean granted = grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (granted) { ShizukuInput.start(); ensureEngineAlive(); }
        runOnUiThread(() -> view.evaluateJavascript("window.onShizukuResult&&window.onShizukuResult(" + granted + ")", null));
    };
    private int ovSize = 34, ovX = 2, ovY = 94, ovOp = 90;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        WebView web = new WebView(this);
        view = web;
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (picker != null) picker.onReceiveValue(null);
                picker = cb;
                try { startActivityForResult(p.createIntent(), 1); }
                catch (Exception e) { picker = null; return false; }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "PoulXNative");
        // Layar penuh sungguhan: sembunyikan bilah status & navigasi, isi area poni/notch
        getWindow().setDecorFitsSystemWindows(false);
        android.view.WindowManager.LayoutParams wp = getWindow().getAttributes();
        wp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        getWindow().setAttributes(wp);
        // Tanpa ini keyboard layar menutupi isi saat mengetik
        web.setOnApplyWindowInsetsListener((v, ins) -> {
            android.graphics.Insets ime = ins.getInsets(android.view.WindowInsets.Type.ime());
            v.setPadding(0, 0, 0, ime.bottom);
            return ins;
        });
        setContentView(web);
        hideBars();
        ShizukuInput.listen(shizukuListener);
        if (ShizukuInput.hasPermission()) ShizukuInput.start();
        ensureEngineAlive();
        web.loadUrl("file:///android_asset/index.html");
    }

    private void hideBars() {
        android.view.WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.hide(android.view.WindowInsets.Type.systemBars());
        c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) { hideBars(); ensureEngineAlive(); } // kembali ke aplikasi: pastikan mesinnya tetap jalan
    }

    // PENTING: layanan (mesin suara + deteksi tombol/mouse fisik) TIDAK PERNAH dimatikan lagi dari sini
    // begitu izin tersedia — supaya suara keyboard & nyala tombol tetap aktif walau kamu sedang di
    // dalam game/aplikasi lain (termasuk aplikasi seperti Nebula), bukan cuma saat PoulXTools dibuka.
    // "ovOn" (tombol On/Off di menu) HANYA menentukan apakah GAMBAR overlay-nya ditampilkan atau
    // disembunyikan; mesin di baliknya tetap jalan terus selama izin (Aksesibilitas/Shizuku) ada.
    private void applyOverlay() {
        boolean canShow = ovOn && Settings.canDrawOverlays(this);
        Log.d("PoulX", "applyOverlay: ovOn=" + ovOn + " canShow=" + canShow);
        Intent i = new Intent(this, OverlayService.class);
        i.putExtra("size", ovSize).putExtra("x", ovX).putExtra("y", ovY).putExtra("op", ovOp)
                .putExtra("lock", ovLock).putExtra("visible", canShow);
        startForegroundService(i);
    }

    /** Dipanggil saat aplikasi dibuka/kembali aktif: begitu minimal satu izin terpasang, nyalakan
     *  mesinnya walau pengguna belum pernah menekan tombol On/Off sama sekali. */
    private void ensureEngineAlive() {
        if (accessibilityOnInternal() || ShizukuInput.hasPermission()) applyOverlay();
    }

    private boolean accessibilityOnInternal() {
        String list = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return list != null && list.contains(getPackageName() + "/" + getPackageName() + ".KeyService");
    }

    @Override protected void onDestroy() {
        ShizukuInput.unlisten(shizukuListener);
        super.onDestroy();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 1 && picker != null) {
            picker.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            picker = null;
        }
    }

    private void open(Intent i) {
        runOnUiThread(() -> {
            try { startActivity(i); }
            catch (Exception e) { Toast.makeText(this, "Tidak bisa dibuka di HP ini", Toast.LENGTH_SHORT).show(); }
        });
    }

    private void js(String json) {
        runOnUiThread(() -> view.evaluateJavascript("window.onOpt(" + json + ")", null));
    }

    private long freeMb() {
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(mi);
        return mi.availMem / 1048576;
    }

    private long delete(java.io.File f) {
        long n = 0;
        if (f == null || !f.exists()) return 0;
        java.io.File[] kids = f.listFiles();
        if (kids != null) for (java.io.File k : kids) n += delete(k);
        n += f.length();
        f.delete();
        return n;
    }

    class Bridge {
        @JavascriptInterface public String optInfo() {
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(mi);
            android.os.StatFs st = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
            Intent b = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int lvl = b == null ? -1 : b.getIntExtra("level", -1) * 100 / Math.max(1, b.getIntExtra("scale", 100));
            double temp = b == null ? -1 : b.getIntExtra("temperature", -10) / 10.0;
            return "{\"ramTotal\":" + mi.totalMem / 1048576 + ",\"ramFree\":" + mi.availMem / 1048576
                    + ",\"stoTotal\":" + st.getTotalBytes() / 1048576 + ",\"stoFree\":" + st.getAvailableBytes() / 1048576
                    + ",\"bat\":" + lvl + ",\"temp\":" + temp + "}";
        }
        @JavascriptInterface public void boost() {
            new Thread(() -> {
                long before = freeMb();
                int count = 0;
                android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
                for (android.content.pm.ApplicationInfo ai : getPackageManager().getInstalledApplications(0)) {
                    if ((ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                    if (ai.packageName.equals(getPackageName())) continue;
                    am.killBackgroundProcesses(ai.packageName);
                    count++;
                }
                try { Thread.sleep(1200); } catch (InterruptedException e) { }
                js("{\"type\":\"boost\",\"count\":" + count + ",\"freed\":" + (freeMb() - before) + "}");
            }).start();
        }
        @JavascriptInterface public void clearCache() {
            new Thread(() -> {
                long n = delete(getCacheDir()) + delete(getCodeCacheDir());
                js("{\"type\":\"cache\",\"mb\":" + Math.round(n / 104857.6) / 10.0 + "}");
            }).start();
        }
        @JavascriptInterface public void openSettings(String which) {
            open(new Intent(which.equals("battery") ? Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
                    : Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        }
        @JavascriptInterface public void rootOptimize(boolean enable) {
            new Thread(() -> {
                String scale = enable ? "0.5" : "1.0";
                String cmd = (enable ? "pm trim-caches 999999999999; " : "")
                        + "settings put global window_animation_scale " + scale
                        + "; settings put global transition_animation_scale " + scale
                        + "; settings put global animator_duration_scale " + scale;
                boolean ok;
                try { ok = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start().waitFor() == 0; }
                catch (Exception e) { ok = false; }
                js("{\"type\":\"root\",\"ok\":" + ok + "}");
            }).start();
        }
        @JavascriptInterface public boolean canOverlay() { return Settings.canDrawOverlays(MainActivity.this); }
        @JavascriptInterface public void overlay(boolean on, int size, int x, int y, int op, boolean lock) {
            runOnUiThread(() -> {
                ovOn = on; ovSize = size; ovX = x; ovY = y; ovOp = op; ovLock = lock;
                if (on && !Settings.canDrawOverlays(MainActivity.this)) {
                    Toast.makeText(MainActivity.this, "Izinkan PoulXTools, lalu nyalakan overlay lagi", Toast.LENGTH_LONG).show();
                    open(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                }
                applyOverlay(); // mesin suara/deteksi tetap dijalankan walau izin gambar overlay belum ada
            });
        }
        @JavascriptInterface public String overlayPosition() {
            return getSharedPreferences("ov", MODE_PRIVATE).getString("pos", "");
        }
        @JavascriptInterface public void keyboardAccess() { open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
        @JavascriptInterface public boolean accessibilityOn() { return accessibilityOnInternal(); }
        @JavascriptInterface public String overlayStatus() {
            return "{\"overlayPermission\":" + Settings.canDrawOverlays(MainActivity.this)
                    + ",\"accessibility\":" + accessibilityOn()
                    + ",\"shizukuInstalled\":" + ShizukuInput.isInstalled()
                    + ",\"shizukuReady\":" + ShizukuInput.hasPermission()
                    + ",\"serviceRunning\":" + (OverlayService.instance != null) + "}";
        }
        @JavascriptInterface public String screenInfo() {
            android.util.DisplayMetrics d = new android.util.DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(d);
            return "{\"w\":" + d.widthPixels + ",\"h\":" + d.heightPixels + ",\"dpi\":" + d.densityDpi
                    + ",\"base\":" + android.util.DisplayMetrics.DENSITY_DEVICE_STABLE
                    + ",\"ppi\":" + Math.round((d.xdpi + d.ydpi) / 2) + "}";
        }
        @JavascriptInterface public void checkRoot() {
            new Thread(() -> {
                boolean ok;
                try { ok = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start().waitFor() == 0; }
                catch (Exception e) { ok = false; }
                final boolean result = ok;
                runOnUiThread(() -> view.evaluateJavascript("window.onRootResult(" + result + ")", null));
            }).start();
        }
        @JavascriptInterface public void setSaturation(double value) {
            double v = Math.max(0.0, Math.min(2.0, value));
            new Thread(() -> {
                boolean ok;
                try {
                    ok = new ProcessBuilder("su", "-c", "service call SurfaceFlinger 1022 f " + v)
                            .redirectErrorStream(true).start().waitFor() == 0;
                } catch (Exception e) { ok = false; }
                if (!ok) runOnUiThread(() -> Toast.makeText(MainActivity.this, "Gagal mengubah warna layar", Toast.LENGTH_SHORT).show());
            }).start();
        }
        @JavascriptInterface public void setAudioPrefs(float volume, boolean muted) {
            getSharedPreferences("poulx_audio", MODE_PRIVATE).edit()
                    .putFloat("volume", Math.max(0f, Math.min(1f, volume))).putBoolean("muted", muted).apply();
        }
        @JavascriptInterface public void openUrl(String url) {
            open(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        }
        @JavascriptInterface public void openApp(String pkg) {
            if (!pkg.equals("com.dts.freefireth") && !pkg.equals("com.dts.freefiremax")) return;
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + pkg));
            open(i);
        }
        @JavascriptInterface public void requestShizuku() {
            if (!ShizukuInput.isInstalled()) {
                // Shizuku belum terpasang/berjalan: arahkan ke aplikasinya (atau unduh kalau belum ada)
                Intent i = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                if (i == null) i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"));
                open(i);
                return;
            }
            if (ShizukuInput.hasPermission()) { ShizukuInput.start(); return; }
            runOnUiThread(ShizukuInput::requestPermission); // munculkan dialog izin Shizuku resmi
        }
        @JavascriptInterface public boolean shizukuReady() { return ShizukuInput.hasPermission(); }
        @JavascriptInterface public boolean shizukuInstalled() { return ShizukuInput.isInstalled(); }
        @JavascriptInterface public void openWirelessDebugging() {
            open(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        }
    }
}
