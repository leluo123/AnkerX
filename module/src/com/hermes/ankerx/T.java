package com.hermes.ankerx;

import android.util.Log;

import de.robv.android.xposed.XposedBridge;

/** 日志双写：logcat(tag=AnkerX) + LSPosed 日志（SystemUI 的 logcat 有时被厂商过滤） */
public final class T {
    public static void i(String tag, String msg) {
        Log.i(tag, msg);
        try { XposedBridge.log("AnkerX: " + msg); } catch (Throwable ignored) { }
    }
    public static void w(String tag, String msg) {
        Log.w(tag, msg);
        try { XposedBridge.log("AnkerX: " + msg); } catch (Throwable ignored) { }
    }
    public static void e(String tag, String msg) {
        e(tag, msg, null);
    }
    public static void e(String tag, String msg, Throwable t) {
        try { Log.e(tag, msg, t); } catch (Throwable ignored) { }
        try {
            XposedBridge.log("AnkerX: " + msg + (t == null ? "" : " " + t));
            if (t != null) XposedBridge.log(t);
        } catch (Throwable ignored) { }
    }
}
