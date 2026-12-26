package io.orbit.power.protocol;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/** Plain JVM tests; run from the project root using tests/run.sh. */
public final class ProtocolTest {
  // Synthetic PB610 idle frame, three free ports.
  private static final String IDLE =
      "AA 87 01 01 3A 00 01 02 32 00 02 01 00 03 02 00 00 04 02 00 "
          + "00 29 01 00 35 01 02 06 02 3C 00 07 02 3C 00 09 1B 02 00 00 "
          + "00 00 00 00 00 00 01 00 00 00 00 00 00 00 00 03 00 00 00 00 "
          + "00 00 00 00 0C 8F";

  // Synthetic PB610 output and input frames.
  private static final String OUTPUT =
      "AA 87 02 01 34 00 01 02 30 00 02 01 02 03 02 00 00 04 02 E1 "
          + "00 06 02 5A 00 07 02 5A 00 09 1B 02 01 E1 00 00 28 23 C4 09 "
          + "01 00 00 00 00 00 00 00 00 03 00 00 00 00 00 00 00 00 E0 E0";
  private static final String INPUT =
      "AA 87 03 01 3A 00 01 02 23 19 02 01 01 03 02 7D 00 04 02 00 "
          + "00 24 04 10 0E 1A 0E 06 02 3C 00 07 02 3C 00 09 1B 02 00 00 "
          + "00 00 00 00 00 00 01 02 7D 00 00 88 13 C4 09 03 00 00 00 00 "
          + "00 00 00 00 7D 97";

  // Synthetic notification: 76.35%, port 2 delivering 9 V at 2 A.
  // These measurements are test data and must never appear as live readings.
  private static final String LOAD =
      "AA 87 14 01 6D 00 01 02 4C 23 02 01 02 03 02 00 00 04 02 B4 00 "
          + "05 04 ED 0E 00 00 06 02 5B 00 07 02 FF FF 08 01 49 "
          + "09 12 02 01 B4 00 03 28 23 D0 07 01 00 00 00 00 00 00 00 00 "
          + "0A 02 3C F6 0B 04 00 00 00 00 0C 04 40 0D 03 00 0D 04 40 E2 01 00 "
          + "0F 01 01 20 01 62 21 02 28 00 22 01 4A 23 02 96 1E 24 04 50 0F 46 0F "
          + "25 04 A3 00 00 00 26 01 00 35 01 02 3F 19";
  private static final String TEMP = "AA 87 14 01 03 00 08 01 21 31 8A";
  private static int checks;

  private static void check(boolean ok, String message) {
    if (!ok) throw new AssertionError(message);
    ++checks;
  }

  private static byte[] bytes(String s) {
    String[] parts = s.split(" ");
    byte[] result = new byte[parts.length];
    for (int i = 0; i < result.length; ++i) result[i] = (byte) Integer.parseInt(parts[i], 16);
    return result;
  }

  private static Decoder decoder() {
    return Profiles.byId("pb610").newDecoder();
  }

  private static Readout parse(String s) {
    List<Readout> result = decoder().accept(bytes(s));
    check(result.size() == 1, "Expected exactly one frame: " + s);
    check(result.get(0).hex.equals(s), "Raw frame retained in full");
    return result.get(0);
  }

  private static void value(Readout r, String key, double expected) {
    Double actual = r.values.get(key);
    check(
        actual != null && Math.abs(actual - expected) < 0.000001,
        key + ": expected " + expected + ", got " + actual);
  }

  private static void registry() {
    Profile p = Profiles.byId("PB610");
    check(p != null && Profiles.all().contains(p), "registered");
    check(p.service().equals(UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")), "FFE0");
    check(
        p.characteristic().equals(UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")), "FFE1");
    for (String name : new String[] {p.name(), " pb610 ", "UGREEN-PB610", "ugreen_pb610"})
      check(Profiles.match(name) == p, "name " + name);
    for (String name : new String[] {null, "", "UGREEN", "PB6100", "PB610 Pro", "Other PB610"})
      check(Profiles.match(name) == null, "unknown device " + name);
    check(Profiles.byId(null) == null, "null id");
    check(p.newDecoder() != p.newDecoder(), "connection-local parser");
  }

  private static void capture() {
    Readout r = parse(IDLE);
    value(r, "soc", 50);
    value(r, "chargeState", 0);
    value(r, "totalInputPower", 0);
    value(r, "totalOutputPower", 0);
    value(r, "operatingMode", 2);
    check(!r.values.containsKey("temperature"), "never infer temperature from tag 29");
    check(r.ports.size() == 3, "three ports");
    int[] ids = {2, 1, 3};
    for (int i = 0; i < ids.length; ++i) {
      Port port = r.ports.get(i);
      check(
          port.id == ids[i]
              && port.state == 0
              && port.watts == 0
              && port.volts == 0
              && port.amps == 0,
          "idle port " + ids[i]);
    }
    try {
      r.values.clear();
      throw new AssertionError("map must be immutable");
    } catch (UnsupportedOperationException expected) {
      checks++;
    }
    try {
      r.ports.clear();
      throw new AssertionError("ports must be immutable");
    } catch (UnsupportedOperationException expected) {
      checks++;
    }
  }

  private static void activePorts() {
    Readout out = parse(OUTPUT);
    value(out, "soc", 48);
    value(out, "chargeState", 2);
    value(out, "totalInputPower", 0);
    value(out, "totalOutputPower", 22.5);
    check(out.ports.size() == 3, "three ports in output frame");
    Port supply = out.ports.get(0);
    check(supply.id == 2 && supply.state == 1, "port 2 supplies power");
    check(supply.volts == 9.0 && supply.amps == 2.5 && supply.watts == 22.5, "output units");
    check(out.ports.get(1).id == 1 && out.ports.get(1).state == 0, "port 1 idle");
    check(out.ports.get(2).id == 3 && out.ports.get(2).state == 0, "port 3 idle");
    check(!out.values.containsKey("cell1Voltage"), "no cell voltage in output frame");

    Readout in = parse(INPUT);
    value(in, "soc", 35.25);
    value(in, "chargeState", 1);
    value(in, "totalInputPower", 12.5);
    value(in, "totalOutputPower", 0);
    value(in, "cell1Voltage", 3.6);
    value(in, "cell2Voltage", 3.61);
    value(in, "cellDeltaMv", 10);
    value(in, "cellSumV", 7.21);
    check(!in.values.containsKey("batteryTotalVoltage"), "derived cell sum is not a measured pack voltage");
    check(!out.values.containsKey("cellDeltaMv"), "no fabricated cell data");
    Profile model=Profiles.byId("pb610");
    check(model.hasBuiltInCableAt(2) && !model.hasBuiltInCableAt(1) && !model.hasBuiltInCableAt(3), "physical cable id");
    check(in.ports.size() == 3, "three ports in charging frame");
    Port charging = in.ports.get(1);
    check(charging.id == 1 && charging.state == 2, "port 1 receives power");
    check(charging.volts == 5.0 && charging.amps == 2.5 && charging.watts == 12.5, "input units");
    check(in.ports.get(0).id == 2 && in.ports.get(0).state == 0, "port 2 idle");
    check(in.ports.get(2).id == 3 && in.ports.get(2).state == 0, "port 3 idle");
  }

  private static void scales() {
    Readout r = parse(LOAD);
    value(r, "soc", 76.35);
    value(r, "chargeState", 2);
    value(r, "totalOutputPower", 18);
    value(r, "remainCapacity", 3821);
    value(r, "estimatedRemainingTime", 91);
    check(!r.values.containsKey("estimatedFullTime"), "ETA sentinel");
    value(r, "temperature", 33);
    value(r, "batteryCurrent", -2.5);
    value(r, "systemException", 0);
    value(r, "totalChargeCapacity", 200000);
    value(r, "totalDischargeCapacity", 123456);
    value(r, "ledDisplayMode", 1);
    value(r, "cellHealth", 98);
    value(r, "cellCycleCount", 40);
    value(r, "cellMaxTemp", 34);
    value(r, "batteryTotalVoltage", 7.83);
    value(r, "cell1Voltage", 3.92);
    value(r, "cell2Voltage", 3.91);
    value(r, "totalDischargeTime", 163);
    value(r, "lowCurrentMode", 0);
    value(r, "operatingMode", 2);
    Port port = r.ports.get(0);
    check(
        r.ports.size() == 2
            && port.id == 2
            && port.state == 1
            && port.watts == 18
            && port.volts == 9
            && port.amps == 2
            && port.protocol == 3,
        "output port");
    Readout temp = parse(TEMP);
    value(temp, "temperature", -7);
    check(temp.ports == null && temp.values.size() == 1, "delta, no fabricated values");
    Readout special =
        parse(
            "AA 87 14 01 18 00 08 01 FF 07 02 FF FF 06 02 FF FF "
                + "20 01 FF 0A 02 40 06 0B 04 00 00 00 80 02 5B");
    value(special, "batteryCurrent", 1.6);
    value(special, "systemException", 2147483648.0);
    check(special.values.size() == 2, "invalid measurements omitted");
    value(parse("AA 87 14 01 04 00 01 02 64 00 8A D8"), "soc", 100);
    value(parse("AA 87 14 01 0A 00 FE 00 40 03 01 AA 02 08 01 28 BB 3C"), "temperature", 0);
    check(parse("AA 87 14 01 02 00 09 00 07 E0").ports.isEmpty(), "empty port update");
  }

  private static void streaming() {
    byte[] frame = bytes(IDLE);
    for (int i = 1; i < frame.length; i++) {
      Decoder d = decoder();
      check(d.accept(Arrays.copyOfRange(frame, 0, i)).isEmpty(), "partial, split " + i);
      check(d.accept(null).isEmpty() && d.accept(new byte[0]).isEmpty(), "empty inputs");
      List<Readout> result = d.accept(Arrays.copyOfRange(frame, i, frame.length));
      check(result.size() == 1 && result.get(0).hex.equals(IDLE), "reassembled, split " + i);
    }
    byte[] mixed = bytes("00 01 AA FF 42 " + IDLE + " " + TEMP + " " + LOAD);
    for (int stride : new int[] {1, 2, 20, 66, 185, mixed.length}) {
      Decoder d = decoder();
      List<Readout> received = new ArrayList<>();
      for (int i = 0; i < mixed.length; i += stride)
        received.addAll(d.accept(Arrays.copyOfRange(mixed, i, Math.min(mixed.length, i + stride))));
      check(
          received.size() == 3
              && received.get(0).hex.equals(IDLE)
              && received.get(1).hex.equals(TEMP)
              && received.get(2).hex.equals(LOAD),
          "noise, split and concatenated packets " + stride);
    }
  }

  private static void rejections() {
    byte[] frame = bytes(IDLE);
    for (int i = 6; i < frame.length; ++i) {
      byte[] corrupt = frame.clone();
      corrupt[i] ^= 1;
      check(decoder().accept(corrupt).isEmpty(), "CRC violation at " + i);
    }
    // Untrusted data cannot be interpreted as a complete status notification.
    for (String invalid :
        new String[] {
          "AA 87 14 01 04 00 01 02 64 01 4B 18", // > 100%
          "AA 87 14 01 07 00 01 02 4B 40 09 01 01 AB BE", // bad port size
          "AA 87 14 01 07 00 01 02 4B 40 09 02 01 AB 4E", // nested length overrun
          "AA 87 14 01 05 00 01 02 4B 40 09 99 A8", // trailing partial tag
          "AA 87 14 01 03 00 24 01 01 F1 9B", // odd voltage array
          "AA 87 14 01 04 00 02 02 01 02 20 0D", // bad enum size
          TEMP.replace("87", "C7"), // encrypted
          TEMP.replace("87", "9F"), // protocol fragment
          TEMP.replace("87", "80"), // wrong direction
          TEMP.replace("14 01", "14 06"), // non-status
          "AA 87 14 01 FF FF 02", // oversize
          "AA 87 14 01 00 08 02", // interrupted
          IDLE.substring(0, 60).trim()
        }) {
      Decoder d = decoder();
      check(d.accept(bytes(invalid)).isEmpty(), "invalid packet " + invalid);
      List<Readout> recovered = d.accept(bytes(IDLE));
      check(recovered.size() == 1 && IDLE.equals(recovered.get(0).hex), "recovery " + invalid);
    }

    // Deterministic stress test: repeated arbitrary bytes and an intact packet.
    Random generator = new Random(610);
    Decoder d = decoder();
    for (int i = 0; i < 250; i++) {
      byte[] garbage = new byte[generator.nextInt(8192)];
      generator.nextBytes(garbage);
      d.accept(garbage);
      List<Readout> list = d.accept(frame);
      check(!list.isEmpty() && IDLE.equals(list.get(list.size() - 1).hex), "resync " + i);
    }
    byte[] large = new byte[frame.length * 100];
    for (int i = 0; i < large.length; i += frame.length)
      System.arraycopy(frame, 0, large, i, frame.length);
    check(d.accept(large).size() == 100, "long stream");
  }

  public static void main(String[] args) {
    registry();
    capture();
    activePorts();
    scales();
    streaming();
    rejections();
    System.out.println("ProtocolTest OK: " + checks + " checks, including 3 synthetic PB610 frames (idle, output, input).");
  }
}
