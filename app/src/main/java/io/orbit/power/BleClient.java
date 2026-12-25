package io.orbit.power;

import android.annotation.SuppressLint;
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
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import io.orbit.power.protocol.Profile;
import io.orbit.power.protocol.Profiles;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Foreground session owned by the Activity. Public operations and listener callbacks run on the
 * main thread. The Activity requests runtime permissions. A connection only enables standard GATT
 * notifications. It never writes an application payload to the power bank.
 */
@SuppressLint("MissingPermission")
public final class BleClient {
  public interface Listener {
    void onStatus(String state, String detail);

    /** RSSI is 127 for a saved bond with no current advertising result. */
    void onFound(String name, String address, int rssi, boolean bonded);

    void onBytes(byte[] bytes);
  }

  public static final int NO_RSSI = 127;
  private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
  private static final int SCAN_MS = 15_000;
  private static final int CONNECT_MS = 15_000;
  private static final int MTU_MS = 3_000;
  private static final int SERVICES_MS = 12_000;
  private static final int SUBSCRIPTION_MS = 15_000;
  private static final int RETRY_MS = 2_500;
  private static final int STABLE_MS = 60_000;
  private static final int REQUEST_MTU = 247;

  private enum Phase {
    STOPPED,
    SCAN,
    LINK,
    MTU,
    SERVICES,
    SUBSCRIBE,
    READY,
    RETRY
  }

  private final Context context;
  private final Listener listener;
  private final BluetoothAdapter adapter;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Map<String, BluetoothDevice> seen = new HashMap<>();
  private final Map<String, Long> lastSeen = new HashMap<>();
  private Phase phase = Phase.STOPPED;
  private boolean closed;
  private BluetoothLeScanner scanner;
  private ScanCallback scanCallback;
  private BluetoothGatt link;
  private BluetoothDevice target;
  private Profile profile;
  private Runnable pending;
  private boolean didRetry;
  private long readySince;
  private boolean compatibility;
  private long traceStart;
  private int attempt, notifications;
  // No payloads, identifiers, address or user information in the connection trace.
  private final ArrayDeque<String> trace = new ArrayDeque<>();

  private void log(String event) {
    if (attempt == 0) return;
    if (trace.size() >= 30) trace.removeFirst();
    long elapsed = SystemClock.elapsedRealtime() - traceStart;
    trace.addLast(
        String.format(Locale.ROOT, "%d.%03d с  %s", elapsed / 1000, elapsed % 1000, event));
  }

  public String connectionLog() {
    return String.join("\n", trace);
  }

  private String step() {
    switch (phase) {
      case LINK:
        return "при подключении";
      case MTU:
        return "при согласовании размера пакета";
      case SERVICES:
        return "при поиске сервисов";
      case SUBSCRIBE:
        return "при включении уведомлений";
      case READY:
        return notifications == 0 ? "после подписки, до первых данных" : "после получения данных";
      default:
        return "во время подключения";
    }
  }

  public BleClient(Context context, Listener listener) {
    this.context = context.getApplicationContext();
    this.listener = listener;
    BluetoothManager manager = this.context.getSystemService(BluetoothManager.class);
    adapter = manager == null ? null : manager.getAdapter();
  }

  /** List known bonds and nearby supported models. Never connect on discovery. */
  public void scan() {
    if (closed) return;
    reset();
    seen.clear();
    lastSeen.clear();
    if (!available()) return;
    phase = Phase.SCAN;
    ScanCallback callback =
        new ScanCallback() {
          @Override
          public void onScanResult(int type, ScanResult result) {
            main.post(() -> report(this, result));
          }

          @Override
          public void onBatchScanResults(List<ScanResult> results) {
            main.post(
                () -> {
                  for (ScanResult result : results) report(this, result);
                });
          }

          @Override
          public void onScanFailed(int code) {
            main.post(
                () -> {
                  if (this != scanCallback) return;
                  finishScan("Поиск недоступен (код " + code + "). Повтори через 30 секунд.");
                });
          }
        };
    scanCallback = callback;
    status("scanning", "Включи сопряжение на пауэрбанке и поднеси его к телефону.");
    if (callback != scanCallback) return;
    try {
      for (BluetoothDevice device : adapter.getBondedDevices()) {
        String name = device.getName();
        if (name != null && Profiles.match(name) != null) {
          seen.put(device.getAddress(), device);
          listener.onFound(name, device.getAddress(), NO_RSSI, true);
          if (callback != scanCallback) return;
        }
      }
      scanner = adapter.getBluetoothLeScanner();
      if (scanner == null) {
        finishScan("Не удалось запустить поиск. Проверь Bluetooth.");
        return;
      }
      // Service UUID may appear only after connecting. Filter by model
      // locally so advertisements without service data also work.
      ScanSettings settings =
          new ScanSettings.Builder()
              .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
              .setReportDelay(0)
              .build();
      scanner.startScan(null, settings, callback);
      after(SCAN_MS, () -> finishScan("Устройств не видно. Проверь режим сопряжения."));
    } catch (SecurityException denied) {
      permissionError();
    } catch (RuntimeException unavailable) {
      finishScan("Не удалось запустить поиск. Проверь Bluetooth.");
    }
  }

  private void report(ScanCallback callback, ScanResult result) {
    if (callback != scanCallback || result == null || phase != Phase.SCAN) return;
    BluetoothDevice device = result.getDevice();
    if (device == null) return;
    try {
      ScanRecord record = result.getScanRecord();
      String name = record == null ? null : record.getDeviceName();
      if (name == null || name.trim().isEmpty()) name = device.getName();
      if (name == null || Profiles.match(name) == null) return;
      String address = device.getAddress();
      long now = SystemClock.elapsedRealtime();
      Long last = lastSeen.get(address);
      if (last != null && now - last < 1500) return;
      lastSeen.put(address, now);
      seen.put(address, device);
      listener.onFound(
          name, address, result.getRssi(), device.getBondState() == BluetoothDevice.BOND_BONDED);
    } catch (SecurityException denied) {
      permissionError();
    }
  }

  private void finishScan(String emptyReason) {
    if (phase != Phase.SCAN) return;
    reset();
    if (!available()) return;
    if (seen.isEmpty()) status("error", emptyReason);
    else status("idle", "Выбери пауэрбанк для подключения.");
  }

  /** Connect only to a selected/saved address, using that model's UUIDs. */
  public void connect(String address, Profile profile) {
    if (closed) return;
    reset();
    trace.clear();
    traceStart = SystemClock.elapsedRealtime();
    attempt = 0;
    compatibility = false;
    if (!available()) return;
    String mac = address == null ? "" : address.trim().toUpperCase(Locale.ROOT);
    if (profile == null || !BluetoothAdapter.checkBluetoothAddress(mac)) {
      status("error", "Выбери устройство из списка ещё раз.");
      return;
    }
    try {
      // Keep the address type from the scanner if available.
      target = seen.get(mac);
      if (target == null) target = adapter.getRemoteDevice(mac);
      this.profile = profile;
      didRetry = false;
      startLink();
    } catch (SecurityException denied) {
      permissionError();
    } catch (IllegalArgumentException invalid) {
      fail("Не удалось определить устройство. Повтори поиск.");
    }
  }

  private void startLink() {
    if (closed || target == null || !available()) return;
    phase = Phase.LINK;
    attempt++;
    notifications = 0;
    log("Попытка " + attempt + (compatibility ? " · без запроса MTU" : " · обычная"));
    try {
      log(
          target.getBondState() == BluetoothDevice.BOND_BONDED
              ? "Сопряжение сохранено"
              : "Нет сохранённого сопряжения");
      link = target.connectGatt(context, false, callbacks, BluetoothDevice.TRANSPORT_LE);
      if (link == null) {
        interrupted("Не удалось открыть соединение Bluetooth.");
        return;
      }
      after(
          CONNECT_MS,
          () -> interrupted("Пауэрбанк не отвечает. Закрой nRF Connect и включи сопряжение."));
      status("connecting", "Подключение к " + profile.name() + "…");
    } catch (SecurityException denied) {
      permissionError();
    } catch (RuntimeException unavailable) {
      interrupted("Не удалось открыть соединение Bluetooth.");
    }
  }

  private final BluetoothGattCallback callbacks =
      new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
          main.post(
              () -> {
                if (g != link) return;
                if (status != BluetoothGatt.GATT_SUCCESS
                    || state == BluetoothProfile.STATE_DISCONNECTED) {
                  log(
                      "Разрыв · код "
                          + status
                          + " · "
                          + step()
                          + " · уведомлений "
                          + notifications);
                  if (status == 0x13) {
                    // Remote termination does not tell us why. Try the default stack settings
                    // once without explicitly requesting a larger MTU.
                    compatibility = true;
                    interrupted("Пауэрбанк прервал сеанс " + step() + " (код 19).");
                  } else {
                    interrupted(
                        status == BluetoothGatt.GATT_SUCCESS
                            ? "Связь прервалась " + step() + "."
                            : "Сбой Bluetooth " + step() + " (код " + status + ").");
                  }
                } else if (state == BluetoothProfile.STATE_CONNECTED && phase == Phase.LINK) {
                  log("Соединение установлено");
                  if (compatibility) {
                    // Give bonded peripherals a moment to finish their link setup.
                    after(350, BleClient.this::discover);
                  } else requestMtu();
                }
              });
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
          // Discovery is valid even if the device declines the requested MTU.
          main.post(
              () -> {
                if (g != link) return;
                log("MTU " + mtu + " · код " + status);
                if (phase == Phase.MTU) discover();
              });
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
          main.post(
              () -> {
                if (g != link || phase != Phase.SERVICES) return;
                log("Поиск сервисов · код " + status);
                if (status == BluetoothGatt.GATT_SUCCESS) subscribe();
                else interrupted("Ошибка поиска сервисов Bluetooth " + status + ".");
              });
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
          main.post(
              () -> {
                if (g != link
                    || phase != Phase.SUBSCRIBE
                    || !CCCD.equals(d.getUuid())
                    || !isTelemetry(d.getCharacteristic())) return;
                log("Подписка на уведомления · код " + status);
                if (status != BluetoothGatt.GATT_SUCCESS) {
                  fail("Уведомления недоступны (код " + status + "). Проверь сопряжение.");
                  return;
                }
                cancelTimer();
                phase = Phase.READY;
                readySince = SystemClock.elapsedRealtime();
                status("ready", "Уведомления включены. Ожидаю данные пауэрбанка.");
              });
        }

        @Override
        public void onCharacteristicChanged(
            BluetoothGatt g, BluetoothGattCharacteristic characteristic, byte[] value) {
          receive(g, characteristic, value);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(
            BluetoothGatt g, BluetoothGattCharacteristic characteristic) {
          receive(g, characteristic, characteristic.getValue());
        }

        @Override
        public void onServiceChanged(BluetoothGatt g) {
          main.post(
              () -> {
                if (g == link) interrupted("Устройство изменило набор сервисов.");
              });
        }
      };

  private boolean isTelemetry(BluetoothGattCharacteristic characteristic) {
    return profile != null
        && characteristic != null
        && profile.characteristic().equals(characteristic.getUuid())
        && characteristic.getService() != null
        && profile.service().equals(characteristic.getService().getUuid());
  }

  private void receive(BluetoothGatt g, BluetoothGattCharacteristic characteristic, byte[] value) {
    if (value == null || value.length == 0) return;
    // Pre-33 characteristic values may be overwritten before our UI callback.
    byte[] copy = value.clone();
    main.post(
        () -> {
          if (g == link
              && (phase == Phase.SUBSCRIBE || phase == Phase.READY)
              && isTelemetry(characteristic)) {
            if (++notifications == 1) log("Первое уведомление · " + copy.length + " байт");
            listener.onBytes(copy);
          }
        });
  }

  private void requestMtu() {
    phase = Phase.MTU;
    log("Запрошено согласование MTU");
    after(
        MTU_MS,
        () -> {
          log("MTU не подтверждён за 3 с");
          discover();
        });
    try {
      if (!link.requestMtu(REQUEST_MTU)) discover();
    } catch (SecurityException denied) {
      permissionError();
    } catch (RuntimeException unsupported) {
      discover();
    }
  }

  private void discover() {
    if ((phase != Phase.MTU && phase != Phase.LINK) || link == null) return;
    phase = Phase.SERVICES;
    log("Запрошен список сервисов");
    after(SERVICES_MS, () -> interrupted("Истекло время поиска сервисов Bluetooth."));
    try {
      if (!link.discoverServices()) {
        interrupted("Не удалось запросить список сервисов.");
        return;
      }
      status("subscribing", "Проверяю сервисы устройства…");
    } catch (SecurityException denied) {
      permissionError();
    } catch (RuntimeException unavailable) {
      interrupted("Не удалось запросить список сервисов.");
    }
  }

  @SuppressWarnings("deprecation")
  private void subscribe() {
    try {
      BluetoothGattService service = link.getService(profile.service());
      BluetoothGattCharacteristic c =
          service == null ? null : service.getCharacteristic(profile.characteristic());
      if (c == null || (c.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0) {
        fail("Не найден канал телеметрии для " + profile.name() + ".");
        return;
      }
      BluetoothGattDescriptor descriptor = c.getDescriptor(CCCD);
      if (descriptor == null || !link.setCharacteristicNotification(c, true)) {
        fail("Устройство не поддерживает нужные уведомления.");
        return;
      }
      phase = Phase.SUBSCRIBE;
      log("Канал найден · включение уведомлений");
      after(SUBSCRIPTION_MS, () -> interrupted("Устройство не подтвердило подписку."));
      // Sole remote write: standard 0x2902 descriptor (notification opt-in).
      byte[] enable = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE.clone();
      boolean accepted;
      if (Build.VERSION.SDK_INT >= 33) {
        accepted =
            link.writeDescriptor(descriptor, enable)
                == android.bluetooth.BluetoothStatusCodes.SUCCESS;
      } else {
        accepted = descriptor.setValue(enable) && link.writeDescriptor(descriptor);
      }
      if (!accepted) {
        interrupted("Bluetooth не принял запрос подписки.");
        return;
      }
      status("subscribing", "Включаю уведомления о заряде…");
    } catch (SecurityException denied) {
      permissionError();
    } catch (RuntimeException unavailable) {
      interrupted("Не удалось подписаться на уведомления.");
    }
  }

  private void interrupted(String reason) {
    if (closed || target == null) return;
    boolean stable =
        phase == Phase.READY && SystemClock.elapsedRealtime() - readySince >= STABLE_MS;
    cancelTimer();
    releaseLink();
    if (!available()) return;
    if (didRetry && !stable) {
      fail(reason);
      return;
    }
    didRetry = true;
    phase = Phase.RETRY;
    after(RETRY_MS, this::startLink);
    status(
        "retry",
        compatibility
            ? "Пауэрбанк завершил сеанс. Пробую без запроса MTU…"
            : "Связь прервалась. Повторяю подключение…");
  }

  private boolean available() {
    if (closed) return false;
    if (adapter == null) {
      fail("Bluetooth недоступен на этом устройстве.");
      return false;
    }
    try {
      if (adapter.isEnabled()) return true;
      reset();
      status("off", "Включи Bluetooth на телефоне.");
    } catch (SecurityException denied) {
      permissionError();
    }
    return false;
  }

  private void permissionError() {
    fail(
        Build.VERSION.SDK_INT >= 31
            ? "Разреши доступ к устройствам поблизости в настройках приложения."
            : "Для поиска разреши доступ к местоположению и включи геолокацию.");
  }

  private void fail(String reason) {
    if (profile != null) log("Остановка · " + reason);
    reset();
    status("error", reason);
  }

  private void after(long delayMs, Runnable action) {
    cancelTimer();
    pending = action;
    main.postDelayed(action, delayMs);
  }

  private void cancelTimer() {
    if (pending != null) main.removeCallbacks(pending);
    pending = null;
  }

  private void releaseLink() {
    BluetoothGatt old = link;
    link = null;
    if (old == null) return;
    // The adapter might already be disabled or permissions revoked.
    try {
      old.disconnect();
    } catch (RuntimeException ignored) {
    }
    try {
      old.close();
    } catch (RuntimeException ignored) {
    }
  }

  private void reset() {
    cancelTimer();
    phase = Phase.STOPPED;
    target = null;
    profile = null;
    ScanCallback callback = scanCallback;
    scanCallback = null;
    if (callback != null && scanner != null) {
      try {
        scanner.stopScan(callback);
      } catch (RuntimeException ignored) {
      }
    }
    scanner = null;
    releaseLink();
  }

  private void status(String state, String detail) {
    if (!closed) listener.onStatus(state, detail);
  }

  public void stop() {
    if (closed) return;
    if (profile != null) log("Сеанс закрыт приложением");
    reset();
    status("idle", "Нет подключения");
  }

  public void close() {
    if (closed) return;
    closed = true;
    reset();
    seen.clear();
    lastSeen.clear();
    main.removeCallbacksAndMessages(null);
  }
}
