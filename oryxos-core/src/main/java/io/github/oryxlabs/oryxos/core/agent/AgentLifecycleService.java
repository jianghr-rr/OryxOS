package io.github.oryxlabs.oryxos.core.agent;

import io.github.oryxlabs.oryxos.core.config.ProviderDefinition;
import io.github.oryxlabs.oryxos.core.config.RuntimeConfig;
import io.github.oryxlabs.oryxos.core.config.SafeYaml;
import io.github.oryxlabs.oryxos.core.error.OryxError;
import io.github.oryxlabs.oryxos.core.schedule.ScheduleCoordinator;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

/**
 * Orchestrates Agent CRUD lifecycle across AgentStore, AgentCatalog, and ScheduleCoordinator
 * without any Spring dependency.
 */
public final class AgentLifecycleService {
  private static final Pattern VALID_NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");

  public record ProviderSpec(String name, String model) {}

  public record ScheduleSpec(
      String id,
      String cron,
      String timezone,
      String message,
      Boolean enabled,
      Integer maxDurationSeconds) {}

  public record CreateCommand(
      String name,
      String description,
      String trigger,
      List<String> requiredTools,
      String skillContent,
      ProviderSpec provider,
      List<String> tools,
      List<String> mcpServers,
      String webhookUrl,
      Map<String, Map<String, Object>> notifyChannels,
      String defaultTarget,
      List<ScheduleSpec> schedules,
      Integer maxIterations,
      Integer maxHistoryTurns) {}

  public record UpdateCommand(
      String description,
      String trigger,
      List<String> requiredTools,
      String skillContent,
      ProviderSpec provider,
      List<String> tools,
      List<String> mcpServers,
      String webhookUrl,
      Map<String, Map<String, Object>> notifyChannels,
      String defaultTarget,
      List<ScheduleSpec> schedules,
      Integer maxIterations,
      Integer maxHistoryTurns) {}

  public record AgentView(
      String name,
      String description,
      String trigger,
      List<String> requiredTools,
      String skillContent,
      String providerName,
      String model,
      List<String> tools,
      List<String> mcpServers,
      List<String> notifyChannels,
      String webhookUrl,
      String defaultTarget,
      List<AgentProfile.Schedule> schedules,
      int maxIterations,
      int maxHistoryTurns,
      boolean available,
      String errorMessage) {}

  private final Supplier<AgentCatalog> catalogSupplier;
  private final ScheduleCoordinator scheduler;
  private final AgentStore store;
  private final Supplier<RuntimeConfig> configSupplier;
  private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();

  public AgentLifecycleService(
      AgentCatalog catalog, ScheduleCoordinator scheduler, AgentStore store, RuntimeConfig config) {
    this(() -> catalog, scheduler, store, () -> config);
  }

  public AgentLifecycleService(
      Supplier<AgentCatalog> catalogSupplier,
      ScheduleCoordinator scheduler,
      AgentStore store,
      Supplier<RuntimeConfig> configSupplier) {
    this.catalogSupplier = Objects.requireNonNull(catalogSupplier, "catalogSupplier");
    this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    this.store = Objects.requireNonNull(store, "store");
    this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
  }

  public AgentView create(CreateCommand cmd) {
    if (cmd == null) {
      throw new OryxError("INVALID_INPUT", "Request body is required");
    }
    String name = requireValidName(cmd.name());
    if (cmd.skillContent() == null || cmd.skillContent().isBlank()) {
      throw new OryxError("INVALID_INPUT", "skill_content is required");
    }
    ReentrantLock lock = locks.computeIfAbsent(name, ignored -> new ReentrantLock());
    lock.lock();
    try {
      AgentCatalog catalog = requireCatalog();
      if (catalog.exists(name)) {
        throw new OryxError("AGENT_ALREADY_EXISTS", "Agent already exists: " + name);
      }

      RuntimeConfig config = configSupplier.get();
      Map<String, Object> frontmatter = buildFrontmatter(name, cmd, config);
      String markdown = renderMarkdown(frontmatter, cmd.skillContent());

      Path agentFile = store.write(name, markdown);
      boolean registered = false;
      try {
        AgentProfile profile = catalog.register(agentFile);
        if (profile == null) {
          throw new OryxError("INVALID_CONFIG", "Agent registration returned no profile");
        }
        registered = true;
        if (!profile.schedules().isEmpty()) {
          scheduler.registerProfile(profile);
        }
        return toView(profile, frontmatter, cmd.skillContent());
      } catch (RuntimeException e) {
        try {
          store.delete(agentFile);
        } catch (RuntimeException cleanupError) {
          e.addSuppressed(cleanupError);
        }
        if (registered) {
          try {
            catalog.remove(name);
          } catch (RuntimeException cleanupError) {
            e.addSuppressed(cleanupError);
          }
        }
        throw e;
      }
    } finally {
      lock.unlock();
    }
  }

  public List<AgentCatalog.Entry> list() {
    return requireCatalog().entries();
  }

  public AgentView get(String name) {
    String safeName = requireValidName(name);
    AgentCatalog catalog = requireCatalog();
    AgentProfile existing = requireExisting(catalog, safeName);
    ParsedMarkdown parsed = readParsed(safeName);
    return toView(existing, parsed.frontmatter(), parsed.body());
  }

  public AgentView update(String name, UpdateCommand cmd) {
    if (cmd == null) {
      throw new OryxError("INVALID_INPUT", "Request body is required");
    }
    String safeName = requireValidName(name);
    ReentrantLock lock = locks.computeIfAbsent(safeName, ignored -> new ReentrantLock());
    lock.lock();
    try {
      AgentCatalog catalog = requireCatalog();
      AgentProfile existing = requireExisting(catalog, safeName);

      String backupRaw = store.readRaw(safeName);
      ParsedMarkdown current = parseMarkdown(backupRaw);
      Map<String, Object> merged = new LinkedHashMap<>(current.frontmatter());
      RuntimeConfig config = configSupplier.get();
      applyUpdate(merged, cmd, config);

      String nextBody = cmd.skillContent() != null ? cmd.skillContent() : current.body();
      if (nextBody.isBlank()) {
        throw new OryxError("INVALID_INPUT", "skill_content must not be blank");
      }

      String updatedMarkdown = renderMarkdown(merged, nextBody);
      Path agentFile = store.write(safeName, updatedMarkdown);
      boolean catalogUpdated = false;
      boolean schedulesUnregistered = false;
      try {
        AgentProfile updated = catalog.register(agentFile);
        if (updated == null) {
          throw new OryxError("INVALID_CONFIG", "Agent registration returned no profile");
        }
        catalogUpdated = true;
        boolean schedulesChanged = !existing.schedules().equals(updated.schedules());
        if (schedulesChanged) {
          scheduler.unregisterProfile(existing);
          schedulesUnregistered = true;
          if (!updated.schedules().isEmpty()) {
            scheduler.registerProfile(updated);
          }
        }
        return toView(updated, merged, nextBody);
      } catch (RuntimeException e) {
        try {
          Path restoredFile = store.write(safeName, backupRaw);
          if (catalogUpdated) {
            catalog.register(restoredFile);
          }
          if (schedulesUnregistered && !existing.schedules().isEmpty()) {
            scheduler.registerProfile(existing);
          }
        } catch (RuntimeException rollbackError) {
          e.addSuppressed(rollbackError);
        }
        throw e;
      }
    } finally {
      lock.unlock();
    }
  }

  public void delete(String name) {
    String safeName = requireValidName(name);
    ReentrantLock lock = locks.computeIfAbsent(safeName, ignored -> new ReentrantLock());
    lock.lock();
    try {
      AgentCatalog catalog = requireCatalog();
      AgentProfile existing = requireExisting(catalog, safeName);
      scheduler.unregisterProfile(existing);
      catalog.remove(safeName);
      store.archive(safeName);
    } finally {
      lock.unlock();
    }
  }

  private AgentCatalog requireCatalog() {
    AgentCatalog catalog = catalogSupplier.get();
    if (catalog == null) {
      throw new OryxError("INVALID_CONFIG", "Runtime configuration is unavailable");
    }
    return catalog;
  }

  private static AgentProfile requireExisting(AgentCatalog catalog, String name) {
    AgentProfile existing = catalog.find(name);
    if (existing == null) {
      throw new OryxError("NOT_FOUND", "Agent does not exist: " + name);
    }
    return existing;
  }

  private static List<String> copyNonNullStrings(List<String> raw, String field) {
    var out = new ArrayList<String>(raw.size());
    for (String item : raw) {
      if (item == null || item.isBlank()) {
        throw new OryxError("INVALID_INPUT", field + " must not contain null or blank entries");
      }
      out.add(item);
    }
    return List.copyOf(out);
  }

  private static String requireValidName(String name) {
    if (name == null || !VALID_NAME.matcher(name).matches()) {
      throw new OryxError("INVALID_INPUT", "Agent name must match [a-z0-9][a-z0-9-]{0,63}");
    }
    return name;
  }

  private Map<String, Object> buildFrontmatter(
      String name, CreateCommand cmd, RuntimeConfig config) {
    var map = new LinkedHashMap<String, Object>();
    map.put("schema_version", 1);
    map.put("name", name);
    map.put("description", cmd.description() != null ? cmd.description() : "");
    if (cmd.trigger() != null && !cmd.trigger().isBlank()) {
      map.put("trigger", cmd.trigger().trim());
    }
    if (cmd.requiredTools() != null && !cmd.requiredTools().isEmpty()) {
      map.put("required_tools", copyNonNullStrings(cmd.requiredTools(), "required_tools"));
    }
    map.put("provider", resolveProvider(cmd.provider(), config));
    map.put("tools", cmd.tools() != null ? copyNonNullStrings(cmd.tools(), "tools") : List.of());
    if (cmd.mcpServers() != null && !cmd.mcpServers().isEmpty()) {
      map.put("mcp_servers", copyNonNullStrings(cmd.mcpServers(), "mcp_servers"));
    }
    applyNotifyConfig(map, cmd.webhookUrl(), cmd.notifyChannels(), cmd.defaultTarget());
    if (cmd.schedules() != null && !cmd.schedules().isEmpty()) {
      map.put("schedules", toScheduleMaps(cmd.schedules(), config));
    }
    var settings = new LinkedHashMap<String, Object>();
    settings.put("max_iterations", cmd.maxIterations() != null ? cmd.maxIterations() : 10);
    settings.put("max_history_turns", cmd.maxHistoryTurns() != null ? cmd.maxHistoryTurns() : 20);
    map.put("settings", settings);
    return map;
  }

  private void applyUpdate(Map<String, Object> target, UpdateCommand cmd, RuntimeConfig config) {
    target.put("schema_version", 1);
    if (cmd.description() != null) {
      target.put("description", cmd.description());
    }
    if (cmd.trigger() != null) {
      if (cmd.trigger().isBlank()) {
        target.remove("trigger");
      } else {
        target.put("trigger", cmd.trigger().trim());
      }
    }
    if (cmd.requiredTools() != null) {
      if (cmd.requiredTools().isEmpty()) {
        target.remove("required_tools");
      } else {
        target.put("required_tools", copyNonNullStrings(cmd.requiredTools(), "required_tools"));
      }
    }
    if (cmd.provider() != null) {
      target.put("provider", resolveProvider(cmd.provider(), config));
    }
    if (cmd.tools() != null) {
      target.put("tools", copyNonNullStrings(cmd.tools(), "tools"));
    }
    if (cmd.mcpServers() != null) {
      if (cmd.mcpServers().isEmpty()) {
        target.remove("mcp_servers");
      } else {
        target.put("mcp_servers", copyNonNullStrings(cmd.mcpServers(), "mcp_servers"));
      }
    }
    if (cmd.webhookUrl() != null || cmd.notifyChannels() != null || cmd.defaultTarget() != null) {
      applyNotifyConfig(target, cmd.webhookUrl(), cmd.notifyChannels(), cmd.defaultTarget());
    }
    if (cmd.schedules() != null) {
      if (cmd.schedules().isEmpty()) {
        target.remove("schedules");
      } else {
        target.put("schedules", toScheduleMaps(cmd.schedules(), config));
      }
    }
    if (cmd.maxIterations() != null || cmd.maxHistoryTurns() != null) {
      var settings = new LinkedHashMap<String, Object>();
      if (target.get("settings") instanceof Map<?, ?> existingSettings) {
        existingSettings.forEach((k, v) -> settings.put(String.valueOf(k), v));
      }
      if (cmd.maxIterations() != null) {
        settings.put("max_iterations", cmd.maxIterations());
      }
      if (cmd.maxHistoryTurns() != null) {
        settings.put("max_history_turns", cmd.maxHistoryTurns());
      }
      target.put("settings", settings);
    }
  }

  private static Map<String, Object> resolveProvider(ProviderSpec spec, RuntimeConfig config) {
    String providerName = spec != null ? spec.name() : null;
    String model = spec != null ? spec.model() : null;
    if ((providerName == null || providerName.isBlank()) && config != null) {
      providerName =
          config.providers().values().stream()
              .filter(ProviderDefinition::available)
              .map(ProviderDefinition::name)
              .findFirst()
              .orElse(null);
    }
    if (providerName == null || providerName.isBlank()) {
      throw new OryxError("INVALID_INPUT", "provider.name is required");
    }
    if (model == null || model.isBlank()) {
      model = defaultModelFor(providerName, config);
    }
    var provider = new LinkedHashMap<String, Object>();
    provider.put("name", providerName);
    provider.put("model", model);
    return provider;
  }

  private static String defaultModelFor(String providerName, RuntimeConfig config) {
    if (config != null) {
      ProviderDefinition def = config.providers().get(providerName);
      if (def != null && def.options() != null) {
        Object configured = def.options().get("default_model");
        if (configured instanceof String s && !s.isBlank()) {
          return s;
        }
      }
    }
    if ("deepseek".equalsIgnoreCase(providerName)) {
      return "deepseek-chat";
    }
    return "default";
  }

  private static void applyNotifyConfig(
      Map<String, Object> target,
      String webhookUrl,
      Map<String, Map<String, Object>> notifyChannels,
      String defaultTarget) {
    if (notifyChannels != null) {
      if (notifyChannels.isEmpty()) {
        target.remove("notify_channels");
        target.remove("default_target");
      } else {
        target.put("notify_channels", notifyChannels);
        if (defaultTarget != null && !defaultTarget.isBlank()) {
          target.put("default_target", defaultTarget);
        }
      }
      return;
    }
    if (webhookUrl != null) {
      if (webhookUrl.isBlank()) {
        target.remove("notify_channels");
        target.remove("default_target");
        return;
      }
      var channel = new LinkedHashMap<String, Object>();
      channel.put("type", "webhook");
      channel.put("url", webhookUrl.trim());
      var textObj = new LinkedHashMap<String, Object>();
      textObj.put("content", "{{message}}");
      var payload = new LinkedHashMap<String, Object>();
      payload.put("msgtype", "text");
      payload.put("text", textObj);
      channel.put("payload", payload);
      var ack = new LinkedHashMap<String, Object>();
      ack.put("mode", "http_2xx");
      channel.put("acknowledgement", ack);
      var channels = new LinkedHashMap<String, Object>();
      channels.put("default", channel);
      target.put("notify_channels", channels);
      target.put("default_target", "default");
    }
  }

  private static List<Map<String, Object>> toScheduleMaps(
      List<ScheduleSpec> specs, RuntimeConfig config) {
    ZoneId defaultZone = config != null ? config.timezone() : ZoneId.of("Asia/Shanghai");
    var result = new ArrayList<Map<String, Object>>(specs.size());
    for (ScheduleSpec spec : specs) {
      if (spec == null) {
        throw new OryxError("INVALID_INPUT", "Schedule entry must not be null");
      }
      var item = new LinkedHashMap<String, Object>();
      item.put("id", spec.id());
      item.put("cron", spec.cron());
      item.put(
          "timezone",
          spec.timezone() != null && !spec.timezone().isBlank()
              ? spec.timezone()
              : defaultZone.getId());
      item.put("message", spec.message());
      item.put("enabled", spec.enabled() != null ? spec.enabled() : Boolean.TRUE);
      item.put(
          "max_duration_seconds",
          spec.maxDurationSeconds() != null ? spec.maxDurationSeconds() : 60);
      result.add(item);
    }
    return result;
  }

  private static String renderMarkdown(Map<String, Object> frontmatter, String body) {
    DumperOptions options = new DumperOptions();
    options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
    options.setPrettyFlow(true);
    options.setIndent(2);
    options.setAllowUnicode(true);
    String yamlText = new Yaml(options).dump(frontmatter);
    String normalizedBody = body == null ? "" : body.replace("\r\n", "\n").stripLeading();
    return "---\n"
        + yamlText
        + "---\n\n"
        + normalizedBody
        + (normalizedBody.endsWith("\n") ? "" : "\n");
  }

  private record ParsedMarkdown(Map<String, Object> frontmatter, String body) {}

  private ParsedMarkdown readParsed(String name) {
    try {
      return parseMarkdown(store.readRaw(name));
    } catch (OryxError e) {
      if ("NOT_FOUND".equals(e.code())) {
        return new ParsedMarkdown(Map.of(), "");
      }
      throw e;
    }
  }

  private static ParsedMarkdown parseMarkdown(String raw) {
    String source = raw.replace("\r\n", "\n");
    if (!source.startsWith("---\n")) {
      throw OryxError.configuration("AGENT.md frontmatter");
    }
    int end = source.indexOf("\n---", 4);
    if (end < 0) {
      throw OryxError.configuration("AGENT.md frontmatter");
    }
    Map<String, Object> frontmatter =
        SafeYaml.document(
                source.substring(4, end).getBytes(StandardCharsets.UTF_8), "AGENT.md frontmatter")
            .values();
    String body = source.substring(Math.min(end + 5, source.length())).stripLeading();
    return new ParsedMarkdown(frontmatter, body);
  }

  private static AgentView toView(
      AgentProfile profile, Map<String, Object> frontmatter, String body) {
    String trigger = frontmatter.get("trigger") instanceof String s ? s : null;
    List<String> requiredTools = extractStringList(frontmatter.get("required_tools"));
    String defaultTarget = frontmatter.get("default_target") instanceof String s ? s : null;
    String webhookUrl = extractDefaultWebhookUrl(profile);
    return new AgentView(
        profile.name(),
        profile.description(),
        trigger,
        requiredTools,
        body == null ? "" : body.stripTrailing(),
        profile.providerName(),
        profile.model(),
        profile.tools(),
        profile.mcpServers(),
        List.copyOf(profile.notifyChannelNames()),
        webhookUrl,
        defaultTarget,
        profile.schedules(),
        profile.maxIterations(),
        profile.maxHistoryTurns(),
        true,
        null);
  }

  private static List<String> extractStringList(Object value) {
    if (!(value instanceof List<?> list)) {
      return List.of();
    }
    var out = new ArrayList<String>(list.size());
    for (Object item : list) {
      if (item instanceof String s) {
        out.add(s);
      }
    }
    return List.copyOf(out);
  }

  private static String extractDefaultWebhookUrl(AgentProfile profile) {
    if (profile.notifications().isEmpty()) {
      return null;
    }
    for (var entry : profile.notifications().values()) {
      if (entry.defaultTarget()) {
        return entry.urlReference();
      }
    }
    return profile.notifications().values().iterator().next().urlReference();
  }
}
