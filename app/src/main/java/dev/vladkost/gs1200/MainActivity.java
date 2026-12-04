package dev.vladkost.gs1200;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One screen: find the station, show what it reports, and change its
 * settings. Bluetooth only; the app has no internet permission.
 */
@SuppressLint("MissingPermission") // both Bluetooth permissions are checked in ready()
public class MainActivity extends Activity {
    private static final String[] PERMS = {
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT
    };
    private static final String PREF_ADDRESS = "address";
    private static final int LOG_LINES = 80;
    private static final String[] ZONES = {"AC", "DC", "Flashlight", "USB"};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Protocol.Parser parser = new Protocol.Parser();
    private final Protocol.State state = new Protocol.State();
    private final Map<String, String> found = new LinkedHashMap<>();
    private final ArrayDeque<String> log = new ArrayDeque<>();
    /** Each control registers how to refresh itself from the state. */
    private final List<Runnable> binders = new ArrayList<>();

    private BluetoothAdapter adapter;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic tx;
    private boolean scanning;
    private boolean linked;
    private String statusText = "";
    private String shown = "";

    private SharedPreferences prefs;
    private TextView title, status, linkBtn, findBtn, emptyText, summary, portsLine, faultText, modeNote, hzNote, info, logView;
    private View statusDot, faultCard;
    private LinearLayout devices, empty, dash;
    private GaugeView gauge;
    private Ui.Stat inStat, outStat, acStat;
    private Ui.Tile acTile, dcTile, usbTile;
    private Ui.Segments modeSeg, hzSeg;
    private Ui.ValueRow timerRow, logRow;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getPreferences(MODE_PRIVATE);
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        adapter = bm == null ? null : bm.getAdapter();
        setContentView(buildUi());
        render();
        if (ready()) autoConnect();
        else requestPermissions(PERMS, 1);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] results) {
        if (ready()) autoConnect();
        else setStatus("Bluetooth permission is needed to reach the station.");
    }

    @Override
    protected void onDestroy() {
        stopScan();
        closeGatt();
        super.onDestroy();
    }

    private boolean ready() {
        for (String p : PERMS) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    // ---------------------------------------------------------------- UI

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private View buildUi() {
        LinearLayout root = Ui.col(this);
        int pad = dp(16);
        root.setPadding(pad, dp(10), pad, dp(24));

        // Header: model, link state, connect / disconnect.
        LinearLayout head = Ui.row(this);
        LinearLayout names = Ui.col(this);
        title = Ui.medium(this, "UGREEN PowerRoam", 24, Ui.TEXT);
        names.addView(title);
        LinearLayout st = Ui.row(this);
        statusDot = new View(this);
        LinearLayout.LayoutParams dotP = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotP.rightMargin = dp(7);
        st.addView(statusDot, dotP);
        status = Ui.text(this, "", 13, Ui.MUTED);
        st.addView(status);
        st.setPadding(0, dp(3), 0, 0);
        names.addView(st);
        head.addView(names, Ui.weighted());
        TextView help = Ui.pill(this, "?", Ui.RAISED, Ui.TEXT);
        help.setContentDescription("Help");
        help.setOnClickListener(v -> Help.show(this));
        LinearLayout.LayoutParams helpP = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        helpP.rightMargin = dp(8);
        head.addView(help, helpP);
        linkBtn = Ui.pill(this, "Disconnect", Ui.RAISED, Ui.TEXT);
        linkBtn.setOnClickListener(v -> toggleScan());
        head.addView(linkBtn);
        root.addView(head);

        // Not connected: what to do, and the stations in range.
        empty = Ui.card(this, null);
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        emptyText = Ui.text(this, "", 15, Ui.MUTED);
        emptyText.setGravity(Gravity.CENTER);
        emptyText.setPadding(dp(8), dp(22), dp(8), dp(18));
        empty.addView(emptyText);
        findBtn = Ui.pill(this, "Find station", Ui.GREEN, 0xFF06281C);
        findBtn.setOnClickListener(v -> toggleScan());
        empty.addView(findBtn, Ui.fill());
        devices = Ui.col(this);
        devices.setPadding(0, dp(10), 0, 0);
        empty.addView(devices, Ui.fill());
        TextView how = Ui.medium(this, "New here? See how it works", 14, Ui.GREEN);
        how.setGravity(Gravity.CENTER);
        how.setPadding(0, dp(16), 0, dp(6));
        how.setOnClickListener(v -> Help.show(this));
        empty.addView(how, Ui.fill());
        root.addView(empty, Ui.top(this, 18));

        dash = Ui.col(this);
        root.addView(dash, Ui.fill());
        buildDash();

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFillViewport(true);
        scroll.addView(root);
        // Edge to edge: keep the content clear of the status and navigation bars.
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(0, bars.top, 0, bars.bottom);
            return insets;
        });
        return scroll;
    }

    private void buildDash() {
        // Battery ring with the three power figures under it.
        LinearLayout hero = Ui.card(this, null);
        gauge = new GaugeView(this);
        hero.addView(gauge, Ui.fill());
        summary = Ui.text(this, "", 14, Ui.MUTED);
        summary.setGravity(Gravity.CENTER);
        summary.setPadding(0, 0, 0, dp(14));
        hero.addView(summary, Ui.fill());
        LinearLayout stats = Ui.row(this);
        inStat = new Ui.Stat(this, "Input", Ui.BLUE);
        outStat = new Ui.Stat(this, "Output", Ui.AMBER);
        acStat = new Ui.Stat(this, "AC load", Ui.TEXT);
        stats.addView(inStat.view, Ui.weighted());
        stats.addView(outStat.view, Ui.weighted());
        stats.addView(acStat.view, Ui.weighted());
        hero.addView(stats, Ui.fill());
        dash.addView(hero, Ui.top(this, 18));

        faultCard = Ui.col(this);
        faultCard.setBackground(Ui.box(this, Ui.tint(Ui.RED, 0x22), Ui.tint(Ui.RED, 0x99), 18));
        faultCard.setPadding(dp(18), dp(14), dp(18), dp(14));
        faultText = Ui.medium(this, "", 14.5f, Ui.RED);
        ((LinearLayout) faultCard).addView(faultText);
        dash.addView(faultCard, Ui.top(this, 12));

        // Outputs.
        LinearLayout outs = Ui.card(this, "Outputs");
        LinearLayout tiles = Ui.row(this);
        acTile = new Ui.Tile(this, "AC");
        dcTile = new Ui.Tile(this, "DC");
        usbTile = new Ui.Tile(this, "USB");
        acTile.view.setOnClickListener(v -> toggle(Protocol.SW_AC));
        dcTile.view.setOnClickListener(v -> toggle(Protocol.SW_DC));
        usbTile.view.setOnClickListener(v -> toggle(Protocol.SW_USB));
        LinearLayout.LayoutParams mid = Ui.weighted();
        mid.leftMargin = dp(10);
        mid.rightMargin = dp(10);
        tiles.addView(acTile.view, Ui.weighted());
        tiles.addView(dcTile.view, mid);
        tiles.addView(usbTile.view, Ui.weighted());
        outs.addView(tiles, Ui.fill());
        portsLine = Ui.text(this, "", 12.5f, Ui.MUTED);
        portsLine.setPadding(dp(4), dp(12), 0, dp(4));
        outs.addView(portsLine);
        outs.addView(Ui.divider(this));
        outs.addView(picker("Flashlight", null, new String[] {"Off", "Low", "High", "Strobe", "SOS"},
            new int[] {0, 1, 2, 3, 4}, () -> state.lamp, v -> send(Protocol.setByte(Protocol.CMD_LAMP, v))));
        outs.addView(Ui.divider(this));
        Ui.ValueRow standby = new Ui.ValueRow(this, "Standby", "Switches every output off at once.");
        standby.value.setTextColor(Ui.RED);
        standby.set("Turn off");
        standby.view.setOnClickListener(v -> confirm("Switch every output off?",
            "AC, DC, USB and the flashlight all go off. Anything plugged in loses power.",
            () -> setFlag(Protocol.SW_STANDBY, true)));
        outs.addView(standby.view);
        dash.addView(outs, Ui.top(this, 12));

        // Work mode.
        LinearLayout mode = Ui.card(this, "Work mode");
        int[] modes = {Protocol.MODE_STANDARD, Protocol.MODE_POWER_SAVING, Protocol.MODE_ALWAYS_ON};
        modeSeg = new Ui.Segments(this, new String[] {"Standard", "Power-Saving", "Always-On"},
            i -> send(Protocol.setWorkMode(modes[i])));
        mode.addView(modeSeg.view, Ui.fill());
        modeNote = note(mode);
        dash.addView(mode, Ui.top(this, 12));

        // AC frequency.
        LinearLayout hz = Ui.card(this, "AC frequency");
        hzSeg = new Ui.Segments(this, new String[] {"50 Hz", "60 Hz"}, i -> setFlag(Protocol.SW_AC_HZ, i == 1));
        hz.addView(hzSeg.view, Ui.fill());
        hzNote = note(hz);
        dash.addView(hz, Ui.top(this, 12));

        // Battery and charging.
        LinearLayout bat = Ui.card(this, "Battery and charging");
        bat.addView(flag("Battery preservation", Protocol.SW_HEALTH, false,
            "Stops charging at 90 %; cuts outputs under 10 %."));
        bat.addView(Ui.divider(this));
        bat.addView(flag("Quiet mode", Protocol.SW_QUIET, false, "Charges more slowly so the fan stays quieter."));
        bat.addView(Ui.divider(this));
        bat.addView(flag("U-Turbo", Protocol.SW_UTURBO, false, "Lets the AC sockets run devices above the rated wattage."));
        bat.addView(Ui.divider(this));
        bat.addView(picker("DC charge current", null, new String[] {"4 A", "6 A", "8 A"},
            new int[] {0, 1, 2}, () -> state.dcCurrent, v -> send(Protocol.setByte(Protocol.CMD_DC_CURRENT, v))));
        bat.addView(Ui.divider(this));
        bat.addView(picker("Low-battery alert", null, new String[] {"5 %", "10 %", "20 %"},
            new int[] {0, 1, 2}, () -> state.lowAlert, v -> send(Protocol.setByte(Protocol.CMD_LOW_ALERT, v))));
        bat.addView(Ui.divider(this));
        timerRow = new Ui.ValueRow(this, "Shut-off timer", "");
        timerRow.view.setOnClickListener(v -> timerDialog());
        bat.addView(timerRow.view);
        dash.addView(bat, Ui.top(this, 12));

        // Screen, sounds, lock.
        LinearLayout scr = Ui.card(this, "Screen, sounds, lock");
        scr.addView(picker("Screen brightness", null, new String[] {"High", "Standard", "Low"},
            new int[] {0, 1, 2}, () -> state.screenLight, v -> send(Protocol.setByte(Protocol.CMD_SCREEN_LIGHT, v))));
        scr.addView(Ui.divider(this));
        scr.addView(picker("Screen off", null,
            new String[] {"After 10 s", "After 30 s", "After 1 min", "After 5 min", "After 30 min", "Never"},
            new int[] {0, 1, 2, 3, 4, 5}, () -> state.screenTime, v -> send(Protocol.setByte(Protocol.CMD_SCREEN_TIME, v))));
        scr.addView(Ui.divider(this));
        scr.addView(flag("Key beep", Protocol.SW_KEY_BEEP_OFF, true, null));
        scr.addView(Ui.divider(this));
        scr.addView(flag("Warning sounds", Protocol.SW_WARNING_SOUND, false, null));
        scr.addView(Ui.divider(this));
        scr.addView(flag("Child lock", Protocol.SW_LOCK, false, "Locks the buttons on the station."));
        dash.addView(scr, Ui.top(this, 12));

        // Maintenance.
        LinearLayout mt = Ui.card(this, "Maintenance");
        Ui.ValueRow check = new Ui.ValueRow(this, "Self-check", "Any problem shows at the top as a fault.");
        check.set("Run");
        check.view.setOnClickListener(v -> {
            send(Protocol.selfCheck());
            setStatus("Self-check requested");
        });
        mt.addView(check.view);
        mt.addView(Ui.divider(this));
        info = Ui.text(this, "", 12.5f, Ui.MUTED);
        info.setTextIsSelectable(true);
        info.setLineSpacing(dp(3), 1f);
        info.setPadding(dp(4), dp(12), dp(4), dp(12));
        mt.addView(info);
        mt.addView(Ui.divider(this));
        logRow = new Ui.ValueRow(this, "Raw log", "The bytes exchanged with the station.");
        logRow.set("Show");
        logRow.view.setOnClickListener(v -> {
            boolean show = logView.getVisibility() != View.VISIBLE;
            logView.setVisibility(show ? View.VISIBLE : View.GONE);
            logRow.set(show ? "Hide" : "Show");
        });
        mt.addView(logRow.view);
        logView = Ui.text(this, "", 10.5f, Ui.MUTED);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logView.setVisibility(View.GONE);
        mt.addView(logView);
        dash.addView(mt, Ui.top(this, 12));
    }

    private TextView note(LinearLayout card) {
        TextView t = Ui.text(this, "", 12.5f, Ui.MUTED);
        t.setPadding(dp(4), dp(10), dp(4), 0);
        card.addView(t);
        return t;
    }

    /** Everything the screen shows, so an unchanged report doesn't redraw it. */
    private String fingerprint() {
        return linked + "|" + scanning + "|" + (gatt != null) + "|" + statusText + "|" + state.batteryPercent + "|" + state.inputW
            + "|" + state.outputW + "|" + state.acW + "|" + state.chargeMin + "|" + state.dischargeMin + "|" + state.workMode
            + "|" + state.faults + "|" + (state.switches == null ? "" : Protocol.hex(state.switches))
            + "|" + (state.timer == null ? "" : Protocol.hex(state.timer)) + "|" + Arrays.toString(state.portsW)
            + "|" + Arrays.toString(state.ports2200W) + "|" + state.lamp + "|" + state.screenLight + "|" + state.screenTime
            + "|" + state.dcCurrent + "|" + state.lowAlert + "|" + state.versions + "|" + state.expansionSoc + "|" + state.serial;
    }

    private void render() {
        String fp = fingerprint();
        if (fp.equals(shown)) return;
        shown = fp;

        boolean connecting = gatt != null && !linked;
        title.setText("UGREEN " + state.modelName());
        status.setText(statusText);
        statusDot.setBackground(Ui.box(this, linked ? Ui.GREEN : connecting || scanning ? Ui.AMBER : 0xFF4A5666, 0, 8));
        linkBtn.setVisibility(linked || connecting ? View.VISIBLE : View.GONE);
        linkBtn.setText(linked ? "Disconnect" : "Cancel");
        empty.setVisibility(linked ? View.GONE : View.VISIBLE);
        dash.setVisibility(linked ? View.VISIBLE : View.GONE);
        findBtn.setVisibility(connecting ? View.GONE : View.VISIBLE);
        findBtn.setText(scanning ? "Stop searching" : "Find station");
        emptyText.setText(connecting ? "Connecting to the station..."
            : scanning ? "Looking for stations nearby.\nIt shows up as \"ugreen gs...\"."
            : "Switch the station on and keep the phone near it.");
        if (!linked) return;

        // Hero.
        boolean charging = state.inputW > 0;
        boolean draining = state.outputW > 0 && state.inputW <= 0;
        gauge.set(state.batteryPercent, charging ? "Charging" : draining ? "On battery" : "Idle");
        String s = "";
        if (charging && state.chargeMin > 0) s = "Full in about " + span(state.chargeMin);
        else if (state.outputW > 0 && state.dischargeMin > 0) s = "Runs about " + span(state.dischargeMin) + " at this load";
        else if (state.batteryPercent >= 0) s = "Nothing is drawing power";
        for (Map.Entry<Integer, Integer> e : state.expansionSoc.entrySet()) {
            s += "\nExpansion battery " + e.getKey() + ": " + e.getValue() + " %";
        }
        summary.setText(s);
        inStat.set(watts(state.inputW));
        outStat.set(watts(state.outputW));
        acStat.set(watts(state.acW));

        StringBuilder fl = new StringBuilder();
        for (int code : state.faults) fl.append(fl.length() == 0 ? "" : "\n").append(Faults.name(code));
        faultText.setText(fl);
        faultCard.setVisibility(fl.length() == 0 ? View.GONE : View.VISIBLE);

        // Outputs.
        boolean known = state.switches != null;
        int[] pw = state.portsW;
        int[] px = state.modelCode().equals("22") ? state.ports2200W : null;
        int usbW = pw == null ? -1 : pw[0] + pw[1] + pw[2] + pw[3] + (px == null ? 0 : px[0] + px[1]);
        acTile.set(known, state.sw(Protocol.SW_AC), watts(state.acW));
        dcTile.set(known, state.sw(Protocol.SW_DC), watts(pw == null ? -1 : pw[4]));
        usbTile.set(known, state.sw(Protocol.SW_USB), watts(usbW));
        portsLine.setText(pw == null ? "" : "USB-C " + pw[0] + " / " + pw[1] + (px == null ? "" : " / " + px[0] + " / " + px[1])
            + " W  ·  USB-A " + pw[2] + " / " + pw[3] + " W" + (px == null ? "" : "  ·  RV " + px[2] + " W"));

        // Mode and frequency.
        modeSeg.select(state.workMode == Protocol.MODE_STANDARD ? 0 : state.workMode == Protocol.MODE_POWER_SAVING ? 1
            : state.workMode == Protocol.MODE_ALWAYS_ON ? 2 : -1);
        modeNote.setText(state.workMode == Protocol.MODE_ALWAYS_ON ? "Outputs stay on however little is plugged in."
            : "For backup power use Always-On, so the outputs don't switch off at a low draw.");
        boolean sixty = state.sw(Protocol.SW_AC_HZ);
        boolean acOn = state.sw(Protocol.SW_AC);
        hzSeg.select(!known ? -1 : sixty ? 1 : 0);
        hzSeg.enabled(known && !acOn);
        hzNote.setText(acOn ? "Turn AC off to change it. It must match the wall supply: 60 Hz in the US."
            : "Must match the wall supply (60 Hz in the US), or the station faults when AC is on.");

        // Timer.
        byte[] t = state.timer;
        boolean timerOn = t != null && ((t[4] | t[5]) != 0);
        timerRow.set(t == null ? "--" : timerOn ? "On" : "Off");
        timerRow.note(timerOn ? timerText(t) : "Switches outputs off after a time or at a battery level.");

        info.setText("Firmware  " + (state.versions == null ? "not reported yet" : state.versions)
            + "\nSerial  " + (state.serial == null ? "not reported yet" : state.shortSerial()));
        for (Runnable b : binders) b.run();
    }

    private static String watts(int w) {
        return w < 0 ? "-- W" : w + " W";
    }

    private static String span(int minutes) {
        if (minutes < 60) return minutes + " min";
        return (minutes / 60) + " h" + (minutes % 60 == 0 ? "" : " " + (minutes % 60) + " min");
    }

    private void setStatus(String s) {
        statusText = s;
        render();
    }

    private void addLog(String line) {
        log.addLast(line);
        while (log.size() > LOG_LINES) log.removeFirst();
        StringBuilder sb = new StringBuilder();
        for (String l : log) sb.append(l).append('\n');
        logView.setText(sb);
    }

    // ---------------------------------------------------------------- controls

    private void setFlag(int index, boolean rawOn) {
        if (state.switches == null) return;
        send(Protocol.setSwitch(state.switches, index, rawOn));
    }

    private void toggle(int index) {
        if (state.switches == null) return;
        setFlag(index, !state.sw(index));
    }

    /** A switch from the settings report. inverted = the wire value 0 means "on". */
    private View flag(String name, int index, boolean inverted, String noteText) {
        Ui.ToggleRow r = new Ui.ToggleRow(this, name, noteText);
        r.view.setOnClickListener(v -> toggle(index));
        binders.add(() -> r.set(state.switches != null, state.switches != null && (state.sw(index) != inverted)));
        return r.view;
    }

    private interface IntGet {
        int get();
    }

    private interface IntSet {
        void set(int v);
    }

    /** A setting with a short list of values; tapping it opens the list. */
    private View picker(String name, String noteText, String[] labels, int[] values, IntGet cur, IntSet set) {
        Ui.ValueRow r = new Ui.ValueRow(this, name, noteText);
        r.view.setOnClickListener(v -> {
            int at = -1;
            for (int i = 0; i < values.length; i++) if (values[i] == cur.get()) at = i;
            new AlertDialog.Builder(this).setTitle(name)
                .setSingleChoiceItems(labels, at, (d, which) -> {
                    set.set(values[which]);
                    d.dismiss();
                })
                .setNegativeButton("Cancel", null).show();
        });
        binders.add(() -> {
            String now = cur.get() < 0 ? "--" : "value " + cur.get();
            for (int i = 0; i < values.length; i++) if (values[i] == cur.get()) now = labels[i];
            r.set(now);
        });
        return r.view;
    }

    private void confirm(String heading, String message, Runnable yes) {
        new AlertDialog.Builder(this).setTitle(heading).setMessage(message)
            .setPositiveButton("Yes", (d, w) -> yes.run())
            .setNegativeButton("Cancel", null).show();
    }

    private static String timerText(byte[] t) {
        int half = t[4] & 0xFF, pct = t[5] & 0xFF;
        StringBuilder z = new StringBuilder();
        for (int i = 0; i < 4; i++) if (t[i] != 0) z.append(z.length() == 0 ? "" : ", ").append(ZONES[i]);
        return (z.length() == 0 ? "Nothing" : z) + " off " + (half > 0 ? "after " + span(half * 30) : "")
            + (half > 0 && pct > 0 ? " or " : "") + (pct > 0 ? "at " + pct + " % battery" : "") + ".";
    }

    /** Outputs, then a time, then a battery level; "none" for both clears the timer. */
    private void timerDialog() {
        boolean[] zones = {true, false, false, false};
        byte[] t = state.timer;
        if (t != null && ((t[4] | t[5]) != 0)) for (int i = 0; i < 4; i++) zones[i] = t[i] != 0;
        new AlertDialog.Builder(this).setTitle("Switch off which outputs?")
            .setMultiChoiceItems(ZONES, zones, (d, which, on) -> zones[which] = on)
            .setNeutralButton("Clear timer", (d, w) -> send(Protocol.setTimer(false, false, false, false, 0, 0)))
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Next", (d, w) -> {
                String[] times = {"No time limit", "After 30 min", "After 1 h", "After 2 h", "After 4 h", "After 6 h", "After 12 h"};
                new AlertDialog.Builder(this).setTitle("After how long?")
                    .setItems(times, (d2, ti) -> {
                        int half = ti == 0 ? 0 : Protocol.TIMER_HALF_HOURS[ti - 1];
                        String[] caps = {"No battery limit", "At 50 %", "At 30 %", "At 20 %", "At 10 %"};
                        new AlertDialog.Builder(this).setTitle("Or when the battery falls to?")
                            .setItems(caps, (d3, ci) -> {
                                int pct = ci == 0 ? 0 : Protocol.TIMER_PERCENTS[ci - 1];
                                boolean any = half > 0 || pct > 0;
                                send(Protocol.setTimer(any && zones[0], any && zones[1], any && zones[2], any && zones[3], half, pct));
                            }).show();
                    }).show();
            }).show();
    }

    // ---------------------------------------------------------------- scan

    private void autoConnect() {
        if (adapter == null || !adapter.isEnabled()) {
            setStatus("Bluetooth is off");
            return;
        }
        String saved = prefs.getString(PREF_ADDRESS, null);
        if (saved != null) connect(saved);
        else startScan();
    }

    private void toggleScan() {
        if (!ready()) {
            requestPermissions(PERMS, 1);
            return;
        }
        if (linked || gatt != null) {
            prefs.edit().remove(PREF_ADDRESS).apply();
            closeGatt();
            setStatus("Disconnected");
        } else if (scanning) {
            stopScan();
            setStatus("Search stopped");
        } else {
            startScan();
        }
    }

    private final ScanCallback scanCb = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult r) {
            String name = r.getScanRecord() == null ? null : r.getScanRecord().getDeviceName();
            if (name == null) name = r.getDevice().getName();
            if (name == null) return;
            String address = r.getDevice().getAddress();
            if (found.containsKey(address)) return;
            found.put(address, name);
            boolean likely = name.toLowerCase().contains("ugreen");
            Ui.ValueRow row = new Ui.ValueRow(MainActivity.this, name, address);
            row.set(likely ? "Connect" : "");
            row.view.setOnClickListener(v -> connect(address));
            if (likely) devices.addView(row.view, 0);
            else devices.addView(row.view);
        }

        @Override
        public void onScanFailed(int error) {
            scanning = false;
            setStatus("Search failed (code " + error + ")");
        }
    };

    private void startScan() {
        if (adapter == null || !adapter.isEnabled()) {
            setStatus("Bluetooth is off");
            return;
        }
        BluetoothLeScanner s = adapter.getBluetoothLeScanner();
        if (s == null) return;
        found.clear();
        devices.removeAllViews();
        scanning = true;
        s.startScan(scanCb);
        setStatus("Searching");
        ui.postDelayed(() -> {
            if (scanning) {
                stopScan();
                setStatus(found.isEmpty() ? "Nothing found" : "Tap the station to connect");
            }
        }, 20_000);
    }

    private void stopScan() {
        if (!scanning) return;
        scanning = false;
        BluetoothLeScanner s = adapter == null ? null : adapter.getBluetoothLeScanner();
        if (s != null && ready()) s.stopScan(scanCb);
    }

    // ---------------------------------------------------------------- link

    private void connect(String address) {
        stopScan();
        devices.removeAllViews();
        closeGatt();
        parser.reset();
        BluetoothDevice d = adapter.getRemoteDevice(address);
        gatt = d.connectGatt(this, false, gattCb, BluetoothDevice.TRANSPORT_LE);
        prefs.edit().putString(PREF_ADDRESS, address).apply();
        setStatus("Connecting");
    }

    private void closeGatt() {
        linked = false;
        tx = null;
        if (gatt != null) {
            gatt.disconnect();
            gatt.close();
            gatt = null;
        }
    }

    private final BluetoothGattCallback gattCb = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int st, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.requestMtu(500);
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                ui.post(() -> {
                    if (g != gatt) return;
                    closeGatt();
                    setStatus("Connection lost (status " + st + ")");
                });
            }
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int st) {
            g.discoverServices();
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int st) {
            BluetoothGattService svc = g.getService(UUID.fromString(Protocol.SERVICE));
            BluetoothGattCharacteristic rx = svc == null ? null : svc.getCharacteristic(UUID.fromString(Protocol.NOTIFY_CHAR));
            BluetoothGattCharacteristic w = svc == null ? null : svc.getCharacteristic(UUID.fromString(Protocol.WRITE_CHAR));
            BluetoothGattDescriptor cccd = rx == null ? null : rx.getDescriptor(UUID.fromString(Protocol.CCCD));
            if (w == null || cccd == null) {
                ui.post(() -> {
                    prefs.edit().remove(PREF_ADDRESS).apply();
                    closeGatt();
                    setStatus("Not a PowerRoam station");
                });
                return;
            }
            tx = w;
            g.setCharacteristicNotification(rx, true);
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int st) {
            ui.post(() -> {
                linked = true;
                setStatus("Connected");
                send(Protocol.requestSerial());
                ui.postDelayed(() -> send(Protocol.requestVersions()), 600);
            });
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            ui.post(() -> {
                if (logView.getVisibility() == View.VISIBLE) addLog("< " + Protocol.hexTrimmed(value));
                boolean any = false;
                for (Protocol.Frame f : parser.feed(value)) {
                    state.apply(f);
                    any = true;
                }
                if (any) render();
            });
        }
    };

    private void send(byte[] frame) {
        if (gatt == null || tx == null) return;
        addLog("> " + Protocol.hex(frame));
        gatt.writeCharacteristic(tx, frame, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
    }
}
