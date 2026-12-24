package com.hermes.ankerx;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * 唯一的作用域：com.heytap.mydevices（「设备空间」）。
 * 详情页 Activity：com.heytap.mydevices/com.oplus.mydevices.bluetooth.PluginPanelHostActivity
 * 内容 Fragment  ：com.oplus.mydevices.bluetooth.panel.BluetoothDeviceDetailPanelFragment
 *
 * 在它的 initView(View) 之后：
 *   1) 插入 AnkerX 卡片（电量在最上，降噪按钮在其下，系统设置块仍在下面）
 *   2) 在本进程里跑 AnkerBle（RFCOMM/SPP）直接和耳机通信，不再依赖 SystemUI
 */
public final class MyDevices {

    static final String TAG = "AnkerX";
    private static volatile boolean bleStarted;

    public static void install(final ClassLoader cl) {
        try {
            Class<?> f = Class.forName("com.oplus.mydevices.bluetooth.panel.BluetoothDeviceDetailPanelFragment", false, cl);
            XposedBridge.hookAllMethods(f, "initView", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        if (p.args != null && p.args.length > 0 && p.args[0] instanceof View) {
                            onPanel((View) p.args[0]);
                        }
                    } catch (Throwable t) {
                        T.e(TAG, "MyDevices.onPanel", t);
                    }
                }
            });
            T.i(TAG, "MyDevices hooked BluetoothDeviceDetailPanelFragment.initView");
        } catch (Throwable t) {
            T.e(TAG, "MyDevices.install", t);
        }
    }

    private static void onPanel(View view) {
        if (!(view instanceof ViewGroup)) {
            T.i(TAG, "initView arg is not ViewGroup: " + view);
            return;
        }
        final ViewGroup vg = (ViewGroup) view;
        final Context c = vg.getContext();

        ensureBle(c);

        if (vg.findViewWithTag(DeviceHub.CARD_TAG) != null) return;
        DeviceHub.attach(vg, new DeviceHub.AncClick() {
            @Override public void onAnc(int mode) {
                try { AnkerBle.get(c).setAnc(mode); } catch (Throwable t) { T.e(TAG, "onAnc", t); }
            }
        }, new DeviceHub.SwitchClick() {
            @Override public void onSwitch(int funcId, boolean on) {
                try { AnkerBle.get(c).setFuncSwitch(funcId, on); } catch (Throwable t) { T.e(TAG, "onSwitch", t); }
            }
        }, new DeviceHub.MiscClick() {
            @Override public void onTone(int toneId, boolean on) {
                try { AnkerBle.get(c).setTone(toneId, on); } catch (Throwable t) { T.e(TAG, "onTone", t); }
            }
            @Override public void onAutoOff(int index) {
                try { AnkerBle.get(c).setAutoOff(index); } catch (Throwable t) { T.e(TAG, "onAutoOff", t); }
            }
            @Override public void onEq(int index) {
                try { AnkerBle.get(c).setEqPreset(index); } catch (Throwable t) { T.e(TAG, "onEq", t); }
            }
            @Override public void onSpatial(int idx) {
                try { AnkerBle.get(c).setSpatial(idx); } catch (Throwable t) { T.e(TAG, "onSpatial", t); }
            }
            @Override public void onFind(int side, boolean on) {
                try {
                    boolean l = side == 0 && on, r = side == 1 && on, b = side == 2 && on;
                    AnkerBle.get(c).setFindDevice(l, r, b);
                } catch (Throwable t) { T.e(TAG, "onFind", t); }
            }
        });
        T.i(TAG, "MyDevices card injected into " + vg.getClass().getName());
        DeviceHub.apply(lastL, lastR, lastB, lastAnc);
        try { AnkerBle.get(c).refresh(); } catch (Throwable t) { T.w(TAG, "refresh: " + t); }
    }

    // 记住最近一次状态，卡片重建（重建视图/重新进页面）时能立刻回显
    static volatile int lastL = -1, lastR = -1, lastB = -1, lastAnc = -1;

    private static void ensureBle(Context c) {
        if (bleStarted) return;
        bleStarted = true;
        try {
            AnkerBle ble = AnkerBle.get(c);
            ble.setListener(new AnkerBle.Listener() {
                @Override public void onState(int l, int r, int b, int anc) {
                    lastL = l; lastR = r; lastB = b; lastAnc = anc;
                    DeviceHub.apply(l, r, b, anc);
                }
                @Override public void onConn(boolean ok) {
                    T.i(TAG, "mydevices ble conn=" + ok);
                }
            });
            ble.start();
            // 调试通道: adb shell am broadcast -a com.hermes.ankerx.RAW --es hex 08 ee ...
            try {
                android.content.IntentFilter f = new android.content.IntentFilter("com.hermes.ankerx.RAW");
                c.registerReceiver(new android.content.BroadcastReceiver() {
                    @Override public void onReceive(Context ctx, android.content.Intent it) {
                        String hx = it == null ? null : it.getStringExtra("hex");
                        if (hx == null) return;
                        String[] ps = hx.trim().split(" ");
                        byte[] b = new byte[ps.length];
                        for (int i = 0; i < ps.length; i++) b[i] = (byte) Integer.parseInt(ps[i], 16);
                        AnkerBle.get(ctx).send(b);
                    }
                }, f, Context.RECEIVER_EXPORTED);
                T.i(TAG, "raw receiver ready");
            } catch (Throwable t) { T.w(TAG, "raw receiver: " + t); }
        } catch (Throwable t) {
            T.e(TAG, "ensureBle", t);
        }
    }
}
