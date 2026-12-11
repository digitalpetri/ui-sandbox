package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ToolExceptionTest {

  // The frames of an internal error reached the software that serves, which no answer may name.
  @Test
  void anInternalErrorSaysWhereItWasThrownAndStopsWhereTheServerBegins() {
    IllegalStateException cause = new IllegalStateException("the model has no such row");

    cause.setStackTrace(
        new StackTraceElement[] {
          new StackTraceElement(
              "com.example.app.OrdersModel", "getValueAt", "OrdersModel.java", 41),
          new StackTraceElement("javax.swing.JTable", "getValueAt", "JTable.java", 2763),
          new StackTraceElement(
              "com.digitalpetri.swingagent.ui.Tables", "shown", "Tables.java", 35),
          new StackTraceElement(
              "com.digitalpetri.swingagent.server.SwingTools", "call", "SwingTools.java", 140),
          new StackTraceElement(
              "com.digitalpetri.swingagent.server.McpEndpoint", "handle", "McpEndpoint.java", 122),
          new StackTraceElement(
              "sun.net.httpserver.ServerImpl$Exchange", "run", "ServerImpl.java", 837),
        });

    Map<?, ?> error = (Map<?, ?>) ToolException.internal(cause).toJson().get("error");

    assertEquals("internal", error.get("code"));
    assertEquals(
        "java.lang.IllegalStateException: the model has no such row", error.get("message"));

    // The application's frame and the agent's, and nothing of what serves the call.
    assertEquals(
        List.of(
            "com.example.app.OrdersModel.getValueAt(OrdersModel.java:41)",
            "javax.swing.JTable.getValueAt(JTable.java:2763)",
            "com.digitalpetri.swingagent.ui.Tables.shown(Tables.java:35)"),
        error.get("at"));
  }

  // An internal error carries six frames at most, however deep the stack it came from.
  @Test
  void anInternalErrorCarriesNoMoreThanTheTopOfALongStack() {
    IllegalStateException cause = new IllegalStateException("deep");
    StackTraceElement[] deep = new StackTraceElement[40];

    for (int i = 0; i < deep.length; i++) {
      deep[i] = new StackTraceElement("com.example.app.Deep", "level" + i, "Deep.java", i + 1);
    }

    cause.setStackTrace(deep);

    Map<?, ?> error = (Map<?, ?>) ToolException.internal(cause).toJson().get("error");

    assertEquals(6, ((List<?>) error.get("at")).size());
  }
}
