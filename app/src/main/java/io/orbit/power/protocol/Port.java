package io.orbit.power.protocol;

/**
 * Physical port number, direction (0 idle, 1 output, 2 input, 3 error), SI units. Protocol is a
 * device-specific numeric identifier, not a USB port type.
 */
public final class Port {
  public final int id, state, protocol;
  public final double watts, volts, amps;

  public Port(int id, int state, double watts, double volts, double amps, int protocol) {
    this.id = id;
    this.state = state;
    this.watts = watts;
    this.volts = volts;
    this.amps = amps;
    this.protocol = protocol;
  }
}
