package io.orbit.power.protocol;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Add separately tested models to this list. Never infer a model from FFE0 alone. */
public final class Profiles {
  private static final List<Profile> SUPPORTED =
      Collections.unmodifiableList(Arrays.<Profile>asList(new Pb610Profile()));

  private Profiles() {}

  public static List<Profile> all() {
    return SUPPORTED;
  }

  /** Returns null for unknown names and ambiguous matches. */
  public static Profile match(String advertisedName) {
    if (advertisedName == null) return null;
    Profile found = null;
    for (Profile p : SUPPORTED) {
      if (p.matches(advertisedName)) {
        if (found != null) return null;
        found = p;
      }
    }
    return found;
  }

  /** Returns null when there is no profile with the specified stable id. */
  public static Profile byId(String id) {
    for (Profile p : SUPPORTED) if (p.id().equalsIgnoreCase(id)) return p;
    return null;
  }
}
