package io.orbit.power.protocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Passive PB610 status frames. Only complete, plain device status TLVs are interpreted. The buffer
 * joins BLE callback chunks, not device-level fragments. The frame format and scales come from the
 * PB610 device registration and status schema. The synthetic 50% idle notification is covered by a
 * regression test.
 */
final class Pb610Decoder implements Decoder {
  private static final int HEADER = 6;
  private static final int TRAILER = 2;
  // A conservative bound, well above the size of all supported status fields.
  private static final int MAX_PAYLOAD = 2048;
  private static final char[] DIGITS = "0123456789ABCDEF".toCharArray();
  private final byte[] buffer = new byte[HEADER + MAX_PAYLOAD + TRAILER];
  private int used;

  @Override
  public synchronized List<Readout> accept(byte[] bytes) {
    if (bytes == null || bytes.length == 0) return Collections.emptyList();
    List<Readout> result = new ArrayList<>();
    int from = 0;
    while (from < bytes.length) {
      int take = Math.min(buffer.length - used, bytes.length - from);
      System.arraycopy(bytes, from, buffer, used, take);
      used += take;
      from += take;
      drain(result);
    }
    return result;
  }

  private void drain(List<Readout> result) {
    int keep = -1;
    for (int p = 0; p < used; ) {
      if (u8(p) != 0xaa) {
        p++;
        continue;
      }
      if (used - p < HEADER) {
        if (keep < 0) keep = p;
        break;
      }
      int control = u8(p + 1);
      // 87 = unsolicited status notification, 83 = device response.
      if ((control != 0x87 && control != 0x83) || u8(p + 3) != 0x01) {
        p++;
        continue;
      }
      int length = u16(p + 4);
      if (length < 2 || length > MAX_PAYLOAD) {
        p++;
        continue;
      }
      int payload = p + HEADER, end = payload + length, next = end + TRAILER;
      if (next > used) {
        // A truncated packet must not block a complete later notification.
        if (keep < 0) keep = p;
        p++;
        continue;
      }
      if (crc16(payload, end) != u16(end)) {
        p++;
        continue;
      }
      Readout readout = parse(p, payload, end);
      if (readout != null) result.add(readout);
      keep = -1;
      p = next;
    }
    if (keep < 0) used = 0;
    else if (keep > 0) {
      used -= keep;
      System.arraycopy(buffer, keep, buffer, 0, used);
    }
  }

  private Readout parse(int frameStart, int p, int end) {
    Map<String, Double> values = new LinkedHashMap<>();
    List<Port> ports = null;
    while (p < end) {
      if (end - p < 2) return null;
      int tag = u8(p++), length = u8(p++);
      if (length > end - p) return null;
      // Do not guess at unrecognized fields, e.g. tag 29 in the observed frame.
      switch (tag) {
        case 0x01:
          if (length != 2) return null;
          int integer = u8(p), hundredths = u8(p + 1);
          if (hundredths < 100 && (integer < 100 || (integer == 100 && hundredths == 0)))
            values.put("soc", integer + hundredths / 100.0);
          break;
        case 0x02:
        case 0x08:
        case 0x0f:
        case 0x20:
        case 0x22:
        case 0x26:
        case 0x35:
          if (length != 1) return null;
          int n = u8(p);
          if (tag == 0x02 && n <= 4) values.put("chargeState", (double) n);
          if (tag == 0x08 && n != 255) values.put("temperature", n - 40.0);
          if (tag == 0x0f && n <= 3) values.put("ledDisplayMode", (double) n);
          if (tag == 0x20 && n <= 100) values.put("cellHealth", (double) n);
          if (tag == 0x22 && n != 255) values.put("cellMaxTemp", n - 40.0);
          if (tag == 0x26 && n <= 1) values.put("lowCurrentMode", (double) n);
          if (tag == 0x35 && n <= 4) values.put("operatingMode", (double) n);
          break;
        case 0x03:
        case 0x04:
        case 0x06:
        case 0x07:
        case 0x0a:
        case 0x21:
        case 0x23:
          if (length != 2) return null;
          int word = u16(p);
          if (tag == 0x03) values.put("totalInputPower", word / 10.0);
          if (tag == 0x04) values.put("totalOutputPower", word / 10.0);
          if (tag == 0x06 && word != 65535) values.put("estimatedRemainingTime", (double) word);
          if (tag == 0x07 && word != 65535) values.put("estimatedFullTime", (double) word);
          if (tag == 0x0a) values.put("batteryCurrent", ((short) word) / 1000.0);
          if (tag == 0x21) values.put("cellCycleCount", (double) word);
          if (tag == 0x23) values.put("batteryTotalVoltage", word / 1000.0);
          break;
        case 0x05:
        case 0x0b:
        case 0x0c:
        case 0x0d:
        case 0x25:
          if (length != 4) return null;
          double dword = u16(p) + 65536.0 * u16(p + 2);
          if (tag == 0x05) values.put("remainCapacity", dword);
          if (tag == 0x0b) values.put("systemException", dword);
          if (tag == 0x0c) values.put("totalChargeCapacity", dword);
          if (tag == 0x0d) values.put("totalDischargeCapacity", dword);
          if (tag == 0x25) values.put("totalDischargeTime", dword);
          break;
        case 0x09:
          if (length % 9 != 0) return null;
          ports = new ArrayList<>(length / 9);
          for (int i = p; i < p + length; i += 9) {
            ports.add(
                new Port(
                    u8(i),
                    u8(i + 1),
                    u16(i + 2) / 10.0,
                    u16(i + 5) / 1000.0,
                    u16(i + 7) / 1000.0,
                    u8(i + 4)));
          }
          break;
        case 0x24:
          if (length % 2 != 0) return null;
          for (int i = 0; i < length / 2; i++) {
            values.put("cell" + (i + 1) + "Voltage", u16(p + i * 2) / 1000.0);
          }
          // Both measurements must come from the SAME two-cell TLV.
          // Keep derived fields distinct from a pack voltage supplied by the device.
          if (length == 4) {
            int v1 = u16(p), v2 = u16(p + 2);
            if (v1 > 0 && v2 > 0 && v1 != 0xffff && v2 != 0xffff) {
              values.put("cellDeltaMv", (double) Math.abs(v1 - v2));
              values.put("cellSumV", (v1 + v2) / 1000.0);
            }
          }
          break;
        default:
          break;
      }
      p += length;
    }
    if (values.isEmpty() && ports == null) return null;
    return new Readout(values, ports, hex(frameStart, end + TRAILER));
  }

  private int u8(int p) {
    return buffer[p] & 255;
  }

  private int u16(int p) {
    return u8(p) | (u8(p + 1) << 8);
  }

  // CRC16-MODBUS covers the payload only. It detects corruption, not authenticity.
  private int crc16(int start, int end) {
    int crc = 0xffff;
    for (int i = start; i < end; i++) {
      crc ^= u8(i);
      for (int bit = 0; bit < 8; bit++) crc = (crc >>> 1) ^ ((crc & 1) == 1 ? 0xa001 : 0);
    }
    return crc;
  }

  private String hex(int start, int end) {
    StringBuilder text = new StringBuilder((end - start) * 3);
    for (int i = start; i < end; i++) {
      if (i != start) text.append(' ');
      text.append(DIGITS[u8(i) >>> 4]).append(DIGITS[u8(i) & 15]);
    }
    return text.toString();
  }
}
