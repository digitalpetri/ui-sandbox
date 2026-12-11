package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * How the two moments of a call are said in whole milliseconds: each rounded to the side on which a
 * picture is safe, and the moment in view never past the moment it acted.
 */
class MomentsTest {

  /** A call that began at a moment of its own, by the nanosecond clock. */
  private static final long BEGAN = 7_000_123L;

  // Both moments were rounded down, so a frame from before the target was in view could pass for
  // one after.
  @Test
  void theMomentInViewIsRoundedUpAndTheMomentOfActingDown() {
    Moments moments = new Moments(BEGAN);

    moments.inViewAt(BEGAN + 2_300_000);
    moments.acted(BEGAN + 5_700_000);

    assertEquals(Map.of("inViewAfterMs", 3L, "actedAfterMs", 5L), said(moments));
  }

  // Rounding up must leave a whole millisecond as it is.
  @Test
  void aMomentInViewOnAWholeMillisecondIsThatMillisecond() {
    Moments moments = new Moments(BEGAN);

    moments.inViewAt(BEGAN + 4_000_000);
    moments.acted(BEGAN + 9_000_000);

    assertEquals(Map.of("inViewAfterMs", 4L, "actedAfterMs", 9L), said(moments));
  }

  // Rounded apart, the moment in view would come after the moment it acted, which a caller holds it
  // never to.
  @Test
  void twoMomentsInsideOneMillisecondAreSaidAsTheSame() {
    // An action carried out in the turn that planned it: in view, and acted a moment later.
    Moments moments = new Moments(BEGAN);

    moments.inViewAt(BEGAN + 2_300_000);
    moments.acted(BEGAN + 2_600_000);

    assertEquals(Map.of("inViewAfterMs", 2L, "actedAfterMs", 2L), said(moments));
  }

  private static Map<String, Object> said(Moments moments) {
    Map<String, Object> answer = new LinkedHashMap<>();

    moments.addTo(answer);

    return answer;
  }
}
