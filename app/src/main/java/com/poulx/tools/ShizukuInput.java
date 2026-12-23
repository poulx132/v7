package com.poulx.tools;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import rikka.shizuku.Shizuku;

/**
 * Membaca keyboard & mouse FISIK langsung dari kernel Android (lewat "getevent"),
 * memakai izin shell (ADB) yang diberikan Shizuku. Ini hanya MEMBACA/mengintip,
 * bukan mencegat: event aslinya tetap diteruskan utuh ke game, sehingga mouse dan
 * keyboard tetap berfungsi normal untuk bermain, overlay hanya ikut menyala.
 *
 * Catatan: tanpa Shizuku, fitur ini tidak aktif (overlay tetap bisa dipakai lewat
 * sentuhan layar, dan keyboard fisik tetap menyala lewat Aksesibilitas seperti biasa).
 */
public class ShizukuInput {
    private static final int REQ_CODE = 7310;
    private static volatile boolean running = false;
    private static volatile boolean wantRunning = false; // true selama pengguna masih menghendaki fitur ini aktif
    private static Process proc;
    private static Thread thread;
    private static final Handler retryHandler = new Handler(Looper.getMainLooper());
    private static int retryCount = 0;

    private static final Pattern LINE = Pattern.compile("(KEY_[A-Z0-9]+|BTN_[A-Z]+)\\s+(DOWN|UP|REPEAT)\\s*$");
    private static final Map<String, String> KEY_MAP = new HashMap<>();
    // Hanya kode tombol mouse SUNGGUHAN. "BTN_TOUCH" (sentuhan layar), "BTN_TOOL_FINGER", dll
    // SENGAJA tidak dimasukkan, karena itu bukan klik mouse — menyentuh layar bukan mengklik mouse.
    private static final java.util.Set<String> LEFT = new java.util.HashSet<>(java.util.Arrays.asList("BTN_LEFT", "BTN_MOUSE"));
    private static final java.util.Set<String> RIGHT = new java.util.HashSet<>(java.util.Arrays.asList("BTN_RIGHT"));
    private static final java.util.Set<String> MIDDLE = new java.util.HashSet<>(java.util.Arrays.asList("BTN_MIDDLE"));
    static {
        for (char c = 'A'; c <= 'Z'; c++) KEY_MAP.put("KEY_" + c, String.valueOf(c));
        for (int n = 1; n <= 5; n++) KEY_MAP.put("KEY_" + n, String.valueOf(n));
        KEY_MAP.put("KEY_ESC", "ESC"); KEY_MAP.put("KEY_TAB", "TAB"); KEY_MAP.put("KEY_CAPSLOCK", "CAPS");
        KEY_MAP.put("KEY_LEFTSHIFT", "SHIFT"); KEY_MAP.put("KEY_RIGHTSHIFT", "SHIFT");
        KEY_MAP.put("KEY_LEFTCTRL", "CTRL"); KEY_MAP.put("KEY_RIGHTCTRL", "CTRL");
        KEY_MAP.put("KEY_LEFTALT", "ALT"); KEY_MAP.put("KEY_RIGHTALT", "ALT");
        KEY_MAP.put("KEY_SPACE", "SPACE");
    }

    public static boolean isInstalled() { return Shizuku.pingBinder(); }

    public static boolean hasPermission() {
        try { return Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED; }
        catch (Throwable t) { return false; }
    }

    /** Dipanggil sekali saat MainActivity dibuat, supaya tahu hasil izin saat pengguna menekan "Izinkan". */
    public static void listen(Shizuku.OnRequestPermissionResultListener onResult) {
        try { Shizuku.addRequestPermissionResultListener(onResult); } catch (Throwable ignored) { }
    }

    public static void unlisten(Shizuku.OnRequestPermissionResultListener onResult) {
        try { Shizuku.removeRequestPermissionResultListener(onResult); } catch (Throwable ignored) { }
    }

    public static void requestPermission() {
        try { if (Shizuku.pingBinder() && !Shizuku.isPreV11()) Shizuku.requestPermission(REQ_CODE); }
        catch (Throwable ignored) { }
    }

    /** Mulai membaca keyboard & mouse fisik (idempotent: aman dipanggil berkali-kali). */
    public static synchronized void start() {
        Log.d("PoulX", "ShizukuInput.start() dipanggil, hasPermission=" + hasPermission() + " running=" + running);
        wantRunning = true;
        retryCount = 0;
        if (running || !hasPermission()) return;
        running = true;
        thread = new Thread(ShizukuInput::loop, "poulx-input-reader");
        thread.setDaemon(true);
        thread.start();
    }

    public static synchronized void stop() {
        wantRunning = false;
        running = false;
        retryHandler.removeCallbacksAndMessages(null);
        try { if (proc != null) proc.destroy(); } catch (Throwable ignored) { }
        proc = null;
    }

    /**
     * Pembaca event kadang berhenti sendiri tanpa diminta — getevent/proses bisa ditutup sistem
     * saat layar mati, Shizuku sempat putus sebentar, dsb. Kalau itu terjadi padahal pengguna masih
     * menghendaki fitur ini (wantRunning), coba sambung ulang otomatis, bukan diam selamanya.
     */
    private static synchronized void scheduleRetry() {
        if (!wantRunning || running) return;
        retryCount++;
        long delay = Math.min(1000L * retryCount, 8000L); // 1s, 2s, 3s ... maksimal 8 detik
        Log.d("PoulX", "ShizukuInput: jadwalkan sambung ulang #" + retryCount + " dalam " + delay + "ms");
        retryHandler.postDelayed(() -> {
            if (wantRunning && !running && hasPermission()) {
                running = true;
                thread = new Thread(ShizukuInput::loop, "poulx-input-reader");
                thread.setDaemon(true);
                thread.start();
            }
        }, delay);
    }

    /**
     * Shizuku 13.x menyembunyikan Shizuku.newProcess(...) (dijadikan private) karena pembuatnya
     * berencana menghapusnya di versi depan, digantikan UserService yang jauh lebih rumit untuk
     * kebutuhan sederhana seperti ini. Banyak aplikasi Shizuku lain memakai cara yang sama di bawah
     * ini untuk tetap bisa menjalankan satu baris perintah shell. Kalau Shizuku versi depan benar-benar
     * menghapus method ini, baris ini akan gagal dengan aman (tertangkap try/catch), bukan merusak.
     */
    private static Process spawn(String[] cmd) throws Exception {
        java.lang.reflect.Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
        m.setAccessible(true);
        Object[] args = new Object[]{cmd, null, null};
        return (Process) m.invoke(null, args);
    }

    private static void loop() {
        try {
            // "-l" membuat getevent menulis nama tombol dalam teks (KEY_W, BTN_LEFT, dst), bukan kode angka mentah.
            proc = spawn(new String[]{"sh", "-c", "getevent -l"});
            BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream()));
            String line;
            while (running && (line = r.readLine()) != null) {
                // Saring cepat dulu SEBELUM regex: saat main game via sentuhan, ribuan baris gerakan
                // jari (EV_ABS) mengalir tiap detik dan tidak pernah relevan — memeriksa semuanya
                // dengan regex penuh membebani CPU terus-menerus dan bisa membuat HP/aplikasi terasa
                // macet. Baris tombol/klik SELALU mengandung "KEY_" atau "BTN_", jadi ini aman.
                if (!line.contains("KEY_") && !line.contains("BTN_")) continue;
                Matcher m = LINE.matcher(line.trim());
                if (!m.find()) continue;
                String code = m.group(1), state = m.group(2);
                switch (state) {
                    case "DOWN":
                        if (LEFT.contains(code)) OverlayService.mouse(0, true);
                        else if (RIGHT.contains(code)) OverlayService.mouse(1, true);
                        else if (MIDDLE.contains(code)) OverlayService.mouse(2, true);
                        else { String k = KEY_MAP.get(code); if (k != null) OverlayService.press(k, true, false); }
                        break;
                    case "UP":
                        if (LEFT.contains(code)) OverlayService.mouse(0, false);
                        else if (RIGHT.contains(code)) OverlayService.mouse(1, false);
                        else if (MIDDLE.contains(code)) OverlayService.mouse(2, false);
                        else { String k = KEY_MAP.get(code); if (k != null) OverlayService.press(k, false); }
                        break;
                    case "REPEAT":
                        // Tombol SUNGGUH masih ditahan (mis. W untuk jalan terus di game): perpanjang
                        // waktunya saja, tanpa bunyi lagi, supaya tidak ikut dianggap macet oleh watchdog.
                        // Mouse tidak mengirim REPEAT (bukan mekanisme keyboard), jadi tidak perlu ditangani.
                        String k = KEY_MAP.get(code);
                        if (k != null) OverlayService.press(k, true, true);
                        break;
                }
            }
            retryCount = 0; // sempat berhasil jalan dengan normal, reset hitungan percobaan ulang
        } catch (Throwable t) {
            // Shizuku berhenti, HP tidak mengizinkan membaca /dev/input, atau proses dimatikan sistem.
            Log.e("PoulX", "ShizukuInput.loop berhenti karena error", t);
        } finally {
            Log.d("PoulX", "ShizukuInput.loop SELESAI (berhenti membaca), wantRunning=" + wantRunning);
            running = false;
            scheduleRetry();
        }
    }
}
