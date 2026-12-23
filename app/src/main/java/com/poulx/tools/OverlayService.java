package com.poulx.tools;

import android.app.*;
import android.content.Intent;
import android.graphics.*;
import android.os.IBinder;
import android.view.*;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class OverlayService extends Service {
    static OverlayService instance;
    static final Map<String, Long> DOWN = new ConcurrentHashMap<>(); // tombol -> waktu terakhir dikonfirmasi masih ditekan
    static final boolean[] MOUSE = new boolean[3]; // 0=kiri,1=kanan,2=tengah — diisi sentuhan layar ATAU Shizuku
    static final long[] MOUSE_AT = new long[3]; // kapan tiap tombol mouse terakhir dikonfirmasi masih ditekan
    private static SoundPool soundPool;
    private static int clickSoundId = -1;

    /**
     * Suara untuk tombol/klik FISIK (keyboard & mouse). Ini terpisah dari sistem suara di halaman
     * web (Keyboard Sound), karena overlay ini jalan sebagai layanan Android, bukan di dalam WebView —
     * saat aplikasi di latar belakang (sedang main game), WebView-nya tidak aktif jadi suaranya di
     * sana tidak terdengar. Volume & status Muted dibaca dari preferensi yang disinkronkan JS.
     */
    private static volatile boolean soundReady = false;
    private static void initSound(android.content.Context ctx) {
        if (soundPool != null) return;
        try {
            // USAGE_GAME -> ikut volume MEDIA/GAME, yang hampir pasti dinyalakan orang saat main game.
            // (Sebelumnya USAGE_ASSISTANCE_SONIFICATION ikut volume "suara sistem/sentuhan" yang
            // banyak orang matikan, sehingga klik terasa seperti tidak bersuara sama sekali.)
            soundPool = new SoundPool.Builder().setMaxStreams(4)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .build();
            soundPool.setOnLoadCompleteListener((sp, id, status) -> { if (status == 0) soundReady = true; });
            clickSoundId = soundPool.load(ctx, R.raw.click, 1);
        } catch (Throwable t) { soundPool = null; clickSoundId = -1; }
    }

    // PENTING: tidak boleh pernah melempar exception ke pemanggilnya. press()/mouse() dipanggil dari
    // thread pembaca Shizuku dan dari layanan Aksesibilitas — kalau ini gagal tanpa ditangkap, seluruh
    // jalur pembacaan tombol/mouse fisik ikut berhenti, bukan cuma suaranya yang tidak keluar.
    private static void playClick() {
        try {
            if (soundPool == null || clickSoundId == -1 || !soundReady) return;
            android.content.SharedPreferences sp = instance == null ? null
                    : instance.getSharedPreferences("poulx_audio", MODE_PRIVATE);
            boolean muted = sp != null && sp.getBoolean("muted", false);
            if (muted) return;
            float vol = sp != null ? sp.getFloat("volume", 0.8f) : 0.8f;
            soundPool.play(clickSoundId, vol, vol, 1, 0, 1f);
        } catch (Throwable ignored) { }
    }
    private static final String[][] ROWS = {{"ESC","1","2","3","4","5"},{"TAB","Q","W","E","R","T"},
            {"CAPS","A","S","D","F","G"},{"SHIFT","Z","X","C","V","B"},{"CTRL","ALT","SPACE"}};
    private WindowManager wm;
    private Board board;
    private WindowManager.LayoutParams lp;
    private int lastSize = 34, lastX = 2, lastY = 94, lastOp = 90;
    private boolean lastLock = false;
    private boolean wantVisible = false; // true kalau overlay SEHARUSNYA sedang tampil

    /**
     * @param refreshOnly true saat ini hanya KONFIRMASI "masih ditekan" (dari REPEAT), bukan tombol
     *                    yang baru ditekan — tidak membunyikan suara lagi, hanya memperpanjang waktu
     *                    supaya watchdog tidak keliru menganggapnya macet padahal masih ditahan.
     */
    static void press(String key, boolean down, boolean refreshOnly) {
        try {
            Log.d("PoulX", "press(" + key + "," + down + (refreshOnly ? ",refresh" : "") + ")");
            if (down) {
                boolean wasDown = DOWN.containsKey(key);
                DOWN.put(key, android.os.SystemClock.elapsedRealtime());
                if (!wasDown && !refreshOnly) playClick(); // bunyi hanya saat tombol BARU ditekan
            } else {
                DOWN.remove(key);
            }
            if (instance != null && instance.board != null) instance.board.invalidate();
        } catch (Throwable t) { Log.e("PoulX", "press error", t); }
    }

    static void press(String key, boolean down) { press(key, down, false); }

    static void mouse(int idx, boolean down) {
        try {
            Log.d("PoulX", "mouse(" + idx + "," + down + ")");
            if (idx < 0 || idx >= MOUSE.length) return;
            MOUSE[idx] = down;
            if (down) MOUSE_AT[idx] = android.os.SystemClock.elapsedRealtime();
            // Sengaja TANPA suara untuk mouse — hanya keyboard yang berbunyi, sesuai permintaan.
            if (instance != null && instance.board != null) instance.board.invalidate();
        } catch (Throwable t) { Log.e("PoulX", "mouse error", t); }
    }

    /**
     * Jaring pengaman: kadang sinyal "tombol dilepas" dari sistem tidak sampai (perangkat berbeda-beda
     * perilakunya), sehingga tombol terlihat menyala terus padahal sudah tidak ditekan. Tombol yang
     * sungguh masih ditahan terus mengirim sinyal "masih ditekan" (REPEAT utk keyboard) sehingga
     * waktunya selalu segar dan TIDAK ikut dimatikan di sini; yang benar-benar macet akan dibersihkan.
     */
    private static final long STUCK_KEY_MS = 1200, STUCK_MOUSE_MS = 4000;
    static void watchdogTick() {
        try {
            long now = android.os.SystemClock.elapsedRealtime();
            for (Map.Entry<String, Long> e : DOWN.entrySet())
                if (now - e.getValue() > STUCK_KEY_MS) { Log.d("PoulX", "watchdog: lepas paksa tombol macet " + e.getKey()); press(e.getKey(), false); }
            for (int i = 0; i < MOUSE.length; i++)
                if (MOUSE[i] && now - MOUSE_AT[i] > STUCK_MOUSE_MS) { Log.d("PoulX", "watchdog: lepas paksa mouse macet idx=" + i); mouse(i, false); }
        } catch (Throwable t) { Log.e("PoulX", "watchdogTick error", t); }
    }

    @Override public IBinder onBind(Intent i) { return null; }

    private final Handler watchdog = new Handler(Looper.getMainLooper());
    private int tickCount = 0;
    private final Runnable watchdogRun = new Runnable() {
        @Override public void run() {
            // Apa pun yang terjadi di dalam, jadwal berikutnya WAJIB tetap jalan — supaya satu error
            // kecil tidak pernah menghentikan watchdog selamanya ATAU membuat seluruh aplikasi crash.
            try {
                tickCount++;
                if (tickCount % 5 == 0) // sekali tiap ~2 detik, biar lognya tidak kebanjiran
                    Log.d("PoulX", "watchdog tick #" + tickCount + " DOWN=" + DOWN + " MOUSE=" + java.util.Arrays.toString(MOUSE)
                            + " board=" + (board != null ? (board.isAttachedToWindow() ? "terpasang" : "LEPAS") : "null"));
                watchdogTick();
                selfHeal();
            } catch (Throwable t) { Log.e("PoulX", "watchdogRun error", t); }
            watchdog.postDelayed(this, 400);
        }
    };

    /**
     * Sebagian HP (mis. fitur "Game Turbo"/"Game Space" di Xiaomi, "Game Booster" di merek lain)
     * sengaja menyembunyikan jendela overlay saat mendeteksi sedang main game. Kalau itu terjadi
     * padahal overlay SEHARUSNYA masih tampil, coba munculkan lagi di sini — dicek tiap 0.4 detik.
     */
    private void selfHeal() {
        if (!wantVisible || lp == null) return;
        try {
            if (board == null || !board.isAttachedToWindow()) {
                Log.d("PoulX", "selfHeal: overlay hilang/terlepas, memasang ulang");
                if (board != null) { try { wm.removeView(board); } catch (Throwable ignored) { } }
                board = new Board();
                wm.addView(board, lp);
            }
        } catch (Throwable t) { Log.e("PoulX", "selfHeal error", t); }
    }

    @Override public void onCreate() {
        super.onCreate();
        Log.d("PoulX", "OverlayService.onCreate() — instance baru dibuat");
        instance = this;
        initSound(this);
        watchdog.postDelayed(watchdogRun, 400);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("ov", "Overlay", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "ov")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("PoulXTools overlay aktif").build());
    }

    /**
     * PENTING: layanan ini TIDAK PERNAH dihentikan lagi dari sisi aplikasi begitu permission tersedia.
     * Mematikan "Overlay On/Off" di aplikasi hanya menyembunyikan GAMBAR overlay-nya saja ("visible"
     * dari Intent) — mesin suara, deteksi tombol/mouse fisik, dan watchdog tetap berjalan terus.
     */
    @Override public int onStartCommand(Intent in, int flags, int id) {
        if (in == null) return START_STICKY;
        boolean visible = in.getBooleanExtra("visible", false);
        wantVisible = visible;
        if (!visible) {
            if (board != null) { try { wm.removeView(board); } catch (Exception ignored) { } board = null; }
            return START_STICKY;
        }
        // Ambil posisi SEBELUM diubah, supaya animasi tahu titik awalnya (kalau langsung ditimpa, animasi tidak kelihatan bergerak)
        boolean hadBoard = board != null;
        int oldW = lp != null ? lp.width : 0, oldH = lp != null ? lp.height : 0;
        int oldX = lp != null ? lp.x : 0, oldY = lp != null ? lp.y : 0;
        lastSize = in.getIntExtra("size", 34); lastX = in.getIntExtra("x", 2); lastY = in.getIntExtra("y", 94);
        lastOp = in.getIntExtra("op", 90); lastLock = in.getBooleanExtra("lock", false);
        int size = lastSize, x = lastX, y = lastY, op = lastOp;
        boolean lock = lastLock;
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        int w = Math.round(611 * size / 100f * m.density), h = w * 294 / 611;
        // Saat HP masih tegak, anggap layar game landscape
        int sw = Math.max(m.widthPixels, m.heightPixels), sh = Math.min(m.widthPixels, m.heightPixels);
        int f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (lock) f |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        lp = new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, f, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = (sw - w) * x / 100;
        lp.y = (sh - h) * y / 100;
        // Android 12+: overlay tembus sentuh harus maksimal 80% agar game tetap menerima sentuhan
        lp.alpha = Math.min(op / 100f, lock ? 0.8f : 1f);
        if (!hadBoard) {
            board = new Board();
            wm.addView(board, lp);
        } else {
            animateTo(oldW, oldH, oldX, oldY, w, h, lp.x, lp.y); // ukuran/posisi berubah (slider digeser): animasikan, jangan loncat
        }
        return START_STICKY;
    }

    /** Membesarkan/mengecilkan atau memindahkan overlay secara halus, bukan langsung melompat. */
    private android.animation.ValueAnimator resizeAnim;
    private void animateTo(int fw, int fh, int fx, int fy, int tw, int th, int tx, int ty) {
        if (resizeAnim != null) resizeAnim.cancel();
        if (fw == 0 && fh == 0) { lp.width = tw; lp.height = th; lp.x = tx; lp.y = ty;
            try { wm.updateViewLayout(board, lp); } catch (Exception ignored) { } return; }
        resizeAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        resizeAnim.setDuration(220);
        resizeAnim.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
        resizeAnim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            lp.width = Math.round(fw + (tw - fw) * t);
            lp.height = Math.round(fh + (th - fh) * t);
            lp.x = Math.round(fx + (tx - fx) * t);
            lp.y = Math.round(fy + (ty - fy) * t);
            try { wm.updateViewLayout(board, lp); } catch (Exception ignored) { }
        });
        resizeAnim.start();
    }

    /** Resolusi atau orientasi HP berubah: susun ulang ukuran & posisi overlay mengikuti layar yang baru. */
    @Override public void onConfigurationChanged(android.content.res.Configuration cfg) {
        super.onConfigurationChanged(cfg);
        if (board == null) return;
        board.postDelayed(this::relayout, 150); // tunggu sebentar sampai layar baru stabil
    }

    private void relayout() {
        if (board == null || wm == null) return;
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        int w = Math.round(611 * lastSize / 100f * m.density), h = w * 294 / 611;
        int sw = Math.max(m.widthPixels, m.heightPixels), sh = Math.min(m.widthPixels, m.heightPixels);
        int tx = (sw - w) * lastX / 100, ty = (sh - h) * lastY / 100;
        animateTo(lp.width, lp.height, lp.x, lp.y, w, h, tx, ty); // resolusi/orientasi berubah: ikut pindah secara halus
    }

    @Override public void onDestroy() {
        Log.d("PoulX", "OverlayService.onDestroy() — layanan DIHENTIKAN");
        watchdog.removeCallbacks(watchdogRun);
        if (board != null) wm.removeView(board);
        board = null;
        instance = null;
        DOWN.clear(); MOUSE[0] = MOUSE[1] = MOUSE[2] = false;
        if (soundPool != null) { soundPool.release(); soundPool = null; }
        super.onDestroy();
    }

    class Board extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final java.util.List<float[]> keyBoxes = new java.util.ArrayList<>(); // x,y,w,h per tombol (koordinat 611x294)
        private final java.util.List<String> keyNames = new java.util.ArrayList<>();
        private String touchedKey;
        private int touchedSide = -1; // 0=kiri,1=kanan sisi mouse yang sedang disentuh, -1 = tidak ada
        Board() {
            super(OverlayService.this);
            setOnTouchListener(this::onTap);
        }

        /** Sentuhan di tombol/mouse: menyalakan hijau. Sentuhan di area kosong: menggeser overlay (saat tidak dikunci). */
        private float[] dragFrom;
        private boolean onTap(View v, MotionEvent e) {
            final float kx = 611f / getWidth(), ky = 294f / getHeight();
            final float lx = e.getX() * kx, ly = e.getY() * ky; // ke koordinat logis 611x294
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    String hit = hitKey(lx, ly);
                    if (hit != null) { touchedKey = hit; press(hit, true); return true; }
                    if (lx >= 463 && lx <= 591 && ly >= 37 && ly <= 257) {
                        touchedSide = lx < 527 ? 0 : 1;
                        mouse(touchedSide, true);
                        return true;
                    }
                    if (!lastLock) dragFrom = new float[]{e.getRawX(), e.getRawY(), lp.x, lp.y};
                    return true;
                }
                case MotionEvent.ACTION_MOVE:
                    if (dragFrom != null) {
                        lp.x = (int) (dragFrom[2] + (e.getRawX() - dragFrom[0]));
                        lp.y = (int) (dragFrom[3] + (e.getRawY() - dragFrom[1]));
                        try { wm.updateViewLayout(this, lp); } catch (Exception ex) { }
                    }
                    return true;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    if (touchedKey != null) { press(touchedKey, false); touchedKey = null; }
                    if (touchedSide != -1) { mouse(touchedSide, false); touchedSide = -1; }
                    dragFrom = null; invalidate();
                    return true;
            }
            return false;
        }

        private String hitKey(float x, float y) {
            for (int i = 0; i < keyBoxes.size(); i++) {
                float[] b = keyBoxes.get(i);
                if (x >= b[0] && x <= b[0] + b[2] && y >= b[1] && y <= b[1] + b[3]) return keyNames.get(i);
            }
            return null;
        }

        private void box(Canvas c, float x, float y, float w, float h, float r, boolean on) {
            RectF b = new RectF(x, y, x + w, y + h);
            p.setStyle(Paint.Style.FILL); p.setColor(on ? 0xFF22C55E : 0xE6151A1B); c.drawRoundRect(b, r, r, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.5f); p.setColor(on ? 0xFF86EFAC : 0xFFD5DBDD); c.drawRoundRect(b, r, r, p);
        }

        @Override protected void onDraw(Canvas c) {
            c.scale(getWidth() / 611f, getHeight() / 294f);
            keyBoxes.clear(); keyNames.clear();
            float y = 10;
            for (String[] row : ROWS) {
                float x = 10;
                for (String k : row) {
                    float w = k.equals("TAB") ? 76 : k.equals("CAPS") ? 90 : k.equals("SHIFT") ? 118
                            : k.equals("CTRL") ? 62 : k.equals("ALT") ? 68 : k.equals("SPACE") ? 262 : 50;
                    keyBoxes.add(new float[]{x, y, w, 50}); keyNames.add(k); // disentuh atau keyboard fisik, dua-duanya menyalakan tombol ini
                    box(c, x, y, w, 50, 10, DOWN.containsKey(k));
                    p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); p.setTextAlign(Paint.Align.CENTER);
                    p.setTextSize(15); p.setFakeBoldText(true);
                    c.drawText(k, x + w / 2, y + 31, p);
                    x += w + 6;
                }
                y += 56;
            }
            box(c, 463, 37, 128, 220, 62, false);
            if (MOUSE[0]) halfGlow(c, 463, 37, 64, 73, true);
            if (MOUSE[1]) halfGlow(c, 527, 37, 64, 73, false);
            p.setStyle(Paint.Style.STROKE); p.setColor(0xFFD5DBDD);
            c.drawLine(463, 110, 591, 110, p); c.drawLine(527, 37, 527, 110, p);
            c.drawRoundRect(new RectF(520, 56, 534, 88), 7, 7, p);
            p.setStyle(Paint.Style.FILL); p.setColor(0xFFB9C0C2); c.drawCircle(527, 185, 11, p);
            if (MOUSE[2]) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3); p.setColor(0xFF22C55E); c.drawCircle(527, 185, 16, p); }

        }

        /** Separuh atas mouse (kiri/kanan) menyala hijau saat disentuh, meniru gambar mouse di dalam aplikasi. */
        private void halfGlow(Canvas c, float x, float y, float w, float h, boolean left) {
            RectF b = new RectF(x, y, x + w, y + h);
            Path clip = new Path(); clip.addRoundRect(new RectF(463, 37, 591, 257), 62, 62, Path.Direction.CW);
            c.save(); c.clipPath(clip);
            p.setStyle(Paint.Style.FILL); p.setColor(0xFF22C55E);
            c.drawRect(b, p);
            c.restore();
        }
    }
}
