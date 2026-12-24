package com.hermes.ankerx;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * AnkerX 卡片（COUI 风格，跟系统卡片同宽同圆角同内边距），插在
 *   bt_device_card（耳机图/名/电量） 之下、
 *   handle_links_preference_container（音频设备设置/断开连接） 之上。
 *
 * 结构：
 *   左耳 97% | 右耳 100% | 充电仓 39%
 *   ─────────────
 *   环境音   [降噪][自适应][正常][通透]
 */
public final class DeviceHub {

    public interface AncClick { void onAnc(int mode); }
    public interface SwitchClick { void onSwitch(int funcId, boolean on); }
    public interface MiscClick { void onTone(int toneId, boolean on); void onAutoOff(int index); void onEq(int index); void onSpatial(int idx); void onFind(int side, boolean on); }

    /** FuncSwitchId（APK com.soundcore.device.command.module.funswitch.FuncSwitchId） */
    // 仅 Liberty 5 Pro (D1203) 支持：取自 APK 的 D1203 数据提供者 + 真机抓到的开关帧
    static final int[] SW_IDS = {17, 2, 8, 3, 14, 20};
    static final String[] SW_NAMES = {"空间音频", "LDAC", "佩戴检测", "一拖二", "EasyChat", "超分音频"};
    static volatile boolean[] swState = new boolean[SW_IDS.length];
    static volatile TextView[] swViews = new TextView[SW_IDS.length];

    /** 提示音：PromptToneId 3=IN_EAR(佩戴) 0=TOUCH(触控) 1=LOW_BATTERY(低电) */
    static final int[] TONE_IDS = {3, 0, 1};
    static final String[] TONE_NAMES = {"佩戴提示音", "触控提示音", "低电提示音"};
    static volatile boolean[] toneState = new boolean[TONE_IDS.length];
    static volatile TextView[] toneViews = new TextView[TONE_IDS.length];

    /** 自动关机（分钟）：A3952PowerOffModel.POWER_OFF_OPTIONS */
    static final String[] AP_NAMES = {"30 分", "60 分", "90 分", "120 分"};

    /** 查找设备：0 左耳 / 1 右耳 / 2 充电仓 */
    static final String[] FIND_NAMES = {"左耳", "右耳", "充电仓"};
    static volatile boolean[] findState = new boolean[3];
    static volatile TextView[] findViews = new TextView[3];

    /** 空间音频：0 关 / 1 固定 / 2 头部追踪 */
    static final String[] SP_NAMES = {"关", "固定", "头部追踪"};
    static volatile int spatialMode = -1;
    static volatile TextView[] spViews = new TextView[3];

    /** 音效预设（D1203 四档） */
    static volatile int eqIndex = -1;
    static volatile TextView[] eqViews = new TextView[4];
    static volatile int apIndex = -1;
    static volatile TextView[] apViews = new TextView[4];

    static final int C_TEXT = 0xFF191919, C_SUB = 0xFF8A8A8A, C_ACCENT = 0xFF0A59F7,
            C_TRACK = 0xFFF1F1F3, C_RED = 0xFFE53935, C_LINE = 0xFFEDEDED, C_OFF = 0xFF666666;

    static final String[] ANC_NAMES = {"降噪", "自适应", "正常", "通透"};
    static final int[] ANC_MODES = {0, 3, 2, 1};   // AncMode: 0 ANC / 3 ADAPTIVE / 2 NORMAL / 1 TRANSPARENCY

    static volatile TextView tvL, tvR, tvB;
    static volatile TextView[] ancViews = new TextView[4];
    static volatile int curAnc = -1;
    static volatile long lastTap;

    public static final String CARD_TAG = "ankerx_card";

    static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("ankerx", Context.MODE_PRIVATE);
    }

    static int dp(Context c, float v) {
        return Math.round(c.getResources().getDisplayMetrics().density * v);
    }

    static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    static LinearLayout buildCard(Context c, final AncClick click, final SwitchClick swClick, final MiscClick miscClick) {
        float d = c.getResources().getDisplayMetrics().density;
        SECS.clear(); secMore = null; secSpatial = null; secEq = null; secAuto = null; secTone = null;

        LinearLayout wrap = new LinearLayout(c);
        wrap.setTag(CARD_TAG);
        wrap.setOrientation(LinearLayout.VERTICAL);
        // 跟原生 RecyclerView item 一样：左右 16dp 外边距，上下留白
        wrap.setPadding(dp(c, 16), dp(c, 2), dp(c, 16), dp(c, 8));

        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(0xFFFFFFFF, 20 * d));
        card.setPadding(dp(c, 18), dp(c, 14), dp(c, 18), dp(c, 14));
        wrap.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ── 电量三格 ──
        LinearLayout batRow = new LinearLayout(c);
        batRow.setOrientation(LinearLayout.HORIZONTAL);
        tvL = cell(c, batRow, "左耳");
        tvR = cell(c, batRow, "右耳");
        tvB = cell(c, batRow, "充电仓");
        card.addView(batRow);

        // ── 分割线 ──
        View div = new View(c);
        div.setBackgroundColor(C_LINE);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.7f)));
        dlp.topMargin = dp(c, 13);
        dlp.bottomMargin = dp(c, 11);
        card.addView(div, dlp);

        // ── 小节标题 ──
        TextView cap = new TextView(c);
        cap.setText("环境音");
        cap.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        cap.setTextColor(C_SUB);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(c, 8);
        card.addView(cap, clp);

        // ── 分段控件 ──
        LinearLayout seg = new LinearLayout(c);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setBackground(round(C_TRACK, 15 * d));
        seg.setPadding(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        card.addView(seg, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        for (int i = 0; i < ANC_MODES.length; i++) {
            final int mode = ANC_MODES[i];
            TextView b = new TextView(c);
            b.setText(ANC_NAMES[i]);
            b.setGravity(Gravity.CENTER);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            b.setPadding(0, dp(c, 8), 0, dp(c, 8));
            b.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastTap < 600) return;
                    lastTap = now;
                    paintAnc(mode);
                    if (click != null) click.onAnc(mode);
                }
            });
            seg.addView(b);
            ancViews[i] = b;
        }
        paintAnc(curAnc);

        // ── 分割线 ──
        View div2 = new View(c);
        div2.setBackgroundColor(C_LINE);
        LinearLayout.LayoutParams dlp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.7f)));
        dlp2.topMargin = dp(c, 13);
        dlp2.bottomMargin = dp(c, 11);
        card.addView(div2, dlp2);

        // 折叠 1: 更多功能（7 个 FuncSwitch 开关）
        LinearLayout swBody = new LinearLayout(c);
        swBody.setOrientation(LinearLayout.VERTICAL);
        int swRows = (SW_NAMES.length + 3) / 4;
        for (int r = 0; r < swRows; r++) {
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (r > 0) rlp.topMargin = dp(c, 6);
            for (int i = 0; i < 4; i++) {
                final int k = r * 4 + i;
                if (k >= SW_NAMES.length) break;
                TextView t = chip(c, SW_NAMES[k]);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i < 3) lp.rightMargin = dp(c, 6);
                t.setLayoutParams(lp);
                t.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        long now = android.os.SystemClock.uptimeMillis();
                        if (now - lastTap < 600) return;
                        lastTap = now;
                        boolean on = !swState[k];
                        swState[k] = on;
                        paintSwitch(k);
                        if (swClick != null) swClick.onSwitch(SW_IDS[k], on);
                    }
                });
                row.addView(t);
                swViews[k] = t;
            }
            swBody.addView(row, rlp);
        }
        for (int k = 0; k < SW_NAMES.length; k++) paintSwitch(k);
        secMore = section(c, "更多功能", swBody); card.addView(secMore.box);

        // 折叠: 查找设备（左耳 / 右耳 / 充电仓）
        LinearLayout findBody = new LinearLayout(c);
        findBody.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < FIND_NAMES.length; i++) {
            final int side = i;
            TextView t = chip(c, FIND_NAMES[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < FIND_NAMES.length - 1) lp.rightMargin = dp(c, 6);
            t.setLayoutParams(lp);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastTap < 600) return;
                    lastTap = now;
                    findState[side] = !findState[side];
                    paintFind(side);
                    if (miscClick != null) miscClick.onFind(side, findState[side]);
                }
            });
            findBody.addView(t);
            findViews[i] = t;
        }
        for (int k = 0; k < FIND_NAMES.length; k++) paintFind(k);
        card.addView(section(c, "查找设备", findBody).box);

        // 折叠: 空间音频（关 / 固定 / 头部追踪）
        LinearLayout spBody = new LinearLayout(c);
        spBody.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < SP_NAMES.length; i++) {
            final int idx = i;
            TextView t = chip(c, SP_NAMES[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < SP_NAMES.length - 1) lp.rightMargin = dp(c, 6);
            t.setLayoutParams(lp);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastTap < 600) return;
                    lastTap = now;
                    spatialMode = idx;
                    prefs(c).edit().putInt("sp", idx).apply();
                    paintSpatial();
                    if (miscClick != null) miscClick.onSpatial(idx);
                }
            });
            spBody.addView(t);
            spViews[i] = t;
        }
        paintSpatial();
        secSpatial = section(c, "空间音频", spBody); card.addView(secSpatial.box);

        // 折叠: 音效（D1203 四档预设）
        LinearLayout eqBody = new LinearLayout(c);
        eqBody.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < Proto.EQ_NAMES.length; i++) {
            final int idx = i;
            TextView t = chip(c, Proto.EQ_NAMES[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < Proto.EQ_NAMES.length - 1) lp.rightMargin = dp(c, 6);
            t.setLayoutParams(lp);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastTap < 600) return;
                    lastTap = now;
                    eqIndex = idx;
                    prefs(c).edit().putInt("eq", idx).apply();
                    paintEq();
                    if (miscClick != null) miscClick.onEq(idx);
                }
            });
            eqBody.addView(t);
            eqViews[i] = t;
        }
        paintEq();
        secEq = section(c, "音效", eqBody); card.addView(secEq.box);

        // 折叠 2: 自动关机（4 档）
        LinearLayout apBody = new LinearLayout(c);
        apBody.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < AP_NAMES.length; i++) {
            final int idx = i;
            TextView t = chip(c, AP_NAMES[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < AP_NAMES.length - 1) lp.rightMargin = dp(c, 6);
            t.setLayoutParams(lp);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastTap < 600) return;
                    lastTap = now;
                    apIndex = idx;
                    prefs(c).edit().putInt("ap", idx).apply();
                    paintAutoOff();
                    if (miscClick != null) miscClick.onAutoOff(idx);
                }
            });
            apBody.addView(t);
            apViews[i] = t;
        }
        paintAutoOff();
        secAuto = section(c, "自动关机", apBody); card.addView(secAuto.box);

        // 折叠 3: 提示音（3 个开关）
        LinearLayout toneBody = new LinearLayout(c);
        toneBody.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < TONE_NAMES.length; i++) {
            final int k = i;
            TextView t = chip(c, TONE_NAMES[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < TONE_NAMES.length - 1) lp.rightMargin = dp(c, 6);
            t.setLayoutParams(lp);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastTap < 600) return;
                    lastTap = now;
                    boolean on = !toneState[k];
                    toneState[k] = on;
                    paintTone(k);
                    if (miscClick != null) miscClick.onTone(TONE_IDS[k], on);
                }
            });
            toneBody.addView(t);
            toneViews[i] = t;
        }
        for (int k = 0; k < TONE_NAMES.length; k++) paintTone(k);
        secTone = section(c, "提示音", toneBody); card.addView(secTone.box);

        // 设备不对 eq / 自动关机 做状态回报：用本地记住最后选的
        eqIndex = prefs(c).getInt("eq", -1);
        apIndex = prefs(c).getInt("ap", -1);
        spatialMode = prefs(c).getInt("sp", -1);
        paintEq();
        paintAutoOff();
        paintSpatial();
        updateSummaries();

        for (int k = 0; k < SW_NAMES.length; k++) paintSwitch(k);
        return wrap;
    }


    static TextView chip(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setGravity(Gravity.CENTER);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setPadding(0, dp(c, 7), 0, dp(c, 7));
        return t;
    }

    static final class Sec {
        LinearLayout box;
        TextView summary, arrow;
        View body;
    }
    static final java.util.ArrayList<Sec> SECS = new java.util.ArrayList<Sec>();
    static Sec secMore, secSpatial, secEq, secAuto, secTone;

    /** 折叠小节：标题 + 当前值 + 箭头；展开一个自动收起其他（手风琴） */
    static Sec section(Context c, String title, final View body) {
        final Sec sec = new Sec();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        sec.box = box;
        sec.body = body;

        View line = new View(c);
        line.setBackgroundColor(C_LINE);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.7f)));
        llp.topMargin = dp(c, 10);
        box.addView(line, llp);

        final LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, dp(c, 11), 0, dp(c, 9));

        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTextColor(C_TEXT);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(t);

        TextView sum = new TextView(c);
        sum.setText("");
        sum.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sum.setTextColor(C_SUB);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.rightMargin = dp(c, 5);
        head.addView(sum, slp);
        sec.summary = sum;

        final TextView arrow = new TextView(c);
        arrow.setText("\u25B8");
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        arrow.setTextColor(C_SUB);
        head.addView(arrow);
        sec.arrow = arrow;

        box.addView(head);
        body.setVisibility(View.GONE);
        box.addView(body);

        head.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean show = body.getVisibility() != View.VISIBLE;
                for (Sec x : SECS) {
                    if (x != sec) { x.body.setVisibility(View.GONE); x.arrow.setText("\u25B8"); }
                }
                body.setVisibility(show ? View.VISIBLE : View.GONE);
                arrow.setText(show ? "\u25BE" : "\u25B8");
            }
        });
        SECS.add(sec);
        return sec;
    }

    static void updateSummaries() {
        try {
            if (secMore != null) {
                int n = 0;
                for (boolean b : swState) if (b) n++;
                secMore.summary.setText(n == 0 ? "全关" : n + " 项开");
            }
            if (secSpatial != null)
                secSpatial.summary.setText(spatialMode < 0 ? "" : SP_NAMES[spatialMode]);
            if (secEq != null)
                secEq.summary.setText(eqIndex < 0 ? "" : Proto.EQ_NAMES[eqIndex]);
            if (secAuto != null)
                secAuto.summary.setText(apIndex < 0 ? "" : AP_NAMES[apIndex]);
            if (secTone != null) {
                int n = 0;
                for (boolean b : toneState) if (b) n++;
                secTone.summary.setText(n + " 项开");
            }
        } catch (Throwable ignored) { }
    }

    static void paintTone(int k) {
        TextView v = toneViews[k];
        if (v == null) return;
        boolean on = toneState[k];
        v.setTextColor(on ? 0xFFFFFFFF : C_OFF);
        v.setBackground(on ? round(C_ACCENT, v.getContext().getResources().getDisplayMetrics().density * 11)
                : round(C_TRACK, v.getContext().getResources().getDisplayMetrics().density * 11));
        updateSummaries();
    }

    static void paintAutoOff() {
        for (int i = 0; i < apViews.length; i++) {
            TextView v = apViews[i];
            if (v == null) continue;
            boolean on = i == apIndex;
            v.setTextColor(on ? 0xFFFFFFFF : C_OFF);
            v.setBackground(on ? round(C_ACCENT, v.getContext().getResources().getDisplayMetrics().density * 11)
                    : round(C_TRACK, v.getContext().getResources().getDisplayMetrics().density * 11));
        }
        updateSummaries();
    }

    static void paintFind(int k) {
        TextView v = findViews[k];
        if (v == null) return;
        boolean on = findState[k];
        v.setTextColor(on ? 0xFFFFFFFF : C_OFF);
        v.setBackground(on ? round(C_ACCENT, v.getContext().getResources().getDisplayMetrics().density * 11)
                : round(C_TRACK, v.getContext().getResources().getDisplayMetrics().density * 11));
    }

    static void paintSpatial() {
        for (int i = 0; i < spViews.length; i++) {
            TextView v = spViews[i];
            if (v == null) continue;
            boolean on = i == spatialMode;
            v.setTextColor(on ? 0xFFFFFFFF : C_OFF);
            v.setBackground(on ? round(C_ACCENT, v.getContext().getResources().getDisplayMetrics().density * 11)
                    : round(C_TRACK, v.getContext().getResources().getDisplayMetrics().density * 11));
        }
        updateSummaries();
    }

    static void paintEq() {
        for (int i = 0; i < eqViews.length; i++) {
            TextView v = eqViews[i];
            if (v == null) continue;
            boolean on = i == eqIndex;
            v.setTextColor(on ? 0xFFFFFFFF : C_OFF);
            v.setBackground(on ? round(C_ACCENT, v.getContext().getResources().getDisplayMetrics().density * 11)
                    : round(C_TRACK, v.getContext().getResources().getDisplayMetrics().density * 11));
        }
        updateSummaries();
    }

    static void paintSwitch(int k) {
        TextView v = swViews[k];
        if (v == null) return;
        boolean on = swState[k];
        v.setTextColor(on ? 0xFFFFFFFF : C_OFF);
        v.setBackground(on ? round(C_ACCENT, v.getContext().getResources().getDisplayMetrics().density * 11)
                : round(C_TRACK, v.getContext().getResources().getDisplayMetrics().density * 11));
        updateSummaries();
    }

    private static TextView cell(Context c, LinearLayout row, String label) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pct = new TextView(c);
        pct.setText("—");
        pct.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        pct.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pct.setTextColor(C_TEXT);
        pct.setGravity(Gravity.CENTER);
        col.addView(pct);

        TextView lab = new TextView(c);
        lab.setText(label);
        lab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        lab.setTextColor(C_SUB);
        lab.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(c, 2);
        col.addView(lab, llp);

        row.addView(col);
        return pct;
    }

    /** mode: 0 正常 / 1 降噪 / 2 通透 / 3 自适应 */
    static void paintAnc(int mode) {
        curAnc = mode;
        TextView[] vs = ancViews;
        for (int i = 0; i < ANC_MODES.length; i++) {
            TextView v = vs[i];
            if (v == null) continue;
            boolean on = ANC_MODES[i] == mode;
            v.setTextColor(on ? 0xFFFFFFFF : C_OFF);
            v.setBackground(on ? round(C_ACCENT,
                    v.getContext().getResources().getDisplayMetrics().density * 12) : null);
        }
    }

    static void setPct(TextView v, int val) {
        if (v == null) return;
        if (val < 0) { v.setText("—"); v.setTextColor(C_SUB); }
        else { v.setText(val + "%"); v.setTextColor(val <= 15 ? C_RED : C_TEXT); }
    }

    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());

    /** FuncSwitch 状态回报 → 高亮 */
    public static void applySwitch(final int funcId, final boolean on) {
        MAIN.post(new Runnable() {
            @Override public void run() {
                for (int k = 0; k < SW_IDS.length; k++) {
                    if (SW_IDS[k] == funcId) { swState[k] = on; paintSwitch(k); }
                }
                if (funcId == 17) {   // 空间音频开关与空间音频分区同步
                    spatialMode = on ? (spatialMode >= 1 ? spatialMode : 1) : 0;
                    paintSpatial();
                }
            }
        });
    }

    /** 提示音状态回报 → 高亮 */
    public static void applyTone(final int toneId, final boolean on) {
        MAIN.post(new Runnable() {
            @Override public void run() {
                for (int k = 0; k < TONE_IDS.length; k++) {
                    if (TONE_IDS[k] == toneId) { toneState[k] = on; paintTone(k); return; }
                }
            }
        });
    }

    /** 来自 AnkerBle 的状态回调（在 RX 线程里调用 → 必须切回主线程，否则 ViewRootImpl 抛 CalledFromWrongThreadException） */
    public static void apply(final int l, final int r, final int b, final int anc) {
        MAIN.post(new Runnable() {
            @Override public void run() {
                setPct(tvL, l);
                setPct(tvR, r);
                setPct(tvB, b);
                if (anc >= 0 && anc <= 3) paintAnc(anc);
            }
        });
    }

    /** 插到「音频设备设置」容器之前（该容器在 initView 时还没 inflate，用 postDelayed 等它出现） */
    static void attach(final ViewGroup root, final AncClick click, final SwitchClick swClick, final MiscClick miscClick) {
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable task = new Runnable() {
            int tries = 0;
            @Override public void run() {
                try {
                    if (root.findViewWithTag(CARD_TAG) != null) return;
                    View anchor = findByIdName(root, "links_preference_container");
                    if (anchor != null && anchor.getParent() instanceof ViewGroup) {
                        ViewGroup parent = (ViewGroup) anchor.getParent();
                        int idx = parent.indexOfChild(anchor);
                        LinearLayout card = buildCard(root.getContext(), click, swClick, miscClick);
                        parent.addView(card, idx, new ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                        T.i("AnkerX", "card inserted before anchor at " + idx + " in "
                                + parent.getClass().getSimpleName() + " children=" + parent.getChildCount());
                        return;
                    }
                    if (++tries <= 20) { h.postDelayed(this, 100); return; }
                    root.addView(buildCard(root.getContext(), click, swClick, miscClick), new ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    T.i("AnkerX", "card fallback appended to root");
                } catch (Throwable t) { T.e("AnkerX", "attach", t); }
            }
        };
        h.post(task);
    }

    private static View findByIdName(View v, String name) {
        try {
            int id = v.getId();
            if (id != View.NO_ID) {
                String n = v.getResources().getResourceEntryName(id);
                if (n != null && n.endsWith(name)) return v;
            }
        } catch (Throwable ignored) {}
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = findByIdName(g.getChildAt(i), name);
                if (r != null) return r;
            }
        }
        return null;
    }
}
