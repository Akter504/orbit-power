package io.orbit.power;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.os.Looper;
import io.orbit.power.protocol.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, manifest = Config.NONE, shadows = BleTest.ModernGatt.class)
public class BleTest implements BleClient.Listener {
  @Implements(BluetoothGatt.class)
  public static class ModernGatt extends ShadowBluetoothGatt {
    @Implementation(minSdk = 33)
    protected int writeDescriptor(BluetoothGattDescriptor d, byte[] data) {
      assertEquals(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"), d.getUuid());
      assertArrayEquals(new byte[] {1, 0}, data);
      d.setValue(data);
      return super.writeDescriptor(d) ? 0 : 1;
    }
  }

  public void onStatus(String s, String desc) {
    state = s;
    System.out.println(s + " " + desc);
  }

  public void onFound(String n, String a, int r, boolean b) {
    found.put(a, n);
    System.out.println("found " + n + " " + a + " " + r);
  }

  public void onBytes(byte[] b) {
    readouts.addAll(decoder.accept(b));
  }

  static final String addr = "AA:BB:CC:DD:EE:FF";
  String state;
  Map<String, String> found = new LinkedHashMap<>();
  List<Readout> readouts = new ArrayList<>();
  Profile p = Profiles.byId("pb610");
  Decoder decoder = p.newDecoder();
  BleClient client;
  BluetoothAdapter adapter;
  BluetoothDevice device;
  ShadowBluetoothDevice sd;
  BluetoothGattCharacteristic characteristic;
  BluetoothGattService svc;

  @Before
  public void init() {
    Application context = RuntimeEnvironment.getApplication();
    shadowOf(context)
        .grantPermissions(
            "android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT");
    adapter = context.getSystemService(BluetoothManager.class).getAdapter();
    shadowOf(adapter).setState(BluetoothAdapter.STATE_ON);
    device = adapter.getRemoteDevice(addr);
    sd = shadowOf(device);
    sd.setName("UGREEN PB610");
    sd.setBondState(BluetoothDevice.BOND_BONDED);
    BluetoothDevice other = adapter.getRemoteDevice("AA:BB:CC:DD:EE:F0");
    shadowOf(other).setName("Other Headphones");
    shadowOf(adapter).setBondedDevices(new HashSet<BluetoothDevice>(Arrays.asList(device, other)));
    svc = new BluetoothGattService(p.service(), BluetoothGattService.SERVICE_TYPE_PRIMARY);
    characteristic =
        new BluetoothGattCharacteristic(
            p.characteristic(),
            BluetoothGattCharacteristic.PROPERTY_NOTIFY
                | BluetoothGattCharacteristic.PROPERTY_WRITE
                | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE);
    characteristic.addDescriptor(
        new BluetoothGattDescriptor(
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"),
            BluetoothGattDescriptor.PERMISSION_WRITE | BluetoothGattDescriptor.PERMISSION_READ));
    svc.addCharacteristic(characteristic);
    client = new BleClient(context, this);
  }

  void waitMs(long ms) {
    shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS);
  }

  @After
  public void close() {
    client.close();
  }

  @Test
  public void happyPath() {
    client.scan();
    waitMs(5);
    assertEquals("scanning", state);
    assertEquals(Collections.singletonMap(addr, "UGREEN PB610"), found);
    client.connect(addr, p);
    assertEquals("connecting", state);
    BluetoothGatt g = sd.getBluetoothGatts().get(0);
    ShadowBluetoothGatt sg = shadowOf(g);
    sg.addDiscoverableService(svc);
    sg.allowCharacteristicNotification(characteristic);
    sd.simulateGattConnectionChange(0, BluetoothProfile.STATE_CONNECTED);
    waitMs(100);
    assertEquals("ready", state);
    String cap =
        "AA 87 01 01 3A 00 01 02 32 00 02 01 00 03 02 00 00 04 02 00 "
          + "00 29 01 00 35 01 02 06 02 3C 00 07 02 3C 00 09 1B 02 00 00 "
          + "00 00 00 00 00 00 01 00 00 00 00 00 00 00 00 03 00 00 00 00 "
          + "00 00 00 00 0C 8F";
    String[] parts = cap.split(" ");
    byte[] bytes = new byte[parts.length];
    for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) Integer.parseInt(parts[i], 16);
    sg.getGattCallback().onCharacteristicChanged(g, characteristic, bytes);
    waitMs(100);
    assertEquals(1, readouts.size());
    assertEquals(50, readouts.get(0).values.get("soc"), .001);
    assertEquals(3, readouts.get(0).ports.size());
    client.stop();
    assertEquals("idle", state);
    assertTrue(sg.isClosed());
    sg.getGattCallback().onCharacteristicChanged(g, characteristic, bytes);
    waitMs(100000);
    assertEquals(1, readouts.size());
    assertEquals("idle", state);
  }

  @Test
  public void fallbacks() {
    shadowOf(adapter).setState(BluetoothAdapter.STATE_OFF);
    client.scan();
    assertEquals("off", state);
    shadowOf(adapter).setState(BluetoothAdapter.STATE_ON);
    client.connect("invalid", p);
    assertEquals("error", state);
    client.connect(addr, p);
    assertEquals("connecting", state);
    waitMs(15100);
    assertEquals("retry", state);
    waitMs(2500);
    assertEquals("connecting", state);
    waitMs(15100);
    assertEquals("error", state);
    assertEquals(2, sd.getBluetoothGatts().size());
    for (BluetoothGatt g : sd.getBluetoothGatts()) assertTrue(shadowOf(g).isClosed());
  }

  @Test
  public void searchWithoutBonds() {
    shadowOf(adapter).setBondedDevices(Collections.<BluetoothDevice>emptySet());
    sd.setBondState(BluetoothDevice.BOND_NONE);
    BluetoothDevice other = adapter.getRemoteDevice("AA:BB:CC:DD:EE:F1");
    shadowOf(other).setName("Headphones");
    ShadowBluetoothLeScanner scanner = shadowOf(adapter.getBluetoothLeScanner());
    scanner.addScanResult(new ScanResult(other, null, -47, 13L));
    scanner.addScanResult(new ScanResult(device, null, -53, 17L));
    client.scan();
    waitMs(50);
    assertEquals("scanning", state);
    assertEquals(Collections.singletonMap(addr, "UGREEN PB610"), found);
    waitMs(16000);
    assertEquals("idle", state);
    assertTrue(scanner.getActiveScans().isEmpty());
  }

  @Test
  public void wrongGatt() {
    client.connect(addr, p);
    assertEquals("connecting", state);
    BluetoothGatt g = sd.getBluetoothGatts().get(0);
    ShadowBluetoothGatt sg = shadowOf(g);
    sg.addDiscoverableService(
        new BluetoothGattService(UUID.randomUUID(), BluetoothGattService.SERVICE_TYPE_PRIMARY));
    sd.simulateGattConnectionChange(0, BluetoothProfile.STATE_CONNECTED);
    waitMs(100);
    assertEquals("error", state);
    assertTrue(sg.isClosed());
  }

  List<History.Row> loaded;
  boolean error;

  List<History.Row> readHistory(History h, String name) throws Exception {
    loaded = null;
    h.load(name, rows -> loaded = rows);
    for (int i = 0; i < 1000 && loaded == null && !error; i++) {
      Thread.sleep(10);
      waitMs(10);
    }
    assertFalse(error);
    assertNotNull(loaded);
    return loaded;
  }

  @Test
  public void isolatedHistory() throws Exception {
    History h = new History(RuntimeEnvironment.getApplication(), () -> error = true);
    try {
      h.save("first", new History.Row(10L, 20, 0, Double.NaN));
      h.save("second", new History.Row(10L, 44, 4, 0));
      h.save("first", new History.Row(20L, 21, 5, 0));
      List<History.Row> one = readHistory(h, "first");
      assertEquals(2, one.size());
      assertEquals(20, one.get(0).v[0], .001);
      assertTrue(Double.isNaN(one.get(0).v[2]));
      assertEquals(5, one.get(1).v[1], .001);
      h.clear("first");
      assertTrue(readHistory(h, "first").isEmpty());
      List<History.Row> two = readHistory(h, "second");
      assertEquals(1, two.size());
      assertEquals(44, two.get(0).v[0], .001);
    } finally {
      h.finish();
    }
  }
}
