package io.orbit.power.protocol;

import java.util.UUID;
import java.util.regex.Pattern;

final class Pb610Profile implements Profile {
  private static final Pattern NAME =
      Pattern.compile("(?:UGREEN[ _-]*)?PB[ _-]?610", Pattern.CASE_INSENSITIVE);
  private static final UUID SERVICE = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
  private static final UUID CHARACTERISTIC =
      UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");

  public String id() {
    return "pb610";
  }

  public String name() {
    return "UGREEN PB610";
  }

  public boolean matches(String advertisedName) {
    return advertisedName != null && NAME.matcher(advertisedName.trim()).matches();
  }

  public UUID service() {
    return SERVICE;
  }

  public UUID characteristic() {
    return CHARACTERISTIC;
  }

  // Confirmed by the owner while powering the phone via the integrated cable.
  @Override
  public boolean hasBuiltInCableAt(int id) {
    return id == 2;
  }

  public Decoder newDecoder() {
    return new Pb610Decoder();
  }
}
