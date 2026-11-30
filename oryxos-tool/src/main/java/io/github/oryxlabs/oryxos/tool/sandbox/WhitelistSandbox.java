package io.github.oryxlabs.oryxos.tool.sandbox;

import io.github.oryxlabs.oryxos.core.error.OryxError;
import io.github.oryxlabs.oryxos.tool.file.FileAccessPolicy;
import io.github.oryxlabs.oryxos.tool.http.HttpTargetPolicy;
import io.github.oryxlabs.oryxos.tool.shell.ProcessPolicy;
import java.net.URI;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Core-stage {@link Sandbox} implementation using application-layer allowlists.
 *
 * <p>This tier is a deterrence boundary against accidental or out-of-scope operations, not an OS,
 * container, or network strong-isolation boundary. Empty allowlists fail closed (deny all).
 */
public final class WhitelistSandbox implements Sandbox {
  private final FileAccessPolicy filePolicy;
  private final ProcessPolicy processPolicy;
  private final HttpTargetPolicy httpPolicy;
  private final List<Path> allowedRoots;
  private final Set<String> allowedCommands;
  private final List<String> allowedDomainPatterns;
  private final boolean policyBacked;

  /**
   * Production constructor consolidating workspace {@code runtime.yaml} file, process, and HTTP
   * target policies behind the uniform {@link Sandbox} contract.
   */
  public WhitelistSandbox(
      FileAccessPolicy filePolicy, ProcessPolicy processPolicy, HttpTargetPolicy httpPolicy) {
    this.filePolicy = filePolicy;
    this.processPolicy = processPolicy;
    this.httpPolicy = httpPolicy;
    this.allowedRoots = List.of();
    this.allowedCommands = Set.of();
    this.allowedDomainPatterns = List.of();
    this.policyBacked = true;
  }

  /**
   * Lightweight allowlist constructor for standalone file-root, command first-token, and HTTP
   * domain-pattern enforcement. Any {@code null} or empty list denies all actions of that category.
   */
  public WhitelistSandbox(
      List<String> allowedPaths, List<String> allowedCommands, List<String> allowedDomains) {
    this.filePolicy = null;
    this.processPolicy = null;
    this.httpPolicy = null;
    this.allowedRoots = normalizeRoots(allowedPaths);
    this.allowedCommands = normalizeCommands(allowedCommands);
    this.allowedDomainPatterns = normalizeDomainPatterns(allowedDomains);
    this.policyBacked = false;
  }

  @Override
  public void enforce(SandboxAction action) {
    if (action == null || action.type() == null) {
      throw new SandboxViolationException("Sandbox action must not be null");
    }
    switch (action.type()) {
      case FILE_READ:
        checkFilePath(action.target(), false);
        break;
      case FILE_WRITE:
        checkFilePath(action.target(), true);
        break;
      case SHELL_COMMAND:
        checkShellCommand(action.target());
        break;
      case HTTP_REQUEST:
        checkHttpUrl(action.target());
        break;
      default:
        throw new SandboxViolationException("Unsupported sandbox action type: " + action.type());
    }
  }

  private void checkFilePath(String rawPath, boolean writing) {
    if (policyBacked) {
      if (filePolicy == null) {
        throw new SandboxViolationException("File access allowlist is not configured");
      }
      try {
        filePolicy.authorize(rawPath, writing);
        return;
      } catch (OryxError e) {
        throw wrapPolicyError(e);
      }
    }
    if (rawPath == null || rawPath.isBlank()) {
      throw new SandboxViolationException("File path must not be blank");
    }
    Path target =
        parsePath(rawPath)
            .orElseThrow(() -> new SandboxViolationException("Invalid file path: " + rawPath));
    boolean allowed = allowedRoots.stream().anyMatch(target::startsWith);
    if (!allowed) {
      throw new SandboxViolationException("Path is outside allowed roots: " + rawPath);
    }
  }

  private void checkShellCommand(String command) {
    if (policyBacked) {
      if (processPolicy == null) {
        throw new SandboxViolationException("Shell command allowlist is not configured");
      }
      try {
        processPolicy.authorizeCommand(command);
        return;
      } catch (OryxError e) {
        throw wrapPolicyError(e);
      }
    }
    if (command == null || command.isBlank()) {
      throw new SandboxViolationException("Shell command must not be blank");
    }
    String firstToken = command.trim().split("\\s+")[0];
    if (!allowedCommands.contains(firstToken)) {
      throw new SandboxViolationException("Command is not in allowlist: " + firstToken);
    }
  }

  private void checkHttpUrl(String url) {
    if (policyBacked) {
      if (httpPolicy == null) {
        throw new SandboxViolationException("HTTP target allowlist is not configured");
      }
      try {
        httpPolicy.authorize(url);
        return;
      } catch (OryxError e) {
        throw wrapPolicyError(e);
      }
    }
    if (url == null || url.isBlank()) {
      throw new SandboxViolationException("HTTP URL must not be blank");
    }
    URI uri = parseUri(url).orElseThrow(() -> new SandboxViolationException("Invalid HTTP URL"));
    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    String host = normalizeHost(uri.getHost());
    if (!Set.of("http", "https").contains(scheme) || host.isEmpty()) {
      throw new SandboxViolationException("HTTP URL must specify http/https scheme and valid host");
    }
    boolean allowed =
        allowedDomainPatterns.stream().anyMatch(pattern -> matchesDomain(host, pattern));
    if (!allowed) {
      throw new SandboxViolationException("Domain is not in allowlist: " + host);
    }
  }

  private static SandboxViolationException wrapPolicyError(OryxError error) {
    if (error instanceof SandboxViolationException violation) {
      return violation;
    }
    var wrapped = new SandboxViolationException(error.getMessage());
    wrapped.initCause(error);
    return wrapped;
  }

  private static Optional<Path> parsePath(String rawPath) {
    try {
      return Optional.of(Path.of(rawPath).toAbsolutePath().normalize());
    } catch (InvalidPathException e) {
      return Optional.empty();
    }
  }

  private static Optional<URI> parseUri(String rawUrl) {
    try {
      return Optional.of(URI.create(rawUrl));
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  private static boolean matchesDomain(String host, String pattern) {
    if (pattern.startsWith("*.")) {
      String dotSuffix = pattern.substring(1);
      return host.endsWith(dotSuffix) && host.length() > dotSuffix.length();
    }
    return host.equals(pattern);
  }

  private static List<Path> normalizeRoots(List<String> paths) {
    if (paths == null || paths.isEmpty()) {
      return List.of();
    }
    return paths.stream()
        .filter(p -> p != null && !p.isBlank())
        .map(p -> Path.of(p).toAbsolutePath().normalize())
        .toList();
  }

  private static Set<String> normalizeCommands(List<String> commands) {
    if (commands == null || commands.isEmpty()) {
      return Set.of();
    }
    return Set.copyOf(commands.stream().filter(c -> c != null && !c.isBlank()).toList());
  }

  private static List<String> normalizeDomainPatterns(List<String> domains) {
    if (domains == null || domains.isEmpty()) {
      return List.of();
    }
    return domains.stream()
        .filter(d -> d != null && !d.isBlank())
        .map(WhitelistSandbox::normalizeHost)
        .filter(d -> !d.isEmpty())
        .toList();
  }

  private static String normalizeHost(String raw) {
    if (raw == null) {
      return "";
    }
    String lower = raw.trim().toLowerCase(Locale.ROOT);
    return lower.endsWith(".") ? lower.substring(0, lower.length() - 1) : lower;
  }
}
