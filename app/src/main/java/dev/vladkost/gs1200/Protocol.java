package dev.vladkost.gs1200;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The UGREEN PowerRoam Bluetooth protocol, as read from the vendor app's
 * JavaScript (PowerRoam 1.1.13, common/bluetooth.js + bluetoothData.js +
 * ydcnDeviceControl.js). Nothing here touches Android, so it can be run on a
 * desktop JVM.
 *
 * GATT: service ABF0, write (no response) to ABF1, notifications on ABF2.
 *
 * Frame, both directions:
 *   5A A5 | addr(2) | cmd(1) | len(2, little-endian) | payload(len) | crc(2)
 * crc = Modbus CRC16 over addr..payload, low byte first. The phone sends
 * addr = A1 C0. The station pushes its state unprompted once notifications
 * are on; there is no pairing or sign-in step.
 */
final class Protocol {
    private Protocol() {}

    static final String SERVICE = "0000abf0-0000-1000-8000-00805f9b34fb";
    static final String WRITE_CHAR = "0000abf1-0000-1000-8000-00805f9b34fb";
    static final String NOTIFY_CHAR = "0000abf2-0000-1000-8000-00805f9b34fb";
    static final String CCCD = "00002902-0000-1000-8000-00805f9b34fb";

    static final int CMD_FAULTS = 0x01;
    static final int CMD_SELF_CHECK = 0x03;
    static final int CMD_SERIAL = 0x05;
    static final int CMD_VERSIONS = 0x06;
    static final int CMD_TIMES = 0x09;
    static final int CMD_AC_POWER = 0x0b;
    static final int CMD_PORTS = 0x0c;
    static final int CMD_TOTALS = 0x0f;
    /** 0 high, 1 standard, 2 low. */
    static final int CMD_SCREEN_LIGHT = 0x10;
    /** 0 10 s, 1 30 s, 2 1 min, 3 5 min, 4 30 min, 5 never. */
    static final int CMD_SCREEN_TIME = 0x11;
    static final int CMD_WORK_MODE = 0x12;
    /** 0 off, 1 low, 2 high, 3 strobe, 4 SOS. */
    static final int CMD_LAMP = 0x13;
    /** 0 4 A, 1 6 A, 2 8 A. */
    static final int CMD_DC_CURRENT = 0x14;
    /** 0 5 %, 1 10 %, 2 20 %. */
    static final int CMD_LOW_ALERT = 0x15;
    static final int CMD_SWITCHES = 0x16;
    static final int CMD_TIMER = 0x17;
    /** GS2200 only: USB-C 3 and 4 and the RV socket. */
    static final int CMD_PORTS_2200 = 0x18;
    static final int CMD_EXPANSION = 0x19;

    /** Work mode values the vendor app offers (2 is not used). */
    static final int MODE_STANDARD = 0;
    static final int MODE_POWER_SAVING = 1;
    static final int MODE_ALWAYS_ON = 3;

    /** Positions inside the 12-byte switches report (cmd 16). */
    static final int SW_QUIET = 0;
    static final int SW_USB = 2;
    static final int SW_DC = 3;
    /** 0 = 50 Hz, 1 = 60 Hz. */
    static final int SW_AC_HZ = 4;
    static final int SW_WARNING_SOUND = 5;
    static final int SW_UTURBO = 6;
    static final int SW_AC = 7;
    /** Battery preservation: stops charging at 90 %, cuts outputs under 10 %. */
    static final int SW_HEALTH = 8;
    static final int SW_LOCK = 9;
    /** Inverted on the wire: 0 = the key beep is ON. */
    static final int SW_KEY_BEEP_OFF = 10;
    static final int SW_STANDBY = 11;
    static final int SWITCH_REPORT_LEN = 12;

    static int crc16(byte[] data, int off, int len) {
        int crc = 0xFFFF;
        for (int i = off; i < off + len; i++) {
            crc ^= data[i] & 0xFF;
            for (int b = 0; b < 8; b++) {
                crc = (crc & 1) != 0 ? (crc >>> 1) ^ 0xA001 : crc >>> 1;
            }
        }
        return crc;
    }

    static byte[] frame(int cmd, byte[] payload) {
        int n = payload.length;
        byte[] out = new byte[9 + n];
        out[0] = 0x5A;
        out[1] = (byte) 0xA5;
        out[2] = (byte) 0xA1;
        out[3] = (byte) 0xC0;
        out[4] = (byte) cmd;
        out[5] = (byte) (n & 0xFF);
        out[6] = (byte) (n >> 8);
        System.arraycopy(payload, 0, out, 7, n);
        int crc = crc16(out, 2, 5 + n);
        out[7 + n] = (byte) (crc & 0xFF);
        out[8 + n] = (byte) (crc >> 8);
        return out;
    }

    static byte[] setWorkMode(int mode) {
        return frame(CMD_WORK_MODE, new byte[] {(byte) mode});
    }

    static byte[] setByte(int cmd, int value) {
        return frame(cmd, new byte[] {(byte) value});
    }

    static byte[] requestVersions() {
        return frame(CMD_VERSIONS, new byte[0]);
    }

    static byte[] selfCheck() {
        return frame(CMD_SELF_CHECK, new byte[] {1});
    }

    /** Half-hour counts the vendor app offers: 30 min, 1, 2, 4, 6, 12 h. */
    static final int[] TIMER_HALF_HOURS = {1, 2, 4, 8, 12, 24};
    static final int[] TIMER_PERCENTS = {50, 30, 20, 10};

    /**
     * Shut-off timer: the ticked outputs go off after halfHours x 30 min
     * and/or when the battery falls to percent. Both 0 clears the timer.
     */
    static byte[] setTimer(boolean ac, boolean dc, boolean lamp, boolean usb, int halfHours, int percent) {
        return frame(CMD_TIMER, new byte[] {
            (byte) (ac ? 1 : 0), (byte) (dc ? 1 : 0), (byte) (lamp ? 1 : 0), (byte) (usb ? 1 : 0),
            (byte) halfHours, (byte) percent
        });
    }

    /** Asks for the serial number; harmless, and used as a hello after connecting. */
    static byte[] requestSerial() {
        return frame(CMD_SERIAL, new byte[0]);
    }

    /**
     * The vendor app changes one switch by sending ALL of them back: the last
     * 12-byte report with byte 1 (low-battery warning, read-only) left out,
     * and the one position changed.
     */
    static byte[] setSwitch(byte[] lastReport, int index, boolean on) {
        if (lastReport == null || lastReport.length < SWITCH_REPORT_LEN) {
            throw new IllegalStateException("no switch report received yet");
        }
        byte[] p = new byte[SWITCH_REPORT_LEN - 1];
        int o = 0;
        for (int i = 0; i < SWITCH_REPORT_LEN; i++) {
            if (i == 1) continue;
            byte v = lastReport[i];
            if (i == index) v = (byte) (on ? 1 : 0);
            p[o++] = v;
        }
        return frame(CMD_SWITCHES, p);
    }

    static final class Frame {
        final int cmd;
        final byte[] payload;

        Frame(int cmd, byte[] payload) {
            this.cmd = cmd;
            this.payload = payload;
        }

        int u8(int i) {
            return i < payload.length ? payload[i] & 0xFF : 0;
        }

        int u16(int i) {
            return u8(i) | (u8(i + 1) << 8);
        }
    }

    /** Reassembles frames from notification chunks; drops anything that fails its CRC. */
    static final class Parser {
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();

        List<Frame> feed(byte[] chunk) {
            buf.write(chunk, 0, chunk.length);
            byte[] b = buf.toByteArray();
            List<Frame> out = new ArrayList<>();
            int pos = 0;
            while (true) {
                while (pos + 1 < b.length && !((b[pos] & 0xFF) == 0x5A && (b[pos + 1] & 0xFF) == 0xA5)) pos++;
                if (pos + 7 > b.length) break;
                int len = (b[pos + 5] & 0xFF) | ((b[pos + 6] & 0xFF) << 8);
                int total = len + 9;
                if (len > 1024) {
                    pos += 2;
                    continue;
                }
                if (pos + total > b.length) break;
                int want = (b[pos + total - 2] & 0xFF) | ((b[pos + total - 1] & 0xFF) << 8);
                if (crc16(b, pos + 2, total - 4) == want) {
                    byte[] payload = new byte[len];
                    System.arraycopy(b, pos + 7, payload, 0, len);
                    out.add(new Frame(b[pos + 4] & 0xFF, payload));
                    pos += total;
                } else {
                    pos += 2;
                }
            }
            buf.reset();
            if (pos < b.length) {
                int keep = Math.min(b.length - pos, 4096);
                buf.write(b, b.length - keep, keep);
            }
            return out;
        }

        void reset() {
            buf.reset();
        }
    }

    /** What the station has told us so far. -1 / null = not reported yet. */
    static final class State {
        int batteryPercent = -1;
        int inputW = -1;
        int outputW = -1;
        int acW = -1;
        int chargeMin = -1;
        int dischargeMin = -1;
        int workMode = -1;
        byte[] switches;
        boolean timerOn;
        boolean timerKnown;
        byte[] timer;
        int screenLight = -1;
        int screenTime = -1;
        int lamp = -1;
        int dcCurrent = -1;
        int lowAlert = -1;
        /** USB-C 1, USB-C 2, USB-A 1, USB-A 2, DC socket; null until reported. */
        int[] portsW;
        /** GS2200: USB-C 3, USB-C 4, RV socket. */
        int[] ports2200W;

        /**
         * The vendor app tells the stations apart by characters 2-3 of the
         * serial: 06, 12 or 22. "" until the serial has arrived.
         */
        String modelCode() {
            return serial != null && serial.length() >= 3 ? serial.substring(1, 3) : "";
        }

        /** The station sends two 15-character serials joined; the second is the one printed on it. */
        String shortSerial() {
            return serial != null && serial.length() == 30 ? serial.substring(15) : serial;
        }

        String modelName() {
            switch (modelCode()) {
                case "06":
                    return "GS600";
                case "12":
                    return "GS1200";
                case "22":
                    return "GS2200";
                default:
                    return "PowerRoam";
            }
        }
        String versions;
        final java.util.TreeMap<Integer, Integer> expansionSoc = new java.util.TreeMap<>();
        String serial;
        List<Integer> faults = new ArrayList<>();

        boolean sw(int index) {
            return switches != null && switches[index] != 0;
        }

        void apply(Frame f) {
            switch (f.cmd) {
                case CMD_FAULTS: {
                    List<Integer> codes = new ArrayList<>();
                    for (int i = 0; i < f.payload.length; i++) {
                        for (int bit = 0; bit < 8; bit++) {
                            if ((f.u8(i) & (1 << bit)) != 0) codes.add(i * 8 + bit + 1);
                        }
                    }
                    // The vendor app treats more than three at once as noise.
                    faults = codes.size() > 3 ? new ArrayList<>() : codes;
                    break;
                }
                case CMD_SERIAL: {
                    StringBuilder sb = new StringBuilder();
                    for (byte b : f.payload) {
                        int c = b & 0xFF;
                        if (c >= 0x20 && c < 0x7F) sb.append((char) c);
                    }
                    serial = sb.toString();
                    break;
                }
                case CMD_TIMES:
                    if (f.payload.length >= 24) {
                        chargeMin = f.u16(19);
                        dischargeMin = f.u16(21);
                        batteryPercent = f.u8(23);
                    }
                    break;
                case CMD_AC_POWER:
                    if (f.payload.length >= 8) acW = f.u16(6);
                    break;
                case CMD_TOTALS:
                    if (f.payload.length >= 4) {
                        inputW = f.u16(0);
                        outputW = f.u16(2);
                    }
                    break;
                case CMD_WORK_MODE:
                    if (f.payload.length >= 1) workMode = f.u8(0);
                    break;
                case CMD_SWITCHES:
                    if (f.payload.length >= SWITCH_REPORT_LEN) switches = f.payload.clone();
                    break;
                case CMD_TIMER:
                    if (f.payload.length >= 6) {
                        timerKnown = true;
                        timer = f.payload.clone();
                        timerOn = f.u8(4) > 0 || f.u8(5) > 0;
                    }
                    break;
                case CMD_SCREEN_LIGHT:
                    if (f.payload.length >= 1) screenLight = f.u8(0);
                    break;
                case CMD_SCREEN_TIME:
                    if (f.payload.length >= 1) screenTime = f.u8(0);
                    break;
                case CMD_LAMP:
                    if (f.payload.length >= 1) lamp = f.u8(0);
                    break;
                case CMD_DC_CURRENT:
                    if (f.payload.length >= 1) dcCurrent = f.u8(0);
                    break;
                case CMD_LOW_ALERT:
                    if (f.payload.length >= 1) lowAlert = f.u8(0);
                    break;
                case CMD_PORTS:
                    if (f.payload.length >= 10) {
                        portsW = new int[] {f.u16(2), f.u16(0), f.u16(6), f.u16(4), f.u16(8)};
                    }
                    break;
                case CMD_VERSIONS:
                    if (f.payload.length >= 18) {
                        // Which modules exist depends on the model, as in the vendor app.
                        String m = modelCode();
                        boolean big = m.equals("22");
                        boolean hasAc = (m.equals("12") || big) && f.payload.length >= 24;
                        versions = "BMU " + ver(f, 0) + "  BMS " + ver(f, 6) + "  Inverter DC " + ver(f, 12)
                            + (hasAc ? "  Inverter AC " + ver(f, 18) : "")
                            + (big && f.payload.length >= 30 ? "  MPPT " + ver(f, 24) : "")
                            + (big && f.payload.length >= 36 ? "  Exp. BMU " + ver(f, 30) : "")
                            + (big && f.payload.length >= 42 ? "  Exp. BMS " + ver(f, 36) : "")
                            + (big && f.payload.length >= 48 ? "  Exp. MPPT " + ver(f, 42) : "");
                    }
                    break;
                case CMD_PORTS_2200:
                    if (f.payload.length >= 24) ports2200W = new int[] {f.u16(18), f.u16(20), f.u16(22)};
                    break;
                case CMD_EXPANSION:
                    if (f.payload.length >= 2) expansionSoc.put(f.u8(0), f.u8(1));
                    break;
                default:
                    break;
            }
        }
    }

    private static String ver(Frame f, int at) {
        return f.u8(at + 2) + "." + f.u8(at + 1) + "." + f.u8(at);
    }

    static String hex(byte[] b) {
        return hex(b, b.length);
    }

    static String hex(byte[] b, int n) {
        StringBuilder sb = new StringBuilder(n * 3);
        for (int i = 0; i < n; i++) sb.append(String.format("%02X ", b[i] & 0xFF));
        return sb.toString().trim();
    }

    /** The station pads every notification with zeros; the log shows it without them. */
    static String hexTrimmed(byte[] b) {
        int n = b.length;
        while (n > 0 && b[n - 1] == 0) n--;
        int pad = b.length - n;
        return hex(b, n) + (pad > 0 ? " (+" + pad + " zero)" : "");
    }

    static String modeName(int mode) {
        switch (mode) {
            case MODE_STANDARD:
                return "Standard";
            case MODE_POWER_SAVING:
                return "Power-Saving";
            case MODE_ALWAYS_ON:
                return "Always-On";
            case -1:
                return "not reported yet";
            default:
                return "mode " + mode;
        }
    }
}
