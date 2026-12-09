package io.github.oryxlabs.oryxos.core.agent;

import io.github.oryxlabs.oryxos.core.config.ConfigDiagnostics;
import io.github.oryxlabs.oryxos.core.config.RuntimeConfig;
import io.github.oryxlabs.oryxos.core.error.OryxError;
import io.github.oryxlabs.oryxos.core.security.Redactor;
import io.github.oryxlabs.oryxos.core.security.SecretResolver;
import io.github.oryxlabs.oryxos.core.tool.ToolRegistryPort;
import io.github.oryxlabs.oryxos.core.workspace.WorkspaceHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.function.Predicate;

public final class AgentCatalog {
  private static final String INVALID_DIRECTORY_NAME = "[invalid directory name]";

  private final ConcurrentSkipListMap<String, Entry> entries;
  private final List<Entry> invalidDirectoryEntries;
  private final WorkspaceHandle workspace;
  private final RuntimeConfig config;
  private final SecretResolver secrets;
  private final Redactor redactor;
  private final ToolRegistryPort tools;
  private final Predicate<String> serverAvailable;
  private final Predicate<String> validCron;

  private AgentCatalog(
      List<Entry> initialEntries,
      WorkspaceHandle workspace,
      RuntimeConfig config,
      SecretResolver secrets,
      Redactor redactor,
      ToolRegistryPort tools,
      Predicate<String> serverAvailable,
      Predicate<String> validCron) {
    this.entries = new ConcurrentSkipListMap<>();
    var invalidDirs = new ArrayList<Entry>();
    for (Entry entry : initialEntries) {
      if (INVALID_DIRECTORY_NAME.equals(entry.name())) {
        invalidDirs.add(entry);
      } else {
        this.entries.put(entry.name(), entry);
      }
    }
    this.invalidDirectoryEntries = List.copyOf(invalidDirs);
    this.workspace = workspace;
    this.config = config;
    this.secrets = secrets;
    this.redactor = redactor;
    this.tools = tools;
    this.serverAvailable = serverAvailable;
    this.validCron = validCron;
  }

  public record Entry(String name, AgentProfile profile, ConfigDiagnostics error) {
    public boolean available() {
      return error == null;
    }
  }

  public static AgentCatalog load(
      WorkspaceHandle workspace,
      RuntimeConfig config,
      Map<String, String> environment,
      Redactor redactor) {
    var secrets =
        new SecretResolver(environment, workspace.root().resolve("secrets.local.yaml"), redactor);
    Path directory = workspace.root().resolve("agents");
    if (!Files.exists(directory)) {
      return new AgentCatalog(List.of(), workspace, config, secrets, redactor, null, null, null);
    }
    var loaded = new ArrayList<Entry>();
    var reader = new AgentDefinitionReader();
    try (var paths = Files.list(directory)) {
      for (Path path : paths.filter(Files::isDirectory).sorted().toList()) {
        String name = path.getFileName().toString();
        String safeName = name.matches("[a-z0-9][a-z0-9-]{0,63}") ? name : INVALID_DIRECTORY_NAME;
        try {
          loaded.add(
              new Entry(
                  safeName,
                  reader.derive(workspace, path.resolve("AGENT.md"), config, secrets),
                  null));
        } catch (RuntimeException e) {
          String message = e instanceof OryxError ? e.getMessage() : "Invalid agent configuration";
          loaded.add(
              new Entry(
                  safeName,
                  null,
                  new ConfigDiagnostics(
                      "AGENT_UNAVAILABLE", "AGENT.md", redactor.redact(message))));
        }
      }
    } catch (java.io.IOException e) {
      throw OryxError.configuration("agents directory");
    }
    return new AgentCatalog(loaded, workspace, config, secrets, redactor, null, null, null);
  }

  public AgentCatalog validateTools(ToolRegistryPort tools, Predicate<String> serverAvailable) {
    var validated =
        entries().stream()
            .map(e -> {
              if (!e.available()) {
                return e;
              }
              ConfigDiagnostics error = checkTools(e.profile(), tools, serverAvailable);
              return error == null ? e : new Entry(e.name(), null, error);
            })
            .toList();
    return new AgentCatalog(
        validated, workspace, config, secrets, redactor, tools, serverAvailable, validCron);
  }

  public AgentCatalog validateSchedules(Predicate<String> validCron) {
    var validated =
        entries().stream()
            .map(e -> {
              if (!e.available()) {
                return e;
              }
              ConfigDiagnostics error = checkSchedules(e.profile(), validCron);
              return error == null ? e : new Entry(e.name(), null, error);
            })
            .toList();
    return new AgentCatalog(
        validated, workspace, config, secrets, redactor, tools, serverAvailable, validCron);
  }

  /**
   * Runtime registration from an AGENT.md file, reusing the exact startup derivation and validation
   * pipeline.
   */
  public AgentProfile register(Path agentDefinitionFile) {
    Objects.requireNonNull(agentDefinitionFile, "agentDefinitionFile");
    if (workspace == null || config == null || secrets == null) {
      throw OryxError.configuration("agent catalog runtime context");
    }
    AgentProfile derived =
        new AgentDefinitionReader().derive(workspace, agentDefinitionFile, config, secrets);
    validateAttachedConstraints(derived);
    entries.put(derived.name(), new Entry(derived.name(), derived, null));
    return derived;
  }

  /**
   * Runtime registration of a derived AgentProfile, reusing the exact startup provider/tool/cron
   * validation logic.
   */
  public void register(AgentProfile profile) {
    Objects.requireNonNull(profile, "profile");
    if (profile.name() == null || !profile.name().matches("[a-z0-9][a-z0-9-]{0,63}")) {
      throw OryxError.configuration("agent.name must match directory");
    }
    AgentDefinitionReader.validateProvider(config, profile.providerName());
    for (AgentProfile.Schedule schedule : profile.schedules()) {
      CronSyntax.validate(schedule.cron());
    }
    validateAttachedConstraints(profile);
    SkillConsistencyChecker.check(profile, null);
    entries.put(profile.name(), new Entry(profile.name(), profile, null));
  }

  private void validateAttachedConstraints(AgentProfile profile) {
    if (tools != null && serverAvailable != null) {
      ConfigDiagnostics toolError = checkTools(profile, tools, serverAvailable);
      if (toolError != null) {
        throw new OryxError(toolError.code(), toolError.safeMessage());
      }
    }
    if (validCron != null) {
      ConfigDiagnostics cronError = checkSchedules(profile, validCron);
      if (cronError != null) {
        throw new OryxError(cronError.code(), cronError.safeMessage());
      }
    }
  }

  private static ConfigDiagnostics checkTools(
      AgentProfile profile, ToolRegistryPort tools, Predicate<String> serverAvailable) {
    boolean valid =
        profile.mcpServers().stream().allMatch(serverAvailable)
            && profile.tools().stream()
                .allMatch(name -> {
                  var tool = tools.find(name);
                  return tool != null
                      && (tool.descriptor().serverId() == null
                          || profile.mcpServers().contains(tool.descriptor().serverId()));
                });
    return valid
        ? null
        : new ConfigDiagnostics(
            "AGENT_UNAVAILABLE",
            "agent.tools/mcp_servers",
            "An explicitly selected tool or MCP server is unavailable");
  }

  private static ConfigDiagnostics checkSchedules(
      AgentProfile profile, Predicate<String> validCron) {
    boolean valid = profile.schedules().stream().allMatch(s -> validCron.test(s.cron()));
    return valid
        ? null
        : new ConfigDiagnostics(
            "AGENT_UNAVAILABLE",
            "agent.schedules.cron",
            "Schedule cron is not supported by the runtime");
  }

  public boolean exists(String name) {
    return name != null && entries.containsKey(name);
  }

  public AgentProfile find(String name) {
    if (name == null) {
      return null;
    }
    var entry = entries.get(name);
    return entry != null && entry.available() ? entry.profile() : null;
  }

  public boolean remove(String name) {
    if (name == null) {
      return false;
    }
    return entries.remove(name) != null;
  }

  public List<Entry> entries() {
    if (invalidDirectoryEntries.isEmpty()) {
      return List.copyOf(entries.values());
    }
    var all = new ArrayList<Entry>(invalidDirectoryEntries.size() + entries.size());
    all.addAll(invalidDirectoryEntries);
    all.addAll(entries.values());
    return List.copyOf(all);
  }

  public AgentProfile require(String name) {
    if (name == null) {
      throw new OryxError("AGENT_UNAVAILABLE", "Agent name is not configured");
    }
    var entry = entries.get(name);
    if (entry == null
        && INVALID_DIRECTORY_NAME.equals(name)
        && !invalidDirectoryEntries.isEmpty()) {
      entry = invalidDirectoryEntries.getFirst();
    }
    if (entry == null) {
      throw new OryxError("AGENT_UNAVAILABLE", "Agent name is not configured");
    }
    if (!entry.available()) {
      throw new OryxError("AGENT_UNAVAILABLE", entry.error().safeMessage());
    }
    return entry.profile();
  }
}
