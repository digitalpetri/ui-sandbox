package com.digitalpetri.swingagent.integration;

import com.digitalpetri.swingagent.testing.AgentClient;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ExtensionContext.Namespace;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolutionException;
import org.junit.jupiter.api.extension.ParameterResolver;

/**
 * Marks a test class that drives the sample application. Its tests can take a {@link SampleApp} or
 * an {@link AgentClient} as a parameter.
 *
 * <p>Each class gets an application of its own, started for its first test and ended after its
 * last. So every class starts from the state the application starts in, and a test that fails in
 * one class can't fail the tests of another.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@NeedsDisplay
@ExtendWith(DrivesSampleApp.Extension.class)
@interface DrivesSampleApp {

  /**
   * Options for the JVM the application runs in, such as a property that switches one of its faces
   * on.
   */
  String[] options() default {};

  /** Where the agent finds the sample application's plugin, if anywhere. */
  Plugins plugins() default Plugins.NONE;

  /** Where a plugin directory is. */
  enum Plugins {
    /** Nowhere. */
    NONE,

    /** Where the environment says: the agent is told of the directory by name. */
    NAMED,

    /** Beside the agent's jar, under the name the agent looks for when it is told of none. */
    BESIDE_THE_AGENT
  }

  /** Starts a class's application on demand and hands it to its tests. */
  final class Extension implements ParameterResolver {

    private static final Namespace NAMESPACE = Namespace.create(Extension.class);

    @Override
    public boolean supportsParameter(ParameterContext parameter, ExtensionContext context) {
      Class<?> type = parameter.getParameter().getType();

      return type == SampleApp.class || type == AgentClient.class;
    }

    @Override
    public Object resolveParameter(ParameterContext parameter, ExtensionContext context) {
      // Kept in the store of the test class, which closes it when the class is done.
      SampleApp application =
          ofClass(context)
              .getStore(NAMESPACE)
              .computeIfAbsent(
                  SampleApp.class,
                  key ->
                      startApplication(
                          context.getRequiredTestClass().getSimpleName(),
                          context.getRequiredTestClass().getAnnotation(DrivesSampleApp.class)),
                  SampleApp.class);

      return parameter.getParameter().getType() == SampleApp.class
          ? application
          : application.agent();
    }

    /** The context of the test class a test belongs to. */
    private static ExtensionContext ofClass(ExtensionContext context) {
      ExtensionContext current = context;

      while (current.getTestMethod().isPresent() && current.getParent().isPresent()) {
        current = current.getParent().get();
      }

      return current;
    }

    private static SampleApp startApplication(String name, DrivesSampleApp asked) {
      try {
        return SampleApp.start(name, asked.plugins(), asked.options());
      } catch (Exception e) {
        throw new ParameterResolutionException("the sample application did not start", e);
      }
    }
  }
}
