package io.github.oryxlabs.oryxos.tool.sandbox;

/**
 * Expresses the intent to constrain an external action within a controlled execution boundary.
 *
 * <p>Core stage ships {@link WhitelistSandbox} (application-layer allowlist deterrence, not OS or
 * network strong isolation). Future container or microVM tiers plug behind this interface without
 * changing tool callers.
 */
@FunctionalInterface
public interface Sandbox {
  void enforce(SandboxAction action);
}
