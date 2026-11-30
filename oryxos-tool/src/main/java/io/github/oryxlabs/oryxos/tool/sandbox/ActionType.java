package io.github.oryxlabs.oryxos.tool.sandbox;

/**
 * High-level external action categories governed by a {@link Sandbox}.
 *
 * <p>Separates file read and write so policy tiers can enforce distinct read/write permissions.
 */
public enum ActionType {
  FILE_READ,
  FILE_WRITE,
  SHELL_COMMAND,
  HTTP_REQUEST
}
