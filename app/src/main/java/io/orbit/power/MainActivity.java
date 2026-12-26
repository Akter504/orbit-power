package io.orbit.power;

import static io.orbit.power.Art.*;

import android.Manifest;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.InputFilter;
import android.view.*;
import android.widget.*;
import io.orbit.power.protocol.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Orbit has no network or background service. One active peripheral at a time. */
public final class MainActivity extends Ui implements BleClient.Listener {
  private static final String[] TITLES = {"Обзор", "История", "Устройства"};
  private static final String[] ICONS = {"overview", "history", "devices"};
  private static final String[] MODES = {
    "Ожидание", "Заряжается", "Отдаёт заряд", "Заряжен", "Сквозная зарядка"
  };
  private static final Locale RU = new Locale("ru");
  private static final String SAMPLE =
      "AA 87 01 01 3A 00 01 02 32 00 02 01 00 03 02 00 00 04 02 00 "
          + "00 29 01 00 35 01 02 06 02 3C 00 07 02 3C 00 09 1B 02 00 00 "
          + "00 00 00 00 00 00 01 00 00 00 00 00 00 00 00 03 00 00 00 00 "
          + "00 00 00 00 0C 8F";
  private SharedPreferences prefs;
  private BleClient ble;
  private History history;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final Map<String, Double> values = new HashMap<>();
  private final Map<String, Long> stamps = new HashMap<>();
  private final Map<String, String> nearby = new LinkedHashMap<>();
  private List<Port> ports;
  private Decoder decoder;
  private int page, packets, incoming, series;
  private long received, lastSample, lastRender, portStamp;
  private String selected = "", state = "idle", detail = "", raw = "", lastChunk = "";
  private boolean foreground, demo, paused, denied, historyError, redrawPending;
  private Runnable pending;
  private int historyGeneration;
  private LinearLayout historyTarget;
  private static final char[] HEX = "0123456789ABCDEF".toCharArray();

  private static String key(Profile p, String address) {
    return p.id() + "|" + address;
  }

  private String address(String k) {
    return k.substring(k.indexOf('|') + 1);
  }

  private Profile profile(String k) {
    int pos = k.indexOf('|');
    return pos > 0 ? Profiles.byId(k.substring(0, pos)) : null;
  }

  private Set<String> saved() {
    return new TreeSet<>(prefs.getStringSet("known", Collections.emptySet()));
  }

  private String name(String k) {
    Profile p = profile(k);
    return prefs.getString("alias." + k, p == null ? "Пауэрбанк" : p.name());
  }

  private void remember() {
    if (profile(selected) == null) return;
    Set<String> keys = saved();
    keys.add(selected);
    prefs.edit().putStringSet("known", keys).putString("last", selected).apply();
  }

  private void restore() {
    selected = prefs.getString("last", "");
    if (profile(selected) == null) selected = "";
  }

  private void resetSamples() {
    decoder = null;
    values.clear();
    stamps.clear();
    ports = null;
    raw = lastChunk = "";
    received = lastSample = portStamp = 0;
    packets = incoming = 0;
  }

  private boolean busy() {
    return state.equals("connecting") || state.equals("subscribing") || state.equals("retry");
  }

  private boolean ready() {
    return state.equals("ready");
  }

  private boolean scanning() {
    return state.equals("scanning");
  }

  private boolean auto() {
    return prefs.getBoolean("auto", true);
  }

  @Override
  protected void onCreate(Bundle b) {
    super.onCreate(b);
    prefs = getSharedPreferences("orbit", MODE_PRIVATE);
    history =
        new History(
            this,
            () -> {
              if (!historyError) {
                historyError = true;
                toast("История недоступна. Телеметрия продолжает работать.");
                if (page == 1) render(false);
              }
            });
    ble = new BleClient(this, this);
    restore();
    if (b != null) {
      page = b.getInt("page", 0);
      paused = b.getBoolean("paused");
      if (b.getBoolean("demo")) {
        demo = true;
        loadDemo();
      }
    }
    render(true);
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putInt("page", page);
    b.putBoolean("demo", demo);
    b.putBoolean("paused", paused);
  }

  @Override
  protected void onStart() {
    super.onStart();
    foreground = true;
    if (hasPermission()) denied = false;
    if (!demo
        && !paused
        && auto()
        && hasPermission()
        && pending == null
        && selected.length() > 0
        && saved().contains(selected)) {
      ble.connect(address(selected), profile(selected));
    } else render(false);
  }

  @Override
  protected void onStop() {
    foreground = false;
    if (!demo) {
      ble.stop();
      resetSamples();
      nearby.clear();
    }
    super.onStop();
  }

  @Override
  protected void onDestroy() {
    ble.close();
    ui.removeCallbacksAndMessages(null);
    history.finish();
    super.onDestroy();
  }

  @Override
  public void onBackPressed() {
    if (page != 0) go(0);
    else if (demo) exitDemo();
    else super.onBackPressed();
  }

  private String[] required() {
    if (Build.VERSION.SDK_INT >= 31)
      return new String[] {
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT
      };
    return new String[] {Manifest.permission.ACCESS_FINE_LOCATION};
  }

  private boolean hasPermission() {
    for (String p : required())
      if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
    return true;
  }

  private void authorized(Runnable task) {
    if (hasPermission()) {
      denied = false;
      task.run();
    } else if (pending == null) {
      pending = task;
      requestPermissions(required(), 17);
    }
  }

  @Override
  public void onRequestPermissionsResult(int code, String[] perms, int[] result) {
    super.onRequestPermissionsResult(code, perms, result);
    if (code != 17) return;
    Runnable action = pending;
    pending = null;
    denied = !hasPermission();
    if (!denied) {
      if (action != null) action.run();
      else scan();
    } else {
      page = 2;
      onStatus(
          "error",
          Build.VERSION.SDK_INT >= 31
              ? "Разреши доступ к устройствам поблизости для поиска и подключения."
              : "На Android 8–11 для поиска по Bluetooth нужен доступ к местоположению.");
    }
  }

  private void settings() {
    Intent intent =
        denied
            ? new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()))
            : new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
    try {
      startActivity(intent);
    } catch (ActivityNotFoundException e) {
      toast("Открой системные настройки телефона.");
    }
  }

  private void scan() {
    authorized(
        () -> {
          if (demo) {
            demo = false;
            restore();
          }
          paused = true;
          resetSamples();
          nearby.clear();
          page = 2;
          ble.scan();
          scroll.scrollTo(0, 0);
        });
  }

  private void connect(String id) {
    if (profile(id) == null) return;
    authorized(
        () -> {
          demo = false;
          paused = false;
          selected = id;
          nearby.clear();
          resetSamples();
          page = 0;
          scroll.scrollTo(0, 0);
          ble.connect(address(id), profile(id));
        });
  }

  private void stop() {
    paused = true;
    resetSamples();
    ble.stop();
  }

  @Override
  public void onStatus(String code, String message) {
    state = code;
    detail = message;
    if (state.equals("connecting") && profile(selected) != null) {
      resetSamples();
      decoder = profile(selected).newDecoder();
    } else if (ready()) remember();
    else if (state.equals("retry") || state.equals("off") || state.equals("error")) resetSamples();
    if (foreground) render(false);
  }

  @Override
  public void onFound(String n, String mac, int rssi, boolean bonded) {
    Profile p = Profiles.match(n);
    if (p == null) return;
    String id = key(p, mac);
    boolean fresh = !nearby.containsKey(id);
    nearby.put(
        id,
        rssi == BleClient.NO_RSSI
            ? "Сопряжено ранее"
            : (bonded ? "Сопряжено  ·  " : "") + rssi + " дБм");
    if (page == 2) {
      if (fresh) render(false);
      else refreshSoon();
    }
  }

  @Override
  public void onBytes(byte[] bytes) {
    if (demo || decoder == null || !foreground) return;
    incoming++;
    StringBuilder h = new StringBuilder();
    for (int i = 0; i < Math.min(256, bytes.length); i++) {
      int b = bytes[i] & 255;
      h.append(HEX[b >> 4]).append(HEX[b & 15]).append(' ');
    }
    lastChunk = h.toString().trim();
    for (Readout r : decoder.accept(bytes)) merge(r);
    if (page == 0) refreshSoon();
  }

  private void merge(Readout r) {
    received = System.currentTimeMillis();
    packets++;
    raw = r.hex;
    values.putAll(r.values);
    for (String k : r.values.keySet()) stamps.put(k, received);
    if (r.ports != null) {
      ports = new ArrayList<>(r.ports);
      ports.sort((a, b) -> Integer.compare(a.id, b.id));
      portStamp = received;
    }
    if (!demo
        && received - lastSample >= 5000
        && (r.values.containsKey("soc")
            || r.values.containsKey("totalInputPower")
            || r.values.containsKey("totalOutputPower"))) {
      lastSample = received;
      history.save(
          selected,
          new History.Row(received, val("soc"), val("totalInputPower"), val("totalOutputPower")));
      if (page == 1 && historyTarget != null) updateHistory(historyTarget);
    }
  }

  private void refreshSoon() {
    if (redrawPending) return;
    redrawPending = true;
    ui.postDelayed(
        () -> {
          redrawPending = false;
          if (foreground && (page == 0 || scanning())) render(false);
        },
        Math.max(0, lastRender + 1000 - SystemClock.elapsedRealtime()));
  }

  private void loadDemo() {
    resetSamples();
    state = "idle";
    detail = "";
    decoder = Profiles.byId("pb610").newDecoder();
    String[] parts = SAMPLE.split(" ");
    byte[] buf = new byte[parts.length];
    for (int i = 0; i < parts.length; i++) buf[i] = (byte) Integer.parseInt(parts[i], 16);
    for (Readout r : decoder.accept(buf)) merge(r);
  }

  private void enterDemo() {
    if (busy() || ready()) return;
    if (scanning()) stop();
    demo = true;
    loadDemo();
    go(0);
  }

  private void exitDemo() {
    demo = false;
    resetSamples();
    restore();
    go(0);
  }

  private void go(int target) {
    if (scanning() && target != 2) {
      ble.stop();
      nearby.clear();
    }
    page = target;
    render(true);
  }

  private void render(boolean top) {
    lastRender = SystemClock.elapsedRealtime();
    historyGeneration++;
    historyTarget = null;
    bar.removeAllViews();
    content.removeAllViews();
    nav.removeAllViews();
    add(bar, new Art(this, "logo", GREEN), 31, 31);
    gap(bar, 8);
    TextView title = flex(bar, text("Orbit", 25, TEXT, true));
    title.setLetterSpacing(-.035f);
    if (demo) {
      TextView end = link("Выйти из демо", GREEN, this::exitDemo);
      add(bar, end, W, W);
    } else {
      Art help = add(bar, new Art(this, "info", MUTED), 44, 44);
      help.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
      help.setContentDescription("Как подключиться");
      click(help, 0, 20, 0, this::help);
      pad(help, 10, 10);
    }
    for (int i = 0; i < TITLES.length; i++) {
      int index = i;
      int color = i == page ? GREEN : MUTED;
      LinearLayout button = flex(nav, vertical());
      button.setGravity(Gravity.CENTER);
      button.setMinimumHeight(dp(56));
      click(button, 0, 18, 0, () -> go(index));
      button.setSelected(i == page);
      add(button, new Art(this, ICONS[i], color), 24, 24);
      gap(button, 4);
      full(button, centered(TITLES[i], 12, color, i == page));
    }
    if (page == 0) overview();
    else if (page == 1) historyPage();
    else devices();
    if (top) scroll.scrollTo(0, 0);
  }

  private void help() {
    info(
        "Подключение к Orbit",
        "1. В nRF Connect нажми DISCONNECT и закрой его. Закрой и UgreenConnect.\n\n"
            + "2. На PB610 открой экран Bluetooth и дважды нажми боковую кнопку. Когда значок"
            + " мигает, запусти поиск и выбери свой пауэрбанк.\n\n"
            + "3. Если поиск не помог, в разделе «Устройства» можно ввести Bluetooth-адрес из nRF"
            + " Connect.\n\n"
            + "Orbit слушает уведомления только при открытом приложении. Если значений нет,"
            + " подключи обычную нагрузку к пауэрбанку, чтобы состояние изменилось.\n\n"
            + "Версия 0.1.2  ·  Профили: "
            + models()
            + ".\nНезависимое приложение без доступа к интернету.");
  }

  private String models() {
    List<String> names = new ArrayList<>();
    for (Profile p : Profiles.all()) names.add(p.name());
    return String.join(", ", names);
  }

  private void overview() {
    if (demo || ready() || busy() || !selected.isEmpty()) {
      dashboard();
      return;
    }
    grow(content);
    int height = getResources().getConfiguration().screenHeightDp;
    add(content, new Art(this, "hero", GREEN), F, Math.min(282, Math.max(190, height / 3)));
    gap(content, 20);
    TextView head = full(content, centered("Твой пауэрбанк", 31, TEXT, true));
    head.setLetterSpacing(-.03f);
    gap(content, 13);
    TextView t =
        full(
            content,
            centered(
                "Закрой nRF Connect. На экране Bluetooth пауэрбанка дважды нажми кнопку, чтобы"
                    + " значок начал мигать.",
                16,
                MUTED,
                false));
    t.setLineSpacing(dp(5), 1);
    pad(t, 8, 0);
    gap(content, 28);
    full(content, action("Найти устройство", "bluetooth", true, this::scan));
    gap(content, 6);
    full(content, link("Посмотреть демо", GREEN, this::enterDemo));
    grow(content);
    gap(content, 12);
    full(content, centered("Поддерживается " + models(), 13, MUTED, false));
  }

  private double val(String k) {
    return values.getOrDefault(k, Double.NaN);
  }

  private String fmt(double v, int places) {
    if (Double.isNaN(v)) return "—";
    return String.format(RU, "%." + places + "f", v);
  }

  private String measurement(String key, int digits, String unit) {
    return values.containsKey(key) ? fmt(val(key), digits) + " " + unit : "—";
  }

  private String clock(long t) {
    return new SimpleDateFormat("HH:mm:ss", RU).format(new Date(t));
  }

  private String stamp(String k) {
    return !demo && stamps.containsKey(k) ? clock(stamps.get(k)) : "";
  }

  private String statusName() {
    if (demo) return "Демо";
    if (ready()) return "Подключён";
    if (busy()) return "Подключение";
    if (state.equals("off")) return "Bluetooth выкл.";
    return "Нет связи";
  }

  private String mode() {
    if (!values.containsKey("chargeState")) return received == 0 ? "Ждём данные" : "Заряд";
    return MODES[values.get("chargeState").intValue()];
  }

  private void dashboard() {
    LinearLayout row = full(content, horizontal());
    pad(row, 0, 4);
    TextView title = flex(row, text(demo ? "UGREEN PB610" : name(selected), 20, TEXT, true));
    title.setMaxLines(2);
    title.setEllipsize(android.text.TextUtils.TruncateAt.END);
    gap(row, 7);
    int tint = demo ? BLUE : ready() ? GREEN : AMBER;
    TextView label = add(row, centered(statusName(), 12, tint, true), W, W);
    label.setBackground(bg((tint & 0x00ffffff) | 0x18000000, 12, 0));
    pad(label, 10, 6);
    if (!demo && !ready()) {
      boolean failed = state.equals("error");
      gap(content, failed ? 10 : 25);
      add(content, new Art(this, "hero", GREEN), F, failed ? 145 : 206);
      gap(content, 12);
      full(content, centered(detail.isEmpty() ? "Нет подключения" : detail, 17, TEXT, true));
      if (failed && detail.contains("код 19")) {
        gap(content, 10);
        full(
            content,
            centered(
                "Включи сопряжение на PB610 ещё раз. Нажми «Подключить», пока мигает значок"
                    + " Bluetooth.",
                15,
                MUTED,
                false));
      }
      gap(content, 18);
      if (busy()) full(content, action("Отменить", null, false, this::stop));
      else {
        if (state.equals("off") || denied)
          full(content, action("Открыть настройки", null, true, this::settings));
        else full(content, action("Подключить", "bluetooth", true, () -> connect(selected)));
        if (!ble.connectionLog().isEmpty()) {
          gap(content, 10);
          full(content, action("Журнал связи", "info", false, this::showConnectionLog));
        }
        full(content, link("Выбрать устройство", GREEN, () -> go(2)));
      }
      return;
    }
    Art dial = add(content, new Art(this, "dial", GREEN), F, 249);
    dial.charge = values.getOrDefault("soc", -1d);
    dial.subtitle = mode();
    if (values.containsKey("soc") && val("soc") != Math.floor(val("soc")))
      dial.subtitle = fmt(val("soc"), 2) + "%  ·  " + dial.subtitle;
    dial.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
    dial.setContentDescription(measurement("soc", 2, "%") + ", " + mode());
    String updated =
        demo
            ? "Тестовый пакет PB610  ·  без Bluetooth"
            : received == 0
                ? "Подписка включена  ·  ждём телеметрию"
                : "Последний пакет в " + clock(received);
    full(content, centered(updated, 13, MUTED, false));
    gap(content, 16);
    if (!demo && received == 0) {
      LinearLayout wait = full(content, box());
      full(
          wait,
          text(
              incoming > 0 ? "Получены данные без показаний" : "Пока нет показаний",
              17,
              TEXT,
              true));
      gap(wait, 8);
      full(
          wait,
          text(
              "PB610 может отправлять данные только при изменениях. Попробуй подключить телефон к"
                  + " пауэрбанку для зарядки.",
              15,
              MUTED,
              false));
      if (incoming > 0) {
        gap(wait, 6);
        full(wait, text("Получено уведомлений: " + incoming, 13, BLUE, false));
      }
    } else {
      LinearLayout watts = full(content, horizontal());
      power(watts, "Вход", "in", GREEN, "totalInputPower");
      gap(watts, 10);
      power(watts, "Выход", "out", BLUE, "totalOutputPower");
      if (ports != null && !ports.isEmpty()) {
        heading("Порты");
        LinearLayout list = full(content, box());
        pad(list, 16, 3);
        for (int i = 0; i < ports.size(); i++) {
          if (i > 0) line(list);
          Port port = ports.get(i);
          LinearLayout portRow = full(list, horizontal());
          pad(portRow, 0, 14);
          add(portRow, new Art(this, "jack", port.state == 0 ? MUTED : GREEN), 23, 23);
          gap(portRow, 12);
          LinearLayout left = flex(portRow, vertical());
          if (!demo) click(portRow, 0, 10, 0, () -> editPortName(port.id));
          full(left, text(portLabel(port.id), 16, TEXT, true));
          String dir =
              port.state == 0
                  ? "Свободен"
                  : port.state == 1
                      ? "Выход"
                      : port.state == 2 ? "Вход" : port.state == 3 ? "Ошибка" : "Нет данных";
          gap(left, 3);
          full(
              left,
              text(
                  dir
                      + (port.state == 1 || port.state == 2
                          ? "  ·  " + fmt(port.volts, 2) + " В  ·  " + fmt(port.amps, 2) + " А"
                          : ""),
                  13,
                  port.state == 3 ? AMBER : MUTED,
                  false));
          add(
              portRow,
              text(fmt(port.watts, 1) + " Вт", 17, port.state == 0 ? MUTED : TEXT, true),
              W,
              W);
        }
        if (!demo) note(clock(portStamp) + "  ·  Нажми на порт, чтобы назвать его");
      }
      heading("Аккумулятор");
      LinearLayout data = full(content, box());
      pad(data, 16, 6);
      metric(data, "Заряд", "soc", 2, "%");
      if (values.containsKey("cellCycleCount")) metric(data, "Циклы", "cellCycleCount", 0, "");
      if (values.containsKey("cellMaxTemp"))
        metric(data, "Макс. по элементам", "cellMaxTemp", 0, "°C");
      for (int i = 1; i <= 16; i++)
        if (values.containsKey("cell" + i + "Voltage"))
          metric(data, "Элемент " + i, "cell" + i + "Voltage", 3, "В");
      if (values.containsKey("cellDeltaMv"))
        metric(data, "Разница напряжений", "cellDeltaMv", 0, "мВ");
      if (values.containsKey("cellSumV")) metric(data, "Сумма по элементам", "cellSumV", 3, "В");
      if (values.containsKey("operatingMode")) {
        String[] modes = {"Защита от холода", "Холодный", "Оптимальный", "Нагрев", "Термозащита"};
        line(data);
        LinearLayout item = full(data, horizontal());
        pad(item, 0, 12);
        flex(item, text("Режим", 15, MUTED, false));
        add(item, text(modes[(int) val("operatingMode")], 15, TEXT, true), W, W);
      }
      if (!values.containsKey("cellCycleCount")) metric(data, "Циклы", "cellCycleCount", 0, "");
      metric(data, "Температура", "temperature", 0, "°C");
      metric(data, "Здоровье", "cellHealth", 0, "%");
      metric(data, "Остаток", "remainCapacity", 0, "мА·ч");
      if (values.containsKey("batteryTotalVoltage") || !values.containsKey("cellSumV"))
        metric(data, "Напряжение батареи", "batteryTotalVoltage", 3, "В");
      metric(data, "Ток батареи", "batteryCurrent", 3, "А");
      if (values.containsKey("totalChargeCapacity"))
        metric(data, "Заряжено всего", "totalChargeCapacity", 0, "мА·ч");
      if (values.containsKey("totalDischargeCapacity"))
        metric(data, "Отдано всего", "totalDischargeCapacity", 0, "мА·ч");
      note("Прочерк означает, что пауэрбанк не передал значение в этом сеансе.");
    }
    gap(content, 12);
    full(content, action("Диагностика связи", "info", false, this::diagnostics));
    if (!demo) {
      full(content, link("Журнал связи", GREEN, this::showConnectionLog));
      full(content, link("Отключиться", MUTED, this::stop));
    }
  }

  private String portLabel(int portId) {
    Profile model = demo ? Profiles.byId("pb610") : profile(selected);
    String label =
        model != null && model.hasBuiltInCableAt(portId) ? "Встроенный кабель" : "Порт " + portId;
    if (demo) return label;
    return prefs.getString("port." + selected + "." + portId, label);
  }

  private void editPortName(int portId) {
    String key = "port." + selected + "." + portId;
    LinearLayout body = vertical();
    pad(body, 20, 6);
    EditText input = full(body, new EditText(this));
    input.setSingleLine(true);
    input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(26)});
    input.setText(portLabel(portId));
    input.selectAll();
    full(body, text("Имя сохранится только для этого пауэрбанка в Orbit.", 14, MUTED, false));
    new AlertDialog.Builder(this)
        .setTitle("Порт " + portId)
        .setView(body)
        .setPositiveButton(
            "Сохранить",
            (dialog, which) -> {
              String name = input.getText().toString().trim();
              prefs.edit().putString(key, name.isEmpty() ? null : name).apply();
              render(false);
            })
        .setNegativeButton("Отмена", null)
        .setNeutralButton(
            "Сбросить",
            (dialog, which) -> {
              prefs.edit().remove(key).apply();
              render(false);
            })
        .show();
  }

  private void metric(LinearLayout l, String title, String k, int digits, String unit) {
    if (l.getChildCount() > 0) line(l);
    LinearLayout item = full(l, horizontal());
    pad(item, 0, 12);
    LinearLayout left = flex(item, vertical());
    full(left, text(title, 15, MUTED, false));
    if (!stamp(k).isEmpty()) full(left, text(stamp(k), 11, MUTED, false));
    gap(item, 4);
    add(item, text(measurement(k, digits, unit).trim(), 16, TEXT, true), W, W);
  }

  private void power(LinearLayout l, String label, String icon, int tint, String key) {
    LinearLayout card = flex(l, box());
    pad(card, 15, 14);
    LinearLayout row = full(card, horizontal());
    add(row, new Art(this, icon, tint), 19, 19);
    gap(row, 5);
    flex(row, text(label, 14, MUTED, true));
    gap(card, 8);
    full(card, text(measurement(key, 1, "Вт"), 25, TEXT, true));
    if (!demo) {
      gap(card, 4);
      full(card, text(stamp(key).isEmpty() ? "Нет данных" : stamp(key), 12, MUTED, false));
    }
  }

  private void showConnectionLog() {
    String report = "Orbit 0.1.2 · Android " + Build.VERSION.RELEASE + "\n" + ble.connectionLog();
    new AlertDialog.Builder(this)
        .setTitle("Журнал связи")
        .setMessage(report)
        .setPositiveButton("Закрыть", null)
        .setNeutralButton(
            "Копировать",
            (d, w) -> {
              copyPrivate("Orbit BLE", report);
              toast("Журнал скопирован");
            })
        .show();
  }

  private String shortAddress(String key) {
    return DevicePrivacy.mask(address(key));
  }

  private void copyPrivate(String label, String data) {
    ClipData clip = ClipData.newPlainText(label, data);
    PersistableBundle extras = new PersistableBundle();
    extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
    clip.getDescription().setExtras(extras);
    getSystemService(ClipboardManager.class).setPrimaryClip(clip);
  }

  private void diagnostics() {
    Profile p = demo ? Profiles.byId("pb610") : profile(selected);
    if (p == null) return;
    boolean decoded = !raw.isEmpty();
    String message =
        (demo ? "Демо · тестовый пакет" : statusName() + " · " + shortAddress(selected))
            + "\nСервис "
            + p.service().toString().substring(4, 8).toUpperCase(Locale.ROOT)
            + "  ·  канал "
            + p.characteristic().toString().substring(4, 8).toUpperCase(Locale.ROOT)
            + "\nУведомления: "
            + (demo ? "—" : incoming)
            + "  ·  разобрано: "
            + packets
            + (raw.isEmpty() && lastChunk.isEmpty()
                ? "\n\nНет входящих данных. Проверь подключение."
                : "\n\nСодержимое пакета скрыто.");
    AlertDialog.Builder b =
        new AlertDialog.Builder(this)
            .setTitle("Диагностика")
            .setMessage(message)
            .setPositiveButton("Закрыть", null);
    String data = raw.isEmpty() ? lastChunk : raw;
    if (!data.isEmpty())
      b.setNeutralButton(
          "Показать HEX",
          (d, w) -> new AlertDialog.Builder(this)
              .setTitle(decoded ? "Проверенный пакет" : "Уведомление без разбора")
              .setMessage("Перед отправкой проверь данные устройства.\n\n" + data)
              .setPositiveButton("Закрыть", null)
              .setNeutralButton("Копировать HEX", (dialog, button) -> {
                copyPrivate("Orbit", data);
                toast("Пакет скопирован");
              })
              .show());
    b.show();
  }

  private void devices() {
    heading("Устройства");
    if (busy() || ready()) {
      LinearLayout live = full(content, box());
      full(live, text(name(selected), 19, TEXT, true));
      gap(live, 4);
      full(live, text(statusName() + "  ·  " + shortAddress(selected), 14, GREEN, false));
      gap(live, 8);
      full(live, link("Отключиться", TEXT, this::stop));
      note("Для поиска другого устройства отключись от текущего.");
    } else {
      if (scanning()) {
        LinearLayout status = full(content, horizontal());
        add(status, new ProgressBar(this), 28, 28);
        gap(status, 12);
        flex(status, text("Ищем поблизости…", 18, TEXT, true));
        add(status, link("Стоп", GREEN, this::stop), W, W);
      } else full(content, action("Найти устройство", "search", true, this::scan));
      if (!detail.isEmpty() && !state.equals("idle")) note(detail);
      if ((denied || state.equals("off")) && !demo)
        full(content, link("Открыть настройки", GREEN, this::settings));
      if (!nearby.isEmpty()) {
        heading("Результаты поиска");
        for (String id : nearby.keySet()) deviceRow(id, nearby.get(id), () -> connect(id));
      }
      full(content, link("Подключить по адресу", GREEN, this::addressDialog));
    }
    if (!demo && !ble.connectionLog().isEmpty())
      full(content, link("Журнал связи", GREEN, this::showConnectionLog));
    Set<String> keys = saved();
    if (!keys.isEmpty()) {
      heading("Мои пауэрбанки");
      for (String id : keys)
        if (profile(id) != null)
          deviceRow(
              id, id.equals(selected) && ready() ? "Подключён" : "Сохранён", () -> deviceMenu(id));
    }
    gap(content, 16);
    LinearLayout opt = full(content, box());
    pad(opt, 16, 14);
    LinearLayout row = full(opt, horizontal());
    flex(row, text("Автоподключение", 16, TEXT, true));
    Switch sw = add(row, new Switch(this), W, W);
    sw.setChecked(auto());
    sw.setContentDescription("Автоподключение");
    sw.setOnCheckedChangeListener(
        (btn, isOn) -> {
          prefs.edit().putBoolean("auto", isOn).apply();
          paused = !isOn;
        });
    gap(opt, 7);
    full(
        opt,
        text(
            "При открытии Orbit подключится к последнему сохранённому устройству.",
            14,
            MUTED,
            false));
    note("Поддерживается " + models() + ". Соединение работает, пока приложение на экране.");
    if (!demo && !busy() && !ready() && !scanning())
      full(content, link("Посмотреть демо", GREEN, this::enterDemo));
  }

  private void deviceRow(String k, String detail, Runnable action) {
    LinearLayout r = full(content, horizontal());
    click(r, CARD, 18, 0, action);
    pad(r, 16, 16);
    add(r, new Art(this, "devices", GREEN), 26, 26);
    gap(r, 12);
    LinearLayout lines = flex(r, vertical());
    full(lines, text(name(k), 17, TEXT, true));
    gap(lines, 4);
    full(lines, text(shortAddress(k), 14, MUTED, false));
    gap(lines, 5);
    full(lines, text(detail, 13, BLUE, false));
    add(r, new Art(this, "arrow", MUTED), 21, 21);
    gap(content, 9);
  }

  private void deviceMenu(String id) {
    boolean active = id.equals(selected) && (ready() || busy());
    new AlertDialog.Builder(this)
        .setTitle(name(id))
        .setItems(
            new String[] {
              active ? "Открыть обзор" : "Подключить",
              "Открыть историю",
              "Переименовать",
              "Забыть в Orbit"
            },
            (dialog, w) -> {
              if (w == 0) {
                if (active) go(0);
                else connect(id);
              }
              if (w == 1) {
                if (!id.equals(selected) || demo) {
                  stop();
                  demo = false;
                  selected = id;
                }
                go(1);
              }
              if (w == 2) rename(id);
              if (w == 3)
                confirm(
                    "Забыть устройство?",
                    "История этого пауэрбанка в Orbit будет удалена. Системное сопряжение"
                        + " сохранится.",
                    "Забыть",
                    () -> forget(id));
            })
        .show();
  }

  private void rename(String id) {
    EditText edit = new EditText(this);
    edit.setSingleLine(true);
    edit.setFilters(new InputFilter[] {new InputFilter.LengthFilter(32)});
    edit.setText(name(id));
    edit.selectAll();
    new AlertDialog.Builder(this)
        .setTitle("Название в Orbit")
        .setView(edit)
        .setNegativeButton("Отмена", null)
        .setPositiveButton(
            "Сохранить",
            (d, w) -> {
              String alias = edit.getText().toString().trim();
              prefs
                  .edit()
                  .putString("alias." + id, alias.length() == 0 ? profile(id).name() : alias)
                  .apply();
              render(false);
            })
        .show();
  }

  private void forget(String id) {
    if (selected.equals(id)) {
      stop();
      selected = "";
      demo = false;
    }
    Set<String> keys = saved();
    keys.remove(id);
    SharedPreferences.Editor e = prefs.edit().putStringSet("known", keys).remove("alias." + id);
    for (String k : prefs.getAll().keySet()) if (k.startsWith("port." + id + ".")) e.remove(k);
    if (id.equals(prefs.getString("last", "")))
      e.putString("last", keys.isEmpty() ? "" : keys.iterator().next());
    e.apply();
    history.clear(id);
    nearby.remove(id);
    if (selected.isEmpty()) restore();
    render(false);
  }

  private void addressDialog() {
    LinearLayout form = vertical();
    pad(form, 22, 6);
    full(
        form,
        text(
            "Введи адрес своего пауэрбанка из nRF Connect. Перед подключением нажми там"
                + " DISCONNECT.",
            15,
            MUTED,
            false));
    EditText input = full(form, new EditText(this));
    input.setSingleLine(true);
    input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
        | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
    input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    input.setHint("XX:XX:XX:XX:XX:XX");
    input.setTypeface(Typeface.MONOSPACE);
    input.setFilters(
        new InputFilter[] {new InputFilter.AllCaps(), new InputFilter.LengthFilter(32)});
    Spinner choose = full(form, new Spinner(this));
    List<String> names = new ArrayList<>();
    for (Profile p : Profiles.all()) names.add(p.name());
    choose.setAdapter(
        new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("Bluetooth-адрес")
            .setView(form)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Подключить", null)
            .create();
    dialog.show();
    dialog
        .getButton(AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(
            v -> {
              String a =
                  input.getText().toString().replaceAll("[-:\\s]", "").toUpperCase(Locale.ROOT);
              if (!a.matches("[0-9A-F]{12}")
                  || a.equals("000000000000")
                  || a.equals("FFFFFFFFFFFF")) {
                input.setError("Нужно 12 цифр или букв A–F");
                return;
              }
              String mac = a.replaceAll("(.{2})(?!$)", "$1:");
              String id = key(Profiles.all().get(choose.getSelectedItemPosition()), mac);
              dialog.dismiss();
              connect(id);
            });
  }

  private void historyPage() {
    heading("История");
    if (demo || selected.isEmpty()) {
      note(
          demo
              ? "Демонстрационные данные не сохраняются. Для записи истории подключи свой"
                  + " пауэрбанк."
              : "Здесь появятся графики заряда и мощности, когда пауэрбанк передаст первые"
                  + " показания.");
      gap(content, 22);
      full(content, action("К устройствам", "devices", true, () -> go(2)));
      return;
    }
    full(content, text(name(selected) + "  ·  " + shortAddress(selected), 14, MUTED, false));
    if (historyError) {
      note("Не удалось открыть историю. Проверь свободное место на телефоне.");
      return;
    }
    gap(content, 16);
    LinearLayout options = full(content, horizontal());
    options.setBackground(bg(CARD, 16, 0));
    pad(options, 4, 4);
    for (int i = 0; i < 2; i++) {
      int index = i;
      TextView t =
          flex(
              options,
              centered(i == 0 ? "Заряд, %" : "Мощность, Вт", 15, series == i ? BG : MUTED, true));
      click(
          t,
          series == i ? GREEN : 0,
          12,
          0,
          () -> {
            series = index;
            render(false);
          });
      t.setMinHeight(dp(44));
    }
    historyTarget = full(content, vertical());
    full(historyTarget, text("Загрузка замеров…", 14, MUTED, false));
    updateHistory(historyTarget);
  }

  private void updateHistory(LinearLayout target) {
    final int request = ++historyGeneration;
    history.load(
        selected,
        rows -> {
          if (request != historyGeneration || page != 1 || demo) return;
          target.removeAllViews();
          List<History.Row> filtered = new ArrayList<>();
          for (History.Row row : rows)
            if (series == 0
                ? !Double.isNaN(row.v[0])
                : (!Double.isNaN(row.v[1]) || !Double.isNaN(row.v[2]))) filtered.add(row);
          gap(target, 14);
          if (filtered.isEmpty()) {
            full(target, text("Пока нет значений для этого графика.", 16, TEXT, true));
          } else {
            LinearLayout graph = full(target, box());
            if (series == 1) {
              LinearLayout legend = full(graph, horizontal());
              add(legend, text("●  Вход", 14, GREEN, true), W, W);
              gap(legend, 18);
              add(legend, text("●  Выход", 14, BLUE, true), W, W);
              gap(graph, 16);
            }
            Art plot = add(graph, new Art(this, "plot", TEXT), F, 193);
            plot.series = series;
            plot.rows = filtered;
            gap(graph, 7);
            full(graph, text("Замеров: " + filtered.size(), 13, MUTED, false));
            gap(target, 20);
            full(target, text("Последние замеры", 19, TEXT, true));
            gap(target, 9);
            LinearLayout list = full(target, box());
            pad(list, 14, 4);
            for (int i = filtered.size() - 1; i >= Math.max(0, filtered.size() - 6); i--) {
              if (i != filtered.size() - 1) line(list);
              History.Row entry = filtered.get(i);
              LinearLayout item = full(list, horizontal());
              pad(item, 0, 12);
              flex(
                  item,
                  text(
                      new SimpleDateFormat("dd.MM   HH:mm:ss", RU).format(new Date(entry.t)),
                      13,
                      MUTED,
                      false));
              if (series == 0) add(item, text(fmt(entry.v[0], 2) + " %", 15, TEXT, true), W, W);
              else {
                add(item, text(fmt(entry.v[1], 1) + " Вт", 14, GREEN, true), W, W);
                gap(item, 10);
                add(item, text(fmt(entry.v[2], 1) + " Вт", 14, BLUE, true), W, W);
              }
            }
          }
          gap(target, 13);
          full(
              target,
              text(
                  "Orbit хранит на телефоне до 1 440 последних замеров для каждого устройства."
                      + " Запись идёт при получении данных, не чаще раза в 5 секунд.",
                  14,
                  MUTED,
                  false));
          if (!rows.isEmpty())
            full(
                target,
                link(
                    "Очистить историю",
                    AMBER,
                    () -> {
                      String id = selected;
                      confirm(
                          "Удалить замеры?",
                          name(id) + " · " + shortAddress(id) + "\nВосстановить историю не получится.",
                          "Удалить",
                          () -> {
                            history.clear(id);
                            render(false);
                          });
                    }));
        });
  }
}
