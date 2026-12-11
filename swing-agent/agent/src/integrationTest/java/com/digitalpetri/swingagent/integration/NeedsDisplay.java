package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.extension.ConditionEvaluationResult.disabled;
import static org.junit.jupiter.api.extension.ConditionEvaluationResult.enabled;

import java.awt.GraphicsEnvironment;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Marks a test class that shows a real window. Without a display the class is skipped.
 *
 * <p>Gradle reports a skipped test without its reason, and a run that skipped these still succeeds.
 * So the reason is also written to stderr, once: nobody should take such a run for a check of the
 * agent against a UI.
 */
@Target({ElementType.TYPE, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@ExtendWith(NeedsDisplay.Condition.class)
@interface NeedsDisplay {

  /** Skips the class where this JVM is headless, and says so once. */
  final class Condition implements ExecutionCondition {

    private static final String NO_DISPLAY =
        "the tests that show a window need a display, and this JVM is headless";

    private static final AtomicBoolean SAID_WHY = new AtomicBoolean();

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
      if (!GraphicsEnvironment.isHeadless()) {
        return enabled("a display is available");
      }

      if (SAID_WHY.compareAndSet(false, true)) {
        System.err.println(
            "[swing-agent] NOT VERIFIED AGAINST A UI: "
                + NO_DISPLAY
                + ". They are skipped, and so is every check of the agent against a real window.");
      }

      return disabled(NO_DISPLAY);
    }
  }
}
