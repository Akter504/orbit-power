package io.orbit.power;

/** Keep full addresses confined to storage and BLE operations. */
final class DevicePrivacy {
  private DevicePrivacy() {}

  static String mask(String address) {
    if (address == null || !address.matches("(?i)([a-f0-9]{2}:){5}[a-f0-9]{2}")) return "••••";
    return "••:••:••:••:" + address.substring(12);
  }
}
