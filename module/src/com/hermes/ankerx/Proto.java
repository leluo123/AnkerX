package com.hermes.ankerx;

import java.io.ByteArrayOutputStream;

/**
 * soundcore 私有协议（实测：Liberty 5 Pro / 固件 06.67 / App 5.0.40）
 *
 * 传输：经典蓝牙 RFCOMM（SDP UUID 0cf12d31-fac3-4553-bd80-d6832e7b3956 → channel 15，credit-based PN）
 *
 * 手机→耳机（请求）: 08 EE 00 00 00 | SEQ | OP | LEN | PAYLOAD... | CRC
 * 耳机→手机（应答）: 09 FF 00 00 01 | SEQ | OP | LEN | PAYLOAD... | CRC
 *   LEN = 整帧字节数（含头到 CRC）
 *   CRC = 前面所有字节累加 & 0xFF
 *   SEQ 同一请求/应答相同，逐次递增
 *
 * 已实测到的 OP：
 *   0x01  取设备信息/设置（payload 00）。应答是 TLV 列表（tag:1 len:1 value:len）
 *         TLV 0x03 / 0x04 / 0x08 = 左耳 / 右耳 / 充电仓 电量（2 字节 BE，实测 59 / 99 / 10 ↔ 界面 60% / 100% / 10%）
 *         TLV 0x05 / 0x06 = 左右固件版本 ASCII（"06.67"），0x07 = 序列号，0x09 = "01.54"
 *   0x02  短状态应答（payload 00 00 XX）
 *   0x81 / 0x85 / 0x8A   payload 00 00 → 应答 payload 00（语义待定）
 */
public final class Proto {

    public static final int OP_INFO_REQ = 0x01;

    public static final class Result {
        public boolean hasBat, hasAnc;
        public int left = -1, right = -1, box = -1, anc = -1;
        /** FuncSwitch 状态回报 (cmdSet 0x41 / cmdId 0x08 查询 或 0x88 ack) */
        public int fsId = -1, fsOn = -1;
        /** 提示音状态回报 (cmdId 0x07 查询 或 0x87 ack) */
        public int toneId = -1, toneOn = -1;
        public String dump = "";
    }

    /**
     * ⚠ 关键：第 5 字节不是"逐次递增的计数器"，而是 **消息号(消息类型 id)**。
     * 原版 App 的行为（btsnoop / 蓝牙栈 RX 记录）：
     *   seq=01 → op 01 取设备信息（回 155 字节 TLV）
     *   seq=05 → op 81 查询环境音状态（回 op81 ack）
     *   seq=06 → op 81 设环境音（回 op81 ack，随后回 op01 状态帧：00 | MODE | ...）
     * 原版 App 连点 4 次环境音，回包 seq 全是 06 —— 说明它在同一个会话里复用固定消息号。
     * 我们之前用递增计数器，device 只认 05/06，别的 seq 直接不回包 → 看起来"延迟/无反应"。
     */
    public static final int SEQ_INFO = 0x01;
    public static final int SEQ_ANC_GET = 0x05;
    public static final int SEQ_ANC_SET = 0x06;

    public static byte[] req(int seqv, int op, byte... payload) {
        int len = 8 + payload.length + 1;           // 8 字节头含 LEN + payload + crc
        byte[] b = new byte[len];
        b[0] = 0x08; b[1] = (byte) 0xEE; b[2] = 0; b[3] = 0; b[4] = 0;
        b[5] = (byte) seqv; b[6] = (byte) op; b[7] = (byte) len;
        System.arraycopy(payload, 0, b, 8, payload.length);
        b[len - 1] = sum(b, len - 1);
        return b;
    }

    public static byte[] requestInfo() { return req(SEQ_INFO, OP_INFO_REQ, (byte) 0x00); }

    /** 设环境音：seq=06, op=0x81, payload = 00 | mode(0 正常 / 1 降噪 / 2 通透) */
    public static byte[] setAnc(int mode) { return req(SEQ_ANC_SET, 0x81, (byte) 0x00, (byte) (mode & 0xFF)); }

    /** FuncSwitch（cmdSet 0x41 / cmdId 0x88）：payload = 00 | funcId | 01/00 */
    public static byte[] setFuncSwitch(int funcId, boolean on) {
        return req(0x41, 0x88, (byte) 0x00, (byte) funcId, (byte) (on ? 1 : 0));
    }

    /** 查环境音状态(A)：seq=05, op=0x81, payload = 00 00 */
    /** 音效预设（D1203）：来自 APK D1203HearId5EqPresets，每段 = {type, gain, freq, q} */
    public static final String[] EQ_NAMES = {"Anker 经典", "人声清晰", "澎湃低音", "舒缓静谧"};
    static final float[][][] EQ_PRESETS = {
        {{1, 3.0f, 30.0f, 0.3f}, {1, 1.0f, 50.0f, 1.0f}, {2, 1.5f, 7500.0f, 0.7f}},
        {{0, -0.9f, 374.0f, 0.7f}, {1, 2.4f, 607.0f, 0.3f}, {2, 3.0f, 7024.0f, 0.7f}, {1, 5.0f, 3200.0f, 0.7f}},
        {{1, 6.0f, 80.0f, 0.5f}, {1, 2.0f, 200.0f, 2.5f}, {1, -1.5f, 522.0f, 1.3f}, {1, 1.5f, 3900.0f, 0.5f}},
        {{1, 3.0f, 75.0f, 0.7f}, {1, 4.0f, 197.0f, 2.5f}, {1, -5.0f, 3040.0f, 1.3f}, {2, 1.0f, 5600.0f, 0.7f}}
    };

    /** 设音效预设：cmdSet 3 / cmdId 0x8A；payload = 00 | eqIndex(2 LE) | 00 | 01 | time(4 LE) | count | bands（每段 13B：type + gain + freq + q） */
    public static byte[] setEqPreset(int idx) {
        if (idx < 0 || idx >= EQ_PRESETS.length) return null;
        float[][] bands = EQ_PRESETS[idx];
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocate(80).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        bb.put((byte) 0x00);
        bb.putShort((short) idx);
        bb.put((byte) 0x00);
        bb.put((byte) 0x01);
        bb.putInt((int) (System.currentTimeMillis() / 1000L));
        bb.put((byte) bands.length);
        for (float[] b : bands) {
            bb.put((byte) ((int) b[0]));
            bb.putFloat(b[1]);
            bb.putFloat(b[2]);
            bb.putFloat(b[3]);
        }
        bb.flip();
        byte[] payload = new byte[bb.remaining()];
        bb.get(payload);
        return req(0x03, 0x8A, payload);
    }

    /**
     * 空间音频（D1203 3D Dolby）：cmdSet 0x10 / cmdId 0x81
     * payload = 00 | open | effect(1 固定 / 2 头部追踪) | sound(0 音乐 / 1 播客 / 2 电影 / 3 游戏)
     */
    public static byte[] setSpatial(boolean open, int effect, int sound) {
        return req(0x10, 0x81, (byte) 0x00, (byte) (open ? 1 : 0), (byte) effect, (byte) sound);
    }

    /** 查找设备：More(cmdSet 0x10) / cmdId 0x89 / payload 00|left|right|box */
    public static byte[] setFindDevice(boolean left, boolean right, boolean box) {
        return req(0x10, 0x89, (byte) 0x00, (byte) (left ? 1 : 0), (byte) (right ? 1 : 0), (byte) (box ? 1 : 0));
    }

    /** 提示音开关：cmdSet 0x41 / cmdId 0x87 / payload 00|toneId|on (PromptToneId 0=TOUCH 1=LOW_BATTERY 3=IN_EAR 4=CONNECT) */
    public static byte[] setTone(int toneId, boolean on) {
        return req(0x41, 0x87, (byte) 0x00, (byte) toneId, (byte) (on ? 1 : 0));
    }

    /** 自动关机：DeviceInfo(cmdSet 1) / cmdId 0x86 / payload 00|01|index */
    public static byte[] setAutoOff(int index) {
        return req(0x01, 0x86, (byte) 0x00, (byte) 0x01, (byte) (index & 0xFF));
    }

    public static byte[] queryAnc() { return req(SEQ_ANC_GET, 0x81, (byte) 0x00, (byte) 0x00); }

    /** 查 FuncSwitch 开关状态：cmdSet 0x41 / cmdId 0x08 / payload 00|funcId → 应答 00|funcId|01/00 */
    public static byte[] queryFuncSwitch(int funcId) {
        return req(0x41, 0x08, (byte) 0x00, (byte) funcId);
    }

    /** 查提示音开关状态：cmdSet 0x41 / cmdId 0x07 / payload 00|toneId → 应答 00|toneId|01/00 */
    public static byte[] queryTone(int toneId) {
        return req(0x41, 0x07, (byte) 0x00, (byte) toneId);
    }

    /** 查环境音状态(B)：seq=06, op=0x01, payload = 00（状态上报帧的消息号就是 06） */
    public static byte[] queryAncState() { return req(SEQ_ANC_SET, OP_INFO_REQ, (byte) 0x00); }

    public static byte[] raw(byte[] b) { return b; }

    static byte sum(byte[] b, int end) {
        int s = 0;
        for (int i = 0; i < end; i++) s += (b[i] & 0xFF);
        return (byte) (s & 0xFF);
    }

    /** 解析一帧。返回 null 表示不是合法帧 */
    public static Result parse(byte[] p) {
        if (p == null || p.length < 9) return null;
        if ((p[0] & 0xFF) != 0x09 || (p[1] & 0xFF) != 0xFF) return null;
        int len = p[7] & 0xFF;
        if (len < 9 || len > p.length) len = p.length;
        int op = p[6] & 0xFF;

        Result r = new Result();
        StringBuilder sb = new StringBuilder();
        sb.append("op=").append(String.format("%02x", op)).append(" seq=").append(p[5] & 0xFF)
          .append(" len=").append(len).append(" | ");

        int cs = p[5] & 0xFF;
        if (cs == 0x41 && len >= 12 && (op == 0x88 || op == 0x08)) {
            r.fsId = p[9] & 0xFF;
            r.fsOn = (p[10] & 0xFF) == 1 ? 1 : 0;
            sb.append("FSW id=").append(r.fsId).append(" on=").append(r.fsOn);
        } else if (cs == 0x41 && len >= 12 && (op == 0x87 || op == 0x07)) {
            r.toneId = p[9] & 0xFF;
            r.toneOn = (p[10] & 0xFF) == 1 ? 1 : 0;
            sb.append("TONE id=").append(r.toneId).append(" on=").append(r.toneOn);
        } else if (op == 0x03 && len >= 13) {
            // 电量上报：00 LL RR CC （实测 00 3b 63 0a ↔ App 显示 60% / 100% / 10%）
            r.left = clamp(p[9] & 0xFF);
            r.right = clamp(p[10] & 0xFF);
            r.box = clamp(p[11] & 0xFF);
            r.hasBat = true;
            sb.append("BAT ").append(r.left).append("/").append(r.right).append("/").append(r.box);
        } else if (op == OP_INFO_REQ && len == 17 && (p[10] & 0xFF) <= 3) {
            // 短状态帧：00 MM 00 00 XX 01 01 00 —— 设备回报当前环境音模式(0 正常 / 1 降噪 / 2 通透)
            r.anc = p[9] & 0xFF;   // 0 正常 / 1 降噪 / 2 通透 / 3 自适应
            r.hasAnc = true;
            sb.append("MODE=").append(r.anc);
        } else if (op == OP_INFO_REQ && len > 12) {
            byte[] pl = java.util.Arrays.copyOfRange(p, 8, len - 1);
            tlv(pl, r, sb);
            sb.append(" L=").append(r.left).append(" R=").append(r.right).append(" Box=").append(r.box);
        } else {
            for (int i = 8; i < Math.min(len - 1, 24); i++) sb.append(String.format("%02x ", p[i]));
        }
        r.dump = sb.toString();
        return r;
    }

    private static void tlv(byte[] b, Result r, StringBuilder sb) {
        int i = 0;
        while (i + 2 <= b.length) {
            int tag = b[i] & 0xFF;
            int l = b[i + 1] & 0xFF;
            if (i + 2 + l > b.length) break;
            byte[] v = new byte[l];
            System.arraycopy(b, i + 2, v, 0, l);
            i += 2 + l;

            if (l == 2) {
                int val = ((v[0] & 0xFF) << 8) | (v[1] & 0xFF);
                int pct = v[1] & 0x7F;   // 高位 0x80 是标志位(充电/在位)，百分比在低字节
                if (tag == 0x03) r.left = clamp(pct);
                else if (tag == 0x04) r.right = clamp(pct);
                else if (tag == 0x08) r.box = clamp(pct);
                sb.append(String.format("[%02x]=%d(%d) ", tag, val, pct));
            } else if (l >= 1 && l <= 8) {
                StringBuilder t = new StringBuilder();
                for (byte x : v) t.append((x >= 32 && x < 127) ? (char) x : '.');
                sb.append(String.format("[%02x]=%s ", tag, t));
            } else {
                sb.append(String.format("[%02x]len%d ", tag, l));
            }
        }
        r.hasBat = r.left >= 0 || r.right >= 0 || r.box >= 0;
    }

    private static int clamp(int v) {
        return (v >= 0 && v <= 100) ? v : -1;
    }
}
