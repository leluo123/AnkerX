package com.hermes.ankerx;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.util.Log;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.Set;
import java.util.UUID;

/**
 * 与 soundcore 耳机（Liberty 5 Pro）的 RFCOMM/SPP 客户端。
 * 运行在 SystemUI 进程（system uid，天然有 BLUETOOTH_CONNECT）。
 */
public final class AnkerBle {

    static final String TAG = "AnkerX";

    /** SDP 记录里读到的私有 SPP 服务 UUID（ProtocolDescriptorList → RFCOMM channel 15） */
    static final UUID ANKER_SPP = UUID.fromString("0cf12d31-fac3-4553-bd80-d6832e7b3956");
    static final int RFCOMM_CHANNEL = 15;

    public interface Listener { void onState(int l, int r, int b, int anc); void onConn(boolean ok); }

    private static AnkerBle S;

    public static synchronized AnkerBle get(Context c) {
        if (S == null) S = new AnkerBle(c.getApplicationContext());
        return S;
    }

    private final Context ctx;
    private final BluetoothAdapter adapter;

    private volatile Listener listener;
    private volatile boolean connected;
    private BluetoothSocket sock;
    private OutputStream out;
    private InputStream in;
    private final Object wlock = new Object();

    private volatile int left = -1, right = -1, box = -1, anc = -1;

    private AnkerBle(Context c) {
        ctx = c;
        adapter = ((BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE)).getAdapter();
    }

    public void setListener(Listener l) { listener = l; }
    public boolean isConnected() { return connected; }
    public int anc() { return anc; }

    public void start() {
        Thread t = new Thread(this::loop, "ankerx-ble");
        t.setDaemon(true);
        t.start();
        Thread p = new Thread(this::pollLoop, "ankerx-poll");
        p.setDaemon(true);
        p.start();
    }

    /** 电量/状态刷新：每 20s 发一次 op01 设备信息查询（回 155 字节 TLV，含 03/04/08 电量） */
    private void pollLoop() {
        while (true) {
            try { Thread.sleep(20000); } catch (InterruptedException e) { return; }
            if (connected) send(Proto.requestInfo());
        }
    }

    /** 立即刷新一次（页面打开时调用） */
    public void refresh() {
        if (connected) send(Proto.requestInfo());
    }

    /** 读取真实开关状态：FuncSwitch (7 个) + 提示音 (3 个) */
    private void querySwitches() {
        try {
            int[] funcs = {17, 2, 8, 3, 14, 20};
            for (int id : funcs) { send(Proto.queryFuncSwitch(id)); Thread.sleep(120); }
            int[] tones = {3, 0, 1};
            for (int id : tones) { send(Proto.queryTone(id)); Thread.sleep(120); }
        } catch (Throwable t) { T.w(TAG, "querySwitches: " + t); }
    }

    private void loop() {
        while (true) {
            try {
                if (!connected) connect();
            } catch (Throwable t) {
                T.w(TAG, "loop: " + t);
            }
            try { Thread.sleep(3000); } catch (InterruptedException e) { return; }
        }
    }

    @SuppressLint("MissingPermission")
    private BluetoothDevice pick() {
        try {
            if (adapter == null) return null;
            Set<BluetoothDevice> set = adapter.getBondedDevices();
            if (set != null) for (BluetoothDevice d : set) {
                String n = d.getName();
                if (n != null) {
                    String s = n.toLowerCase();
                    if (s.contains("soundcore") || s.contains("anker") || s.contains("liberty")) return d;
                }
            }
        } catch (Throwable t) {
            T.w(TAG, "pick: " + t);
        }
        return null;
    }

    @SuppressLint("MissingPermission")
    private void connect() {
        BluetoothDevice d = pick();
        if (d == null) return;

        BluetoothSocket s = null;
        try {
            s = d.createRfcommSocketToServiceRecord(ANKER_SPP);
            s.connect();
        } catch (Throwable t) {
            T.w(TAG, "uuid connect failed: " + t);
            try { if (s != null) s.close(); } catch (Throwable ignored) { }
            s = null;
            try {
                java.lang.reflect.Method m = d.getClass().getMethod("createRfcommSocket", int.class);
                s = (BluetoothSocket) m.invoke(d, RFCOMM_CHANNEL);
                s.connect();
            } catch (Throwable t2) {
                T.w(TAG, "channel15 connect failed: " + t2);
                try { if (s != null) s.close(); } catch (Throwable ignored) { }
                return;
            }
        }

        try {
            sock = s;
            out = s.getOutputStream();
            in = s.getInputStream();
            connected = true;
            T.i(TAG, "RFCOMM connected " + d.getAddress());
            if (listener != null) listener.onConn(true);
            send(Proto.requestInfo());
            // 连接后主动查一次「环境音状态」：op 0x81 / seq=05 / payload 00 00
            try { Thread.sleep(300); } catch (InterruptedException ignored) { }
            send(Proto.queryAnc());
            try { Thread.sleep(300); } catch (InterruptedException ignored) { }
            send(Proto.queryAncState());
            Thread rd = new Thread(this::readLoop, "ankerx-ble-rx");
            rd.setDaemon(true);
            rd.start();
            querySwitches();
        } catch (Throwable t) {
            T.w(TAG, "streams: " + t);
            try { s.close(); } catch (Throwable ignored) { }
            connected = false;
        }
    }

    private void readLoop() {
        byte[] buf = new byte[1024];
        java.io.ByteArrayOutputStream acc = new java.io.ByteArrayOutputStream();
        try {
            while (connected) {
                int n = in.read(buf);
                if (n < 0) break;
                if (n == 0) continue;
                acc.write(buf, 0, n);
                byte[] all = acc.toByteArray();
                int off = 0;
                while (off + 3 <= all.length) {
                    // 找帧头 09 FF
                    if ((all[off] & 0xFF) != 0x09 || (all[off + 1] & 0xFF) != 0xFF) { off++; continue; }
                    if (off + 8 > all.length) break;
                    int len = all[off + 7] & 0xFF;
                    if (len < 9) { off++; continue; }
                    if (off + len > all.length) break;
                    byte[] fr = java.util.Arrays.copyOfRange(all, off, off + len);
                    T.i(TAG, "RX " + hex(fr));
                    Proto.Result r = Proto.parse(fr);
                    if (r != null) {
                        T.i(TAG, "PARSE " + r.dump);
                        if (r.hasBat) { left = r.left; right = r.right; box = r.box; }
                        if (r.hasAnc) { anc = r.anc; }
                        if (r.fsId >= 0) DeviceHub.applySwitch(r.fsId, r.fsOn == 1);
                        if (r.toneId >= 0) DeviceHub.applyTone(r.toneId, r.toneOn == 1);
                        if (listener != null) listener.onState(left, right, box, anc);
                    }
                    off += len;
                }
                int keep = all.length - off;
                acc.reset();
                if (keep > 0) acc.write(all, off, keep);
            }
        } catch (Throwable t) {
            T.w(TAG, "rx end: " + t);
        }
        connected = false;
        try { sock.close(); } catch (Throwable ignored) { }
        if (listener != null) listener.onConn(false);
    }

    public void send(byte[] data) {
        if (data == null || data.length == 0) return;
        try {
            synchronized (wlock) {
                if (out != null && connected) {
                    out.write(data);
                    out.flush();
                    T.i(TAG, "TX " + hex(data));
                }
            }
        } catch (Throwable t) {
            T.w(TAG, "tx: " + t);
            connected = false;
        }
    }

    public void setFuncSwitch(int funcId, boolean on) {
        send(Proto.setFuncSwitch(funcId, on));
    }

    public void setEqPreset(int idx) {
        byte[] f = Proto.setEqPreset(idx);
        if (f != null) send(f);
    }

    public void setFindDevice(boolean l, boolean r, boolean b) {
        send(Proto.setFindDevice(l, r, b));
    }

    public void setSpatial(int idx) {
        boolean on = idx != 0;
        int effect = idx == 2 ? 2 : 1;
        send(Proto.setSpatial(on, effect, 0));
    }

    public void setTone(int toneId, boolean on) {
        send(Proto.setTone(toneId, on));
    }

    public void setAutoOff(int index) {
        send(Proto.setAutoOff(index));
    }

    public void setAnc(int mode) {
        anc = mode;
        send(Proto.setAnc(mode));
        if (listener != null) listener.onState(left, right, box, anc);
    }

    static String hex(byte[] v) {
        StringBuilder s = new StringBuilder();
        for (byte b : v) s.append(String.format("%02x ", b));
        return s.toString().trim();
    }
}
