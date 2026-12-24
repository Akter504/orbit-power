package io.orbit.power.protocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable delta. A field absent from a notification is not a measurement of zero. When merging
 * deltas, keep data from the same device and connection only. Values use W, V, A, °C, mAh and
 * percentages (0..100). ETA is in minutes, cumulative discharge time is in hours. Battery current
 * is positive while charging. chargeState: 0 standby, 1 charging, 2 discharging, 3 full, 4
 * pass-through. operatingMode: 0 cold protection, 1 cold, 2 optimal, 3 hot, 4 hot protection.
 */
public final class Readout {
  public final Map<String, Double> values;

  /** Null when the packet does not contain a USB port update. */
  public final List<Port> ports;

  /** Uppercase hex of this single received frame, space-separated. Keep local. */
  public final String hex;

  public Readout(Map<String, Double> values, List<Port> ports, String hex) {
    this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
    this.ports = ports == null ? null : Collections.unmodifiableList(new ArrayList<>(ports));
    this.hex = hex;
  }
}
