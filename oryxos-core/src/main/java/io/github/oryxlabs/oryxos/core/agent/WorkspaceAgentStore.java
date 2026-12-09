package io.github.oryxlabs.oryxos.core.agent;

import io.github.oryxlabs.oryxos.core.error.OryxError;
import io.github.oryxlabs.oryxos.core.workspace.WorkspaceHandle;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Filesystem-backed AgentStore operating strictly inside workspace/agents and workspace/archive.
 * OryxError intentionally omits raw IOException causes to avoid leaking host paths/details.
 */
@SuppressWarnings("PMD.PreserveStackTrace")
public final class WorkspaceAgentStore implements AgentStore {
  private static final Pattern VALID_NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
  private static final DateTimeFormatter ARCHIVE_TS =
      DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSS'Z'").withZone(ZoneOffset.UTC);

  private final WorkspaceHandle workspace;
  private final Clock clock;

  public WorkspaceAgentStore(WorkspaceHandle workspace) {
    this(workspace, Clock.systemUTC());
  }

  public WorkspaceAgentStore(WorkspaceHandle workspace, Clock clock) {
    this.workspace = Objects.requireNonNull(workspace, "workspace");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  @Override
  public Path write(String name, String markdown) {
    String safeName = requireSafeName(name);
    Objects.requireNonNull(markdown, "markdown");
    Path agentsRoot = agentsRoot();
    Path agentDir = resolveSafeChild(agentsRoot, safeName);
    Path agentFile = agentDir.resolve("AGENT.md").normalize();
    try {
      Files.createDirectories(agentDir);
      Files.writeString(agentFile, markdown, StandardCharsets.UTF_8);
      return agentFile;
    } catch (IOException e) {
      throw new OryxError("STORAGE_UNAVAILABLE", "Failed to write AGENT.md for " + safeName);
    }
  }

  @Override
  public String readRaw(String name) {
    String safeName = requireSafeName(name);
    Path agentDir = resolveSafeChild(agentsRoot(), safeName);
    Path agentFile = agentDir.resolve("AGENT.md").normalize();
    if (!Files.isRegularFile(agentFile) || Files.isSymbolicLink(agentFile)) {
      throw new OryxError("NOT_FOUND", "Agent definition file does not exist: " + safeName);
    }
    try {
      return Files.readString(agentFile, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new OryxError("STORAGE_UNAVAILABLE", "Failed to read AGENT.md for " + safeName);
    }
  }

  @Override
  public void delete(Path agentFile) {
    if (agentFile == null) {
      return;
    }
    Path agentsRoot = agentsRoot();
    Path normalized = agentFile.toAbsolutePath().normalize();
    if (!normalized.startsWith(agentsRoot) || normalized.equals(agentsRoot)) {
      throw new OryxError("INVALID_INPUT", "Refusing to delete path outside workspace agents");
    }
    try {
      Files.deleteIfExists(normalized);
      Path parent = normalized.getParent();
      if (parent != null
          && !parent.equals(agentsRoot)
          && parent.startsWith(agentsRoot)
          && Files.isDirectory(parent)) {
        try (var stream = Files.list(parent)) {
          if (stream.findAny().isEmpty()) {
            Files.deleteIfExists(parent);
          }
        }
      }
    } catch (IOException e) {
      throw new OryxError("STORAGE_UNAVAILABLE", "Failed to roll back agent definition file");
    }
  }

  @Override
  public Path archive(String name) {
    String safeName = requireSafeName(name);
    Path agentsRoot = agentsRoot();
    Path sourceDir = resolveSafeChild(agentsRoot, safeName);
    if (!Files.exists(sourceDir)) {
      throw new OryxError("NOT_FOUND", "Agent directory does not exist: " + safeName);
    }
    Path archiveRoot = workspace.root().toAbsolutePath().normalize().resolve("archive");
    String stamp = ARCHIVE_TS.format(Instant.now(clock));
    Path targetDir = resolveSafeChild(archiveRoot, safeName + "-" + stamp);
    int suffix = 1;
    while (Files.exists(targetDir)) {
      targetDir = resolveSafeChild(archiveRoot, safeName + "-" + stamp + "-" + suffix++);
    }
    try {
      Files.createDirectories(archiveRoot);
      return Files.move(sourceDir, targetDir, StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException atomicFailure) {
      try {
        return Files.move(sourceDir, targetDir);
      } catch (IOException e) {
        throw new OryxError(
            "STORAGE_UNAVAILABLE", "Failed to archive agent directory: " + safeName);
      }
    }
  }

  private Path agentsRoot() {
    return workspace.root().toAbsolutePath().normalize().resolve("agents");
  }

  private static String requireSafeName(String name) {
    if (name == null || !VALID_NAME.matcher(name).matches()) {
      throw new OryxError("INVALID_INPUT", "Invalid agent name");
    }
    return name;
  }

  private static Path resolveSafeChild(Path root, String childName) {
    Path resolved = root.resolve(childName).normalize();
    if (!resolved.startsWith(root) || resolved.equals(root)) {
      throw new OryxError("INVALID_INPUT", "Invalid agent path");
    }
    return resolved;
  }
}
