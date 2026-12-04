package dev.vladkost.gs1200;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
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
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * One screen: find the station, show what it reports, and change the few
 * settings that matter when it sits between the wall and a home server.
 * Bluetooth only; the app has no internet permission.
 */
@SuppressLint("MissingPermission") // both Bluetooth permissions are checked in ready()
public class MainActivity extends Activity {
    private static final String[] PERMS = {
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT
    };
    private static final String PREF_ADDRESS = "address";
    private static final int LOG_LINES = 80;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Protocol.Parser parser = new Protocol.Parser();
    private final Protocol.State state = new Protocol.State();
    private final Map<String, String> found = new LinkedHashMap<>();
    private final ArrayDeque<String> log = new ArrayDeque<>();

    private BluetoothAdapter adapter;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic tx;
    private boolean scanning;
    private boolean linked;

    private SharedPreferences prefs;
    private TextView status, battery, power, times, modeLine, faults, logView;
    private LinearLayout devices, controls;
    private Button scanBtn, acBtn, dcBtn, usbBtn, modeStd, modeEco, modeOn, hz50, hz60, logBtn;
    private TextView hzLine;
    private String shown = "";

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

    private View buildUi() {
        int pad = dp(18);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad * 2, pad, pad);

        TextView title = text("UGREEN GS1200", 22, 0xFFFFFFFF);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        status = text("", 14, 0xFF9AA4AE);
        root.addView(status);

        scanBtn = button("Find station", v -> toggleScan());
        root.addView(scanBtn);
        devices = new LinearLayout(this);
        devices.setOrientation(LinearLayout.VERTICAL);
        root.addView(devices);

        battery = text("", 44, 0xFF3DDC84);
        battery.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(battery);
        power = text("", 16, 0xFFFFFFFF);
        root.addView(power);
        times = text("", 14, 0xFF9AA4AE);
        root.addView(times);
        faults = text("", 14, 0xFFFF6B6B);
        root.addView(faults);

        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.addView(header("Work mode"));
        modeLine = text("", 14, 0xFF9AA4AE);
        controls.addView(modeLine);
        LinearLayout modes = row();
        modeStd = button("Standard", v -> setMode(Protocol.MODE_STANDARD));
        modeEco = button("Power-Saving", v -> setMode(Protocol.MODE_POWER_SAVING));
        modeOn = button("Always-On", v -> setMode(Protocol.MODE_ALWAYS_ON));
        modes.addView(modeStd, weight());
        modes.addView(modeEco, weight());
        modes.addView(modeOn, weight());
        controls.addView(modes);

        controls.addView(header("Outputs"));
        LinearLayout outs = row();
        acBtn = button("AC", v -> toggle(Protocol.SW_AC));
        dcBtn = button("DC", v -> toggle(Protocol.SW_DC));
        usbBtn = button("USB", v -> toggle(Protocol.SW_USB));
        outs.addView(acBtn, weight());
        outs.addView(dcBtn, weight());
        outs.addView(usbBtn, weight());
        controls.addView(outs);

        controls.addView(header("AC frequency"));
        hzLine = text("", 14, 0xFF9AA4AE);
        controls.addView(hzLine);
        LinearLayout hz = row();
        hz50 = button("50 Hz", v -> setHz(false));
        hz60 = button("60 Hz", v -> setHz(true));
        hz.addView(hz50, weight());
        hz.addView(hz60, weight());
        controls.addView(hz);
        root.addView(controls);

        logBtn = button("Show raw log", v -> {
            boolean show = logView.getVisibility() != View.VISIBLE;
            logView.setVisibility(show ? View.VISIBLE : View.GONE);
            logBtn.setText(show ? "Hide raw log" : "Show raw log");
        });
        root.addView(logBtn);
        logView = text("", 11, 0xFF9AA4AE);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logView.setVisibility(View.GONE);
        root.addView(logView);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        return scroll;
    }

    /** Everything the screen shows, so an unchanged report doesn't redraw it. */
    private String fingerprint() {
        return linked + "|" + scanning + "|" + state.batteryPercent + "|" + state.inputW + "|" + state.outputW + "|" + state.acW
            + "|" + state.chargeMin + "|" + state.dischargeMin + "|" + state.workMode + "|" + state.faults + "|" + state.timerOn
            + "|" + (state.switches == null ? "" : Protocol.hex(state.switches));
    }

    private void render() {
        String fp = fingerprint();
        if (fp.equals(shown)) return;
        shown = fp;
        boolean on = linked;
        controls.setVisibility(on ? View.VISIBLE : View.GONE);
        battery.setVisibility(on ? View.VISIBLE : View.GONE);
        power.setVisibility(on ? View.VISIBLE : View.GONE);
        times.setVisibility(on ? View.VISIBLE : View.GONE);
        scanBtn.setText(on ? "Disconnect" : scanning ? "Stop searching" : "Find station");
        if (!on) {
            faults.setText("");
            return;
        }

        battery.setText(state.batteryPercent < 0 ? "-- %" : state.batteryPercent + " %");
        power.setText("In " + watts(state.inputW) + "   Out " + watts(state.outputW) + "   AC " + watts(state.acW));
        String t = "";
        if (state.chargeMin > 0) t += "Full in about " + span(state.chargeMin) + ".  ";
        if (state.dischargeMin > 0 && state.outputW > 0) t += "Runs about " + span(state.dischargeMin) + " at this load.";
        if (state.timerKnown && state.timerOn) t += "\nA shut-off timer is set on the station.";
        times.setText(t.trim());
        StringBuilder fl = new StringBuilder();
        for (int code : state.faults) fl.append(fl.length() == 0 ? "Fault: " : "\nFault: ").append(Faults.name(code));
        faults.setText(fl);

        modeLine.setText("Now: " + Protocol.modeName(state.workMode)
            + (state.workMode == Protocol.MODE_ALWAYS_ON ? "" : ". For backup power use Always-On."));
        mark(modeStd, state.workMode == Protocol.MODE_STANDARD);
        mark(modeEco, state.workMode == Protocol.MODE_POWER_SAVING);
        mark(modeOn, state.workMode == Protocol.MODE_ALWAYS_ON);

        boolean known = state.switches != null;
        outBtn(acBtn, "AC", known, state.sw(Protocol.SW_AC));
        outBtn(dcBtn, "DC", known, state.sw(Protocol.SW_DC));
        outBtn(usbBtn, "USB", known, state.sw(Protocol.SW_USB));

        boolean sixty = state.sw(Protocol.SW_AC_HZ);
        hzLine.setText(!known ? "Not reported yet." : "Now: " + (sixty ? "60 Hz" : "50 Hz")
            + ". It must match the wall supply (60 Hz in the US), or the station refuses mains.");
        hz50.setEnabled(known);
        hz60.setEnabled(known);
        mark(hz50, known && !sixty);
        mark(hz60, known && sixty);
    }

    private void outBtn(Button b, String name, boolean known, boolean on) {
        b.setEnabled(known);
        b.setText(name + (known ? (on ? ": on" : ": off") : ": ?"));
        mark(b, known && on);
    }

    private void mark(Button b, boolean active) {
        b.setTextColor(active ? 0xFF3DDC84 : 0xFFFFFFFF);
        b.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }

    private static String watts(int w) {
        return w < 0 ? "-- W" : w + " W";
    }

    private static String span(int minutes) {
        return minutes >= 60 ? (minutes / 60) + " h " + (minutes % 60) + " min" : minutes + " min";
    }

    private void setStatus(String s) {
        status.setText(s);
    }

    private void addLog(String line) {
        log.addLast(line);
        while (log.size() > LOG_LINES) log.removeFirst();
        StringBuilder sb = new StringBuilder();
        for (String l : log) sb.append(l).append('\n');
        logView.setText(sb);
    }

    // ---------------------------------------------------------------- scan

    private void autoConnect() {
        if (adapter == null || !adapter.isEnabled()) {
            setStatus("Turn Bluetooth on, then tap Find station.");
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
            setStatus("Disconnected.");
            render();
        } else if (scanning) {
            stopScan();
            setStatus("Search stopped.");
            render();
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
            final String label = name;
            boolean likely = name.toLowerCase().contains("ugreen") || name.toLowerCase().contains("gs1200");
            Button b = button((likely ? "★ " : "") + label + "\n" + address, v -> connect(address));
            if (likely) devices.addView(b, 0);
            else devices.addView(b);
        }

        @Override
        public void onScanFailed(int error) {
            scanning = false;
            setStatus("Search failed (code " + error + ").");
            render();
        }
    };

    private void startScan() {
        if (adapter == null || !adapter.isEnabled()) {
            setStatus("Turn Bluetooth on, then tap Find station.");
            return;
        }
        BluetoothLeScanner s = adapter.getBluetoothLeScanner();
        if (s == null) return;
        found.clear();
        devices.removeAllViews();
        scanning = true;
        s.startScan(scanCb);
        setStatus("Searching. The station shows up as \"ugreen gs1200\"; tap it.");
        render();
        ui.postDelayed(() -> {
            if (scanning) {
                stopScan();
                setStatus(found.isEmpty() ? "Nothing found. Is the station on and near the phone?" : "Tap the station to connect.");
                render();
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
        setStatus("Connecting to " + address + "...");
        BluetoothDevice d = adapter.getRemoteDevice(address);
        gatt = d.connectGatt(this, false, gattCb, BluetoothDevice.TRANSPORT_LE);
        prefs.edit().putString(PREF_ADDRESS, address).apply();
        render();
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
                    setStatus("Connection lost (status " + st + "). Tap Find station to reconnect.");
                    render();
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
                    setStatus("That device is not a PowerRoam station (no ABF0 service).");
                    render();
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
                setStatus("Connected. Waiting for the station's readings...");
                render();
                send(Protocol.requestSerial());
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
                if (any) {
                    setStatus("Connected" + (state.serial == null || state.serial.isEmpty() ? "." : " · " + state.serial));
                    render();
                }
            });
        }
    };

    private void send(byte[] frame) {
        if (gatt == null || tx == null) return;
        addLog("> " + Protocol.hex(frame));
        gatt.writeCharacteristic(tx, frame, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
    }

    private void setMode(int mode) {
        send(Protocol.setWorkMode(mode));
    }

    private void setHz(boolean sixty) {
        if (state.switches == null) return;
        send(Protocol.setSwitch(state.switches, Protocol.SW_AC_HZ, sixty));
    }

    private void toggle(int index) {
        if (state.switches == null) return;
        send(Protocol.setSwitch(state.switches, index, !state.sw(index)));
    }

    // ---------------------------------------------------------------- views

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private TextView header(String s) {
        TextView t = text(s, 16, 0xFFFFFFFF);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(18), 0, 0);
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }
}
