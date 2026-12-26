package io.orbit.power.protocol;

import java.util.UUID;

/**
 * A model-specific passive BLE profile. The stable id is for local persistence. A name match only
 * identifies a candidate, not an authenticated device. Create a separate decoder for every
 * connection, including reconnections.
 */
public interface Profile {
  String id();

  String name();

  boolean matches(String advertisedName);

  UUID service();

  UUID characteristic();

  Decoder newDecoder();

  /** Optional, verified physical identity for an individual model. */
  default boolean hasBuiltInCableAt(int id) {
    return false;
  }
}
