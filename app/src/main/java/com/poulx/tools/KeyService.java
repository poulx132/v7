package com.poulx.tools;

import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Hanya untuk menyalakan tombol overlay. Tombol tidak disimpan dan tetap diteruskan ke game. */
public class KeyService extends AccessibilityService {
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    @Override protected boolean onKeyEvent(KeyEvent e) {
        String k = name(e.getKeyCode());
        if (k != null) OverlayService.press(k, e.getAction() == KeyEvent.ACTION_DOWN);
        return false;
    }

    private static String name(int c) {
        if (c >= KeyEvent.KEYCODE_A && c <= KeyEvent.KEYCODE_Z) return String.valueOf((char) ('A' + c - KeyEvent.KEYCODE_A));
        if (c >= KeyEvent.KEYCODE_1 && c <= KeyEvent.KEYCODE_5) return String.valueOf(c - KeyEvent.KEYCODE_0);
        switch (c) {
            case KeyEvent.KEYCODE_ESCAPE: return "ESC";
            case KeyEvent.KEYCODE_TAB: return "TAB";
            case KeyEvent.KEYCODE_CAPS_LOCK: return "CAPS";
            case KeyEvent.KEYCODE_SHIFT_LEFT: case KeyEvent.KEYCODE_SHIFT_RIGHT: return "SHIFT";
            case KeyEvent.KEYCODE_CTRL_LEFT: case KeyEvent.KEYCODE_CTRL_RIGHT: return "CTRL";
            case KeyEvent.KEYCODE_ALT_LEFT: case KeyEvent.KEYCODE_ALT_RIGHT: return "ALT";
            case KeyEvent.KEYCODE_SPACE: return "SPACE";
            default: return null;
        }
    }
}
