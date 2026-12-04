package dev.vladkost.gs1200;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** The "?" sheet: how to use the app, then what every reading and control means. */
final class Help {
    private Help() {}

    /** Section heading, then name / explanation pairs. */
    private static final String[][] SECTIONS = {
        {"Getting started",
            "1. Switch the station on", "Press its power button and keep the phone within a few metres.",
            "2. Allow Bluetooth", "The first time, Android asks to let the app find nearby devices. Tap Allow. "
                + "The app uses Bluetooth only; it has no internet access.",
            "3. Tap Find station", "Stations in range appear in a list. Yours is named \"ugreen gs...\". Tap it.",
            "4. Wait a few seconds", "The dot next to the name turns green and the readings fill in. "
                + "From then on the app reconnects by itself every time you open it.",
        },
        {"Everyday use",
            "See how it is doing", "The ring is the battery. Under it: power coming in, power going out, and how long "
                + "the battery will last or take to fill.",
            "Switch sockets on and off", "Tap the AC, DC or USB tile. Green means on. Nothing is sent until you tap.",
            "Change a setting", "Tap a row. A switch flips straight away; a row with an arrow opens a short list to pick from.",
            "Check it worked", "The app only shows what the station reports back, so when a tile or switch changes on screen, "
                + "the station really changed.",
            "Disconnect", "The button at the top right. It also makes the app forget the station, so use it to pair a different one.",
        },
        {"Using it as backup power",
            "1. Set the frequency", "With AC off, choose 60 Hz in the US (50 Hz in Europe).",
            "2. Choose Always-On", "Under Work mode, so the sockets don't switch off when the device idles.",
            "3. Turn AC on", "Tap the AC tile so it turns green.",
            "4. Plug in", "Station into the wall, your device into the station's AC socket. "
                + "Input and Output should both show the device's draw.",
            "5. Optional", "Turn on Battery preservation so the battery rests at 90 % instead of 100 %, and make sure the "
                + "Shut-off timer is Off.",
            "6. Test it once", "Pull the wall plug for a moment. The device should keep running and the ring should say On battery.",
        },
        {"If something is wrong",
            "The station isn't in the list", "Check it is switched on and close by, and that Bluetooth is on. "
                + "If the maker's app or another phone is connected to it, close that first.",
            "It says Connection lost", "You moved out of range or the station switched off. Come closer and tap Find station.",
            "A red banner appeared", "That is a fault from the station. F45 means the AC frequency doesn't match the wall: "
                + "turn AC off, pick the right frequency, turn AC on again. For other codes, unplug what you just connected.",
            "A tile won't stay on", "The station switched it off itself, usually because of a fault, an overload, or a "
                + "work mode other than Always-On with nothing plugged in.",
            "Everything went off after Standby", "Press an output button on the station; the app cannot wake it from standby.",
            "The buttons on the station don't respond", "Child lock is on. Turn it off under Screen, sounds, lock.",
        },
        {"What each thing means", },
        {"Readings",
            "Battery ring", "The charge of the station's battery. Green above 25 %, amber to 10 %, red below. "
                + "The word under the number says what is happening: Charging (power is coming in), "
                + "On battery (power is going out and none is coming in) or Idle.",
            "Line under the ring", "The station's own estimate: how long until it is full, or how long it can run at the "
                + "present load. It changes as the load changes.",
            "Input", "Watts coming into the station right now, from the wall, a car socket or solar panels. "
                + "It reads 0 when the station is unplugged, and also when the battery is full and nothing is drawing power.",
            "Output", "Total watts leaving through every output together.",
            "AC load", "The part of the output going through the AC sockets.",
            "Red banner", "A fault the station is reporting, with its code (for example F45). It disappears when the station clears it.",
        },
        {"Outputs",
            "AC, DC, USB tiles", "Tap to switch that group of sockets on or off. Green means on. The small number is what "
                + "that group is drawing. DC is the car-style socket.",
            "USB-C / USB-A line", "Watts per port, in the order the ports are numbered on the station.",
            "Flashlight", "The built-in light: Off, Low, High, Strobe or SOS.",
            "Standby", "Switches every output off at once. The app cannot undo it: press an output button on the station to bring it back.",
        },
        {"Work mode",
            "Standard / Power-Saving", "The station switches outputs off by itself when little or nothing is plugged in; "
                + "Power-Saving does so more readily. The exact delays are not documented.",
            "Always-On", "Outputs stay on however small the load. Use this for a device that idles at a few watts, "
                + "such as a laptop, router or server.",
        },
        {"AC frequency",
            "50 Hz / 60 Hz", "The frequency of the AC sockets. It has to match the wall supply (60 Hz in the US, 50 Hz in Europe). "
                + "If it does not, the station charges normally but faults with F45 the moment AC is on while plugged in. "
                + "It can only be changed while AC is off.",
        },
        {"Battery and charging",
            "Battery preservation", "Stops charging at 90 % and switches every output off when the battery falls under 10 %. "
                + "Kinder to a battery that sits plugged in all the time. Turning it on may switch U-Turbo off.",
            "Quiet mode", "Charges at lower power so the fan runs less. Charging takes longer.",
            "U-Turbo", "Lets the AC sockets run devices rated above the station's normal wattage. "
                + "The maker gives no detail on how; leave it off unless you need it.",
            "DC charge current", "How much current the station draws when it is charged from a car socket: 4, 6 or 8 A. "
                + "Lower it if the car's socket fuse is small.",
            "Low-battery alert", "The battery level at which the station warns that it is running low.",
            "Shut-off timer", "Switches the chosen outputs off after a set time, when the battery falls to a set level, or "
                + "whichever comes first. Clear it for backup use.",
        },
        {"Screen, sounds, lock",
            "Screen brightness", "Brightness of the station's own display.",
            "Screen off", "How long the station's display stays lit after the last button press.",
            "Key beep", "The beep when a button on the station is pressed.",
            "Warning sounds", "A setting the station reports but the maker's app never shows. What it changes is not confirmed.",
            "Child lock", "Disables the buttons on the station so settings cannot be changed by touch.",
        },
        {"Maintenance",
            "Self-check", "Asks the station to test itself. A problem shows as a red fault banner; no banner means nothing was found.",
            "Firmware", "Versions of the station's internal modules: BMU and BMS manage the battery, the inverter makes the AC. "
                + "This app only reads them; it cannot update firmware.",
            "Serial", "The station's serial number. Characters 2-3 give the model: 06, 12 or 22.",
            "Raw log", "The bytes sent to and received from the station, for troubleshooting.",
        },
        {"About this app",
            "Bluetooth only", "The app talks to the station directly over Bluetooth and has no internet permission, so it works "
                + "only within a few metres. It sends nothing to the maker and needs no account.",
        },
    };

    static void show(Activity a) {
        LinearLayout col = Ui.col(a);
        int p = Ui.dp(a, 22);
        col.setPadding(p, Ui.dp(a, 6), p, Ui.dp(a, 10));
        for (String[] s : SECTIONS) {
            boolean chapter = s.length == 1;
            TextView h = Ui.medium(a, chapter ? s[0] : s[0].toUpperCase(), chapter ? 19 : 11.5f, chapter ? Ui.TEXT : Ui.GREEN);
            if (!chapter) h.setLetterSpacing(0.12f);
            h.setPadding(0, Ui.dp(a, chapter ? 30 : 18), 0, Ui.dp(a, 2));
            col.addView(h);
            for (int i = 1; i + 1 < s.length; i += 2) {
                TextView name = Ui.medium(a, s[i], 15, Ui.TEXT);
                name.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 2));
                col.addView(name);
                TextView body = Ui.text(a, s[i + 1], 13.5f, Ui.MUTED);
                body.setLineSpacing(Ui.dp(a, 3), 1f);
                col.addView(body);
            }
        }
        ScrollView scroll = new ScrollView(a);
        scroll.addView(col);
        AlertDialog d = new AlertDialog.Builder(a).setTitle("How to use this app").setView(scroll)
            .setPositiveButton("Close", null).create();
        d.show();
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(Ui.box(a, Ui.CARD, Ui.LINE, 24));
    }
}
