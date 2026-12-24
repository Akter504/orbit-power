package io.orbit.power;

import static io.orbit.power.Art.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.*;

/** Common layout primitives. Text uses sp, with scrolling on compact displays. */
abstract class Ui extends Activity {
  static final int F = ViewGroup.LayoutParams.MATCH_PARENT, W = ViewGroup.LayoutParams.WRAP_CONTENT;
  LinearLayout root, bar, content, nav;
  ScrollView scroll;
  float density;

  int dp(int d) {
    return d <= 0 ? d : Math.round(d * density);
  }

  LinearLayout.LayoutParams lp(int w, int h) {
    return new LinearLayout.LayoutParams(dp(w), dp(h));
  }

  LinearLayout vertical() {
    LinearLayout v = new LinearLayout(this);
    v.setOrientation(LinearLayout.VERTICAL);
    return v;
  }

  LinearLayout horizontal() {
    LinearLayout l = new LinearLayout(this);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  void pad(View v, int x, int y) {
    v.setPadding(dp(x), dp(y), dp(x), dp(y));
  }

  <T extends View> T add(LinearLayout host, T view, int w, int h) {
    host.addView(view, lp(w, h));
    return view;
  }

  <T extends View> T full(LinearLayout l, T v) {
    return add(l, v, F, W);
  }

  <T extends View> T flex(LinearLayout l, T v) {
    LinearLayout.LayoutParams p = lp(0, W);
    p.weight = 1;
    l.addView(v, p);
    return v;
  }

  void gap(LinearLayout v, int n) {
    if (v.getOrientation() == LinearLayout.VERTICAL) add(v, new Space(this), 1, n);
    else add(v, new Space(this), n, 1);
  }

  void grow(LinearLayout v) {
    LinearLayout.LayoutParams p = lp(1, 0);
    p.weight = 1;
    v.addView(new Space(this), p);
  }

  TextView text(String s, int size, int color, boolean bold) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
    t.setIncludeFontPadding(false);
    t.setLineSpacing(dp(2), 1f);
    t.setGravity(Gravity.CENTER_VERTICAL);
    return t;
  }

  TextView centered(String s, int size, int color, boolean bold) {
    TextView t = text(s, size, color, bold);
    t.setGravity(Gravity.CENTER);
    return t;
  }

  GradientDrawable bg(int color, int radius, int border) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    g.setCornerRadius(dp(radius));
    if (border != 0) g.setStroke(dp(1), border);
    return g;
  }

  void click(View v, int fill, int radius, int border, Runnable r) {
    v.setBackground(
        new RippleDrawable(
            ColorStateList.valueOf(0x3371bdca),
            bg(fill, radius, border),
            bg(Color.WHITE, radius, 0)));
    v.setOnClickListener(it -> r.run());
    v.setFocusable(true);
  }

  LinearLayout box() {
    LinearLayout l = vertical();
    l.setBackground(bg(CARD, 21, 0));
    pad(l, 17, 17);
    return l;
  }

  LinearLayout action(String title, String symbol, boolean primary, Runnable run) {
    LinearLayout l = horizontal();
    l.setGravity(Gravity.CENTER);
    l.setMinimumHeight(dp(54));
    int tint = primary ? 0xff08231d : TEXT;
    click(l, primary ? GREEN : CARD, 17, primary ? 0 : LINE, run);
    pad(l, 14, 12);
    if (symbol != null) {
      add(l, new Art(this, symbol, tint), 22, 22);
      gap(l, 9);
    }
    add(l, centered(title, 16, tint, true), W, W);
    return l;
  }

  TextView link(String title, int color, Runnable run) {
    TextView t = centered(title, 15, color, true);
    click(t, 0, 14, 0, run);
    t.setMinHeight(dp(48));
    pad(t, 8, 7);
    return t;
  }

  void heading(String s) {
    gap(content, 17);
    full(content, text(s, 21, TEXT, true));
    gap(content, 12);
  }

  void note(String s) {
    gap(content, 10);
    full(content, text(s, 14, MUTED, false));
  }

  void line(LinearLayout host) {
    View v = new View(this);
    v.setBackgroundColor(LINE);
    full(host, v).getLayoutParams().height = dp(1);
  }

  void info(String title, String message) {
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(message)
        .setPositiveButton("Понятно", null)
        .show();
  }

  void confirm(String title, String message, String yes, Runnable action) {
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(message)
        .setNegativeButton("Отмена", null)
        .setPositiveButton(yes, (dialog, which) -> action.run())
        .show();
  }

  void toast(String msg) {
    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
  }

  @Override
  protected void onCreate(Bundle b) {
    super.onCreate(b);
    density = getResources().getDisplayMetrics().density;
    root = vertical();
    root.setBackgroundColor(BG);
    if (Build.VERSION.SDK_INT >= 30) {
      getWindow().setDecorFitsSystemWindows(false);
      root.setOnApplyWindowInsetsListener(
          (v, insets) -> {
            android.graphics.Insets sides =
                insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(sides.left, sides.top, sides.right, sides.bottom);
            return insets;
          });
    }
    bar = full(root, horizontal());
    pad(bar, 21, 9);
    bar.setMinimumHeight(dp(62));
    scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    scroll.setVerticalScrollBarEnabled(false);
    LinearLayout.LayoutParams params = lp(F, 0);
    params.weight = 1;
    root.addView(scroll, params);
    content = vertical();
    int safe = Math.max(20, (getResources().getConfiguration().screenWidthDp - 520) / 2);
    content.setPadding(dp(safe), dp(4), dp(safe), dp(20));
    scroll.addView(content, new ScrollView.LayoutParams(F, W));
    line(root);
    nav = full(root, horizontal());
    pad(nav, 8, 5);
    nav.setMinimumHeight(dp(68));
    setContentView(root);
  }
}
