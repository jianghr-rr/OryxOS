package io.github.oryxlabs.oryxos.tool.sandbox;

import io.github.oryxlabs.oryxos.core.error.OryxError;

/**
 * Controlled exception raised when a {@link Sandbox} rejects an action before real IO occurs.
 *
 * <p>Extends {@link OryxError} with code {@code TARGET_DENIED} so {@code ToolExecutor} records the
 * denial in {@code tool_invocations} without modifying executor audit logic.
 */
public class SandboxViolationException extends OryxError {
  public static final String DEFAULT_ERROR_CODE = "TARGET_DENIED";

  public SandboxViolationException(String message) {
    super(DEFAULT_ERROR_CODE, message);
  }
}
