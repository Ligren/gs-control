package dev.vladkost.gs1200;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** The app's few building blocks: cards, rows, tiles, segmented controls. Plain views, no XML. */
final class Ui {
    private Ui() {}

    static final int BG = 0xFF0B0F14;
    static final int CARD = 0xFF141A22;
    static final int RAISED = 0xFF1C2530;
    static final int LINE = 0xFF263140;
    static final int TEXT = 0xFFE8EEF4;
    static final int MUTED = 0xFF8794A4;
    static final int GREEN = 0xFF34D399;
    static final int AMBER = 0xFFFBBF24;
    static final int RED = 0xFFF87171;
    static final int BLUE = 0xFF60A5FA;

    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static int tint(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    static GradientDrawable box(Context c, int fill, int stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) g.setStroke(dp(c, 1), stroke);
        return g;
    }

    /** The same box with a touch ripple clipped to its corners. */
    static Drawable pressable(Context c, int fill, int stroke, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), box(c, fill, stroke, radiusDp), box(c, 0xFFFFFFFF, 0, radiusDp));
    }

    static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    static TextView medium(Context c, String s, float sp, int color) {
        TextView t = text(c, s, sp, color);
        t.setTypeface(MEDIUM);
        return t;
    }

    static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams fill() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout.LayoutParams weighted() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    static LinearLayout.LayoutParams top(Context c, float dp) {
        LinearLayout.LayoutParams p = fill();
        p.topMargin = dp(c, dp);
        return p;
    }

    /** A rounded panel; title is the small caps heading above its contents (null for none). */
    static LinearLayout card(Context c, String title) {
        LinearLayout l = col(c);
        l.setBackground(box(c, CARD, LINE, 22));
        int p = dp(c, 18);
        l.setPadding(p, p, p, p);
        if (title != null) {
            TextView t = medium(c, title.toUpperCase(), 11.5f, MUTED);
            t.setLetterSpacing(0.12f);
            t.setPadding(0, 0, 0, dp(c, 10));
            l.addView(t);
        }
        return l;
    }

    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.7f)));
        p.topMargin = dp(c, 2);
        p.bottomMargin = dp(c, 2);
        v.setLayoutParams(p);
        return v;
    }

    /** A filled pill button. */
    static TextView pill(Context c, String s, int fill, int textColor) {
        TextView t = medium(c, s, 14, textColor);
        t.setGravity(Gravity.CENTER);
        t.setBackground(pressable(c, fill, 0, 100));
        t.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 10));
        return t;
    }

    /** Title, optional note under it, and something on the right. The whole row is the touch target. */
    static class Row {
        final LinearLayout view;
        final TextView title;
        final TextView note;

        Row(Context c, String name, String noteText) {
            view = row(c);
            view.setBackground(pressable(c, 0x00000000, 0, 12));
            view.setPadding(dp(c, 4), dp(c, 12), dp(c, 4), dp(c, 12));
            view.setMinimumHeight(dp(c, 52));
            LinearLayout left = col(c);
            title = text(c, name, 15.5f, TEXT);
            left.addView(title);
            note = text(c, noteText == null ? "" : noteText, 12.5f, MUTED);
            note.setPadding(0, dp(c, 2), dp(c, 12), 0);
            note.setVisibility(noteText == null ? View.GONE : View.VISIBLE);
            left.addView(note);
            view.addView(left, weighted());
        }

        void note(String s) {
            note.setText(s == null ? "" : s);
            note.setVisibility(s == null || s.isEmpty() ? View.GONE : View.VISIBLE);
        }

        void enabled(boolean on) {
            view.setEnabled(on);
            view.setAlpha(on ? 1f : 0.45f);
        }
    }

    static final class ToggleRow extends Row {
        final Switch sw;

        ToggleRow(Context c, String name, String noteText) {
            super(c, name, noteText);
            sw = new Switch(c);
            sw.setClickable(false);
            sw.setFocusable(false);
            int[][] states = {{android.R.attr.state_checked}, {}};
            sw.setThumbTintList(new ColorStateList(states, new int[] {GREEN, 0xFFB7C0CB}));
            sw.setTrackTintList(new ColorStateList(states, new int[] {tint(GREEN, 0x70), 0xFF3A4654}));
            view.addView(sw);
        }

        void set(boolean known, boolean on) {
            enabled(known);
            if (sw.isChecked() != on) sw.setChecked(on);
        }
    }

    static final class ValueRow extends Row {
        final TextView value;

        ValueRow(Context c, String name, String noteText) {
            super(c, name, noteText);
            value = medium(c, "", 14.5f, GREEN);
            view.addView(value);
            TextView chevron = text(c, "›", 20, MUTED);
            chevron.setPadding(dp(c, 8), 0, 0, dp(c, 2));
            view.addView(chevron);
        }

        void set(String v) {
            value.setText(v);
        }
    }

    /** Two or three choices side by side; the current one is filled. */
    static final class Segments {
        final LinearLayout view;
        final TextView[] items;
        private final Context c;

        interface Pick {
            void at(int index);
        }

        Segments(Context c, String[] labels, Pick pick) {
            this.c = c;
            view = row(c);
            view.setBackground(box(c, RAISED, 0, 14));
            int p = dp(c, 4);
            view.setPadding(p, p, p, p);
            items = new TextView[labels.length];
            for (int i = 0; i < labels.length; i++) {
                final int at = i;
                TextView t = medium(c, labels[i], 14, MUTED);
                t.setGravity(Gravity.CENTER);
                t.setPadding(0, dp(c, 11), 0, dp(c, 11));
                t.setOnClickListener(v -> pick.at(at));
                items[i] = t;
                view.addView(t, weighted());
            }
        }

        void select(int index) {
            for (int i = 0; i < items.length; i++) {
                boolean on = i == index;
                items[i].setTextColor(on ? 0xFF06281C : MUTED);
                items[i].setBackground(on ? box(c, GREEN, 0, 11) : pressable(c, 0x00000000, 0, 11));
            }
        }

        void enabled(boolean on) {
            view.setAlpha(on ? 1f : 0.45f);
            for (TextView t : items) t.setEnabled(on);
        }
    }

    /** One output: its name, whether it is on, and what it is drawing. */
    static final class Tile {
        final LinearLayout view;
        private final TextView state, watts;
        private final View dot;
        private final Context c;

        Tile(Context c, String name) {
            this.c = c;
            view = col(c);
            view.setPadding(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 14));
            LinearLayout head = row(c);
            dot = new View(c);
            LinearLayout.LayoutParams dp8 = new LinearLayout.LayoutParams(dp(c, 8), dp(c, 8));
            dp8.rightMargin = dp(c, 7);
            head.addView(dot, dp8);
            head.addView(medium(c, name, 13, MUTED));
            view.addView(head);
            state = text(c, "", 24, TEXT);
            state.setTypeface(LIGHT);
            state.setPadding(0, dp(c, 8), 0, 0);
            view.addView(state);
            watts = text(c, "", 12.5f, MUTED);
            view.addView(watts);
        }

        void set(boolean known, boolean on, String draw) {
            view.setEnabled(known);
            view.setAlpha(known ? 1f : 0.45f);
            view.setBackground(pressable(c, on ? tint(GREEN, 0x26) : RAISED, on ? tint(GREEN, 0x90) : 0, 18));
            dot.setBackground(box(c, on ? GREEN : 0xFF4A5666, 0, 8));
            state.setText(known ? (on ? "On" : "Off") : "--");
            state.setTextColor(on ? GREEN : TEXT);
            watts.setText(draw);
        }
    }

    /** A small caption over a large number. */
    static final class Stat {
        final LinearLayout view;
        private final TextView value;

        Stat(Context c, String caption, int color) {
            view = col(c);
            view.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView cap = medium(c, caption.toUpperCase(), 11, MUTED);
            cap.setLetterSpacing(0.1f);
            view.addView(cap);
            value = text(c, "--", 26, color);
            value.setTypeface(LIGHT);
            view.addView(value);
        }

        void set(String v) {
            value.setText(v);
        }
    }
}
