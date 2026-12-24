package io.orbit.power.protocol;

import java.util.List;

/** Stateful parser for one incoming notification stream, in arrival order. */
public interface Decoder {
  /** One callback may hold a fraction of a frame, one frame, or several. */
  List<Readout> accept(byte[] bytes);
}
