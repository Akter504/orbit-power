package io.orbit.power;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Small, locally drawn illustrations and controls. All coordinates in dp. */
final class Art extends View {
  static final int BG = 0xff0c1117,
      CARD = 0xff161e27,
      LINE = 0xff29343f,
      TEXT = 0xfff0f5f8,
      MUTED = 0xffa4b4c4,
      GREEN = 0xff72e8c1,
      BLUE = 0xff83bcff,
      AMBER = 0xffffbf71;
  final float density;
  final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
  final String type;
  final int tint;
  double charge = -1;
  String subtitle = "";
  List<History.Row> rows;
  int series;

  Art(Context c, String type, int color) {
    super(c);
    this.type = type;
    tint = color;
    density = getResources().getDisplayMetrics().density;
    p.setStrokeJoin(Paint.Join.ROUND);
    p.setStrokeCap(Paint.Cap.ROUND);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }

  void pen(int color, float width) {
    p.setShader(null);
    p.setColor(color);
    p.setStyle(width == 0 ? Paint.Style.FILL : Paint.Style.STROKE);
    p.setStrokeWidth(width);
  }

  void line(Canvas c, float... xy) {
    Path path = new Path();
    path.moveTo(xy[0], xy[1]);
    for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
    c.drawPath(path, p);
  }

  void label(
      Canvas c, String s, float x, float y, float size, int color, Paint.Align a, boolean medium) {
    pen(color, 0);
    p.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
    p.setTextAlign(a);
    p.setTextSize(size);
    c.drawText(s, x, y, p);
  }

  void bolt(Canvas c, float x, float y, float scale, int color) {
    c.save();
    c.translate(x, y);
    c.scale(scale, scale);
    pen(color, 0);
    line(c, 2, -11, -8, 1, -1, 1, -3, 11, 8, -2, 1, -2, 2, -11);
    c.restore();
  }

  @Override
  protected void onDraw(Canvas c) {
    super.onDraw(c);
    float w = getWidth() / density, h = getHeight() / density;
    c.save();
    c.scale(density, density);
    if ("info".equals(type) && w >= 40 && h >= 40) {
      c.translate(10, 10);
      w -= 20;
      h -= 20;
    }
    switch (type) {
      case "hero":
        fit(c, w, h, 330, 240);
        hero(c);
        break;
      case "dial":
        fit(c, w, h, 320, 242);
        dial(c);
        break;
      case "plot":
        plot(c, w, h);
        break;
      default:
        fit(c, w, h, 24, 24);
        icon(c);
    }
    c.restore();
  }

  void fit(Canvas c, float w, float h, float a, float b) {
    float s = Math.min(w / a, h / b);
    c.translate((w - s * a) / 2, (h - s * b) / 2);
    c.scale(s, s);
  }

  void icon(Canvas c) {
    pen(tint, 1.8f);
    switch (type) {
      case "logo":
        pen(tint, 2.1f);
        c.drawArc(2, 2, 22, 22, -16, 305, false, p);
        pen(tint, 0);
        c.drawCircle(19, 4.7f, 1.9f, p);
        bolt(c, 12, 12, .55f, TEXT);
        break;
      case "overview":
        c.drawArc(2, 3, 22, 23, 145, 250, false, p);
        line(c, 12, 13, 16, 8);
        pen(tint, 0);
        c.drawCircle(12, 13, 2, p);
        break;
      case "history":
        line(c, 3, 3, 3, 20, 22, 20);
        line(c, 7, 15, 11, 10, 15, 12, 21, 5);
        break;
      case "devices":
        c.drawRoundRect(4, 2, 19, 22, 4, 4, p);
        line(c, 9, 18, 14, 18);
        bolt(c, 11.5f, 10, .48f, tint);
        break;
      case "bluetooth":
        line(c, 5, 6, 18, 17, 11, 22, 11, 2, 18, 7, 5, 18);
        break;
      case "plus":
        line(c, 4, 12, 20, 12);
        line(c, 12, 4, 12, 20);
        break;
      case "search":
        c.drawCircle(10, 10, 7, p);
        line(c, 15, 15, 21, 21);
        break;
      case "info":
        c.drawCircle(12, 12, 9, p);
        line(c, 12, 11, 12, 16);
        pen(tint, 0);
        c.drawCircle(12, 7.5f, 1.15f, p);
        break;
      case "in":
      case "out":
        if (type.equals("in")) c.rotate(180, 12, 12);
        line(c, 5, 19, 18, 6);
        line(c, 6, 6, 18, 6, 18, 18);
        break;
      case "arrow":
        line(c, 9, 5, 16, 12, 9, 19);
        break;
      case "jack":
        c.drawRoundRect(2, 7, 22, 17, 5, 5, p);
        line(c, 9, 12, 15, 12);
        break;
      case "check":
        line(c, 4, 12, 10, 18, 21, 6);
        break;
      case "close":
        line(c, 6, 6, 18, 18);
        line(c, 18, 6, 6, 18);
        break;
    }
  }

  void hero(Canvas c) {
    c.translate(165, 122);
    pen(0xffffffff, 0);
    p.setShader(
        new RadialGradient(
            0,
            0,
            124,
            new int[] {0x6136d7a8, 0x1e1ea486, 0x001ea486},
            null,
            Shader.TileMode.CLAMP));
    c.drawCircle(0, 0, 124, p);
    for (int i = 0; i < 3; i++) {
      pen(0x304b9988 - i * 0x09000000, 1);
      c.drawCircle(0, 0, 85 + i * 16, p);
    }
    c.save();
    c.rotate(-24);
    pen(0x907dc7b6, 1.1f);
    c.drawOval(-146, -48, 146, 48, p);
    pen(GREEN, 0);
    c.drawCircle(133, -20, 4, p);
    pen(0x4165e4bd, 0);
    c.drawCircle(133, -20, 9, p);
    c.restore();
    c.save();
    c.rotate(14);
    pen(0xff080d12, 0);
    c.drawRoundRect(-51, -79, 57, 90, 20, 20, p);
    pen(0xff476372, 0);
    p.setShader(
        new LinearGradient(
            -56,
            -81,
            48,
            83,
            new int[] {0xffa2b7c1, 0xff556772, 0xff1a2731, 0xff405259},
            null,
            Shader.TileMode.CLAMP));
    c.drawRoundRect(-55, -86, 54, 86, 19, 19, p);
    pen(BG, 0);
    p.setShader(
        new LinearGradient(-49, -80, 47, 82, 0xff34434f, 0xff10171f, Shader.TileMode.CLAMP));
    c.drawRoundRect(-51, -84, 53, 81, 18, 18, p);
    pen(0x5070808a, 1);
    c.drawRoundRect(-50, -84, 53, 81, 18, 18, p);
    pen(0xff091016, 0);
    c.drawRoundRect(-41, -74, 43, 20, 12, 12, p);
    pen(0xff234641, 4);
    c.drawCircle(1, -27, 28, p);
    pen(GREEN, 4);
    c.drawArc(-27, -55, 29, 1, 31, 265, false, p);
    bolt(c, 1, -27, 1.15f, GREEN);
    pen(0xff718493, 0);
    c.drawRoundRect(53, -40, 57, -19, 2, 2, p);
    for (int i = 0; i < 4; i++) {
      pen(i < 3 ? GREEN : 0xff485c65, 0);
      c.drawCircle(-13 + i * 9, 61, 1.7f, p);
    }
    c.restore();
    c.save();
    c.rotate(-24);
    pen(0x98b1edda, 1);
    c.drawArc(-146, -48, 146, 48, 12, 156, false, p);
    pen(0xffccfaeb, 0);
    c.drawCircle(-118, 28.5f, 3.8f, p);
    c.restore();
    c.save();
    c.translate(49, 16);
    c.scale(1.9f, 1.9f);
    pen(0xff154037, 0);
    c.drawCircle(12, 12, 12, p);
    pen(0xff4cab94, .7f);
    c.drawCircle(12, 12, 11.8f, p);
    pen(GREEN, 1.5f);
    line(c, 8, 8, 16, 15, 11.5f, 19, 11.5f, 5, 16, 9, 8, 16);
    c.restore();
  }

  void dial(Canvas c) {
    final float x = 160, y = 123, r = 101;
    int accent = charge < 0 ? MUTED : charge <= 15 ? AMBER : GREEN;
    pen(TEXT, 0);
    p.setShader(new RadialGradient(x, y, 119, 0x222dd6a8, 0x0015ad9b, Shader.TileMode.CLAMP));
    c.drawCircle(x, y, 119, p);
    double value = Math.min(100, Math.max(0, charge));
    float angle = (float) (value * 2.8);
    for (int i = 0; i <= 70; i++) {
      double a = Math.toRadians(130 + i * 4);
      float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
      float len = i % 7 == 0 ? 7 : 3;
      pen(i * 4 < angle ? accent : 0xff394551, i % 7 == 0 ? 1.7f : 1.2f);
      c.drawLine(x + 111 * dx, y + 111 * dy, x + (111 + len) * dx, y + (111 + len) * dy, p);
    }
    pen(0xff28353e, 10);
    c.drawArc(x - r, y - r, x + r, y + r, 130, 280, false, p);
    if (value > 0) {
      pen(accent, 10);
      c.drawArc(x - r, y - r, x + r, y + r, 130, angle, false, p);
      double a = Math.toRadians(130 + angle);
      pen(TEXT, 0);
      c.drawCircle(x + r * (float) Math.cos(a), y + r * (float) Math.sin(a), 2.6f, p);
    }
    bolt(c, x, 70, .85f, accent);
    String val = charge < 0 ? "—" : String.valueOf((int) Math.floor(charge));
    float size = val.length() == 3 ? 59 : 70;
    p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    p.setTextSize(size);
    float len = p.measureText(val), left = x - (len + (charge >= 0 ? 27 : 0)) / 2;
    label(c, val, left, 145, size, TEXT, Paint.Align.LEFT, true);
    if (charge >= 0) label(c, "%", left + len + 3, 141, 25, accent, Paint.Align.LEFT, true);
    label(c, subtitle, x, 172, 14, MUTED, Paint.Align.CENTER, false);
    label(c, "0", 87, 228, 12, MUTED, Paint.Align.CENTER, false);
    label(c, "100", 233, 228, 12, MUTED, Paint.Align.CENTER, false);
  }

  void plot(Canvas c, float width, float height) {
    if (rows == null || rows.isEmpty()) return;
    float l = 35, r = width - 10, top = 13, b = height - 30;
    double max = series == 0 ? 100 : 10;
    if (series != 0)
      for (History.Row row : rows)
        for (int j = 1; j <= 2; j++)
          if (!Double.isNaN(row.v[j])) max = Math.max(max, Math.ceil(row.v[j] / 10) * 10);
    long first = rows.get(0).t, last = rows.get(rows.size() - 1).t;
    for (int i = 0; i < 5; i++) {
      float y = top + (b - top) * i / 4f;
      pen(LINE, 1);
      c.drawLine(l, y, r, y, p);
      label(
          c,
          String.format(
              new Locale("ru"), max * (4 - i) % 4 == 0 ? "%.0f" : "%.1f", max * (4 - i) / 4),
          l - 8,
          y + 4,
          11,
          MUTED,
          Paint.Align.RIGHT,
          false);
    }
    for (int j = series; j <= (series == 0 ? 0 : 2); j++) {
      int color = j == 2 ? BLUE : GREEN;
      float px = 0, py = 0;
      long prev = 0;
      for (History.Row row : rows) {
        if (Double.isNaN(row.v[j])) continue;
        float x = (last == first) ? (l + r) / 2 : l + (r - l) * (row.t - first) / (last - first);
        float y = b - (float) (Math.min(max, Math.max(0, row.v[j])) / max) * (b - top);
        if (prev > 0 && row.t - prev < 120000) {
          pen(color, 2);
          c.drawLine(px, py, x, y, p);
        }
        pen(color, 0);
        c.drawCircle(x, y, rows.size() < 20 ? 3.5f : 1.25f, p);
        px = x;
        py = y;
        prev = row.t;
      }
    }
    SimpleDateFormat fmt =
        new SimpleDateFormat(last - first > 86400000 ? "dd.MM HH:mm" : "HH:mm:ss", Locale.ROOT);
    if (last == first)
      label(
          c, fmt.format(new Date(last)), (r + l) / 2, b + 21, 11, MUTED, Paint.Align.CENTER, false);
    else {
      label(c, fmt.format(new Date(first)), l, b + 21, 11, MUTED, Paint.Align.LEFT, false);
      label(c, fmt.format(new Date(last)), r, b + 21, 11, MUTED, Paint.Align.RIGHT, false);
    }
  }
}
