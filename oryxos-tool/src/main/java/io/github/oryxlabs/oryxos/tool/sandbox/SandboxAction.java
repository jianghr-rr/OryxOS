package io.github.oryxlabs.oryxos.tool.sandbox;

import java.util.Objects;

/**
 * Implementation-neutral description of an external action to be checked by {@link Sandbox}.
 *
 * <p>Carries only the action category and raw target string without any tier-specific fields.
 */
public record SandboxAction(ActionType type, String target) {
  public SandboxAction {
    Objects.requireNonNull(type, "ActionType must not be null");
  }

  @Override
  public String toString() {
    return "SandboxAction[type=" + type + "]";
  }
}
