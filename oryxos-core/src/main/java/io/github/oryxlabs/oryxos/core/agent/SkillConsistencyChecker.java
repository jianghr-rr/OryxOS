package io.github.oryxlabs.oryxos.core.agent;

import io.github.oryxlabs.oryxos.core.config.SafeYaml;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Checks declared {@code required_tools} in AGENT.md and {@code skills/*.md} frontmatter against
 * the AgentProfile's granted {@code tools}, emitting warnings on missing grants without widening
 * permissions or blocking valid agents.
 */
final class SkillConsistencyChecker {
  private static final Logger LOG = LoggerFactory.getLogger(SkillConsistencyChecker.class);
  private static final int MAX_SKILL_BYTES = 1024 * 1024;

  private SkillConsistencyChecker() {}

  static void check(AgentProfile profile, Map<String, Object> agentFrontmatter) {
    Set<String> granted = Set.copyOf(profile.tools());
    if (agentFrontmatter != null && agentFrontmatter.containsKey("required_tools")) {
      checkRequiredTools(profile, "AGENT.md", agentFrontmatter.get("required_tools"), granted);
    }
    Path definition = profile.definition();
    if (definition == null || !Files.exists(definition)) {
      return;
    }
    Path agentDir = definition.getParent();
    if (agentDir == null || !Files.isDirectory(agentDir) || Files.isSymbolicLink(agentDir)) {
      return;
    }
    Path skillsDir = agentDir.resolve("skills");
    if (!Files.exists(skillsDir) || !Files.isDirectory(skillsDir)) {
      return;
    }
    if (Files.isSymbolicLink(skillsDir)) {
      LOG.warn(
          "Agent '{}' skipped symlinked skills directory during required_tools check",
          profile.name());
      return;
    }
    try {
      Path realAgentDir = agentDir.toRealPath();
      Path realSkillsDir = skillsDir.toRealPath();
      if (!realSkillsDir.startsWith(realAgentDir)) {
        LOG.warn(
            "Agent '{}' skipped skills directory outside agent root during required_tools check",
            profile.name());
        return;
      }
      try (var stream = Files.list(skillsDir)) {
        List<Path> files =
            stream
                .filter(p -> {
                  Path fileName = p.getFileName();
                  return fileName != null && fileName.toString().endsWith(".md");
                })
                .sorted()
                .toList();
        for (Path file : files) {
          checkSkillFile(profile, realSkillsDir, file, granted);
        }
      }
    } catch (IOException e) {
      LOG.warn("Agent '{}' could not scan skills directory for required_tools", profile.name());
    }
  }

  private static void checkSkillFile(
      AgentProfile profile, Path realSkillsDir, Path file, Set<String> granted) {
    Path fileName = file.getFileName();
    String source = "skills/" + (fileName == null ? "" : fileName);
    if (Files.isSymbolicLink(file) || !Files.isRegularFile(file)) {
      LOG.warn(
          "Agent '{}' skipped non-regular or symlinked skill file '{}'", profile.name(), source);
      return;
    }
    try {
      if (!file.toRealPath().startsWith(realSkillsDir)) {
        LOG.warn("Agent '{}' skipped skill file '{}' outside skills root", profile.name(), source);
        return;
      }
      byte[] bytes;
      try (var input = Files.newInputStream(file)) {
        bytes = input.readNBytes(MAX_SKILL_BYTES + 1);
      }
      if (bytes.length > MAX_SKILL_BYTES) {
        LOG.warn(
            "Agent '{}' skipped skill file '{}' exceeding 1 MiB size limit",
            profile.name(),
            source);
        return;
      }
      String text =
          StandardCharsets.UTF_8
              .newDecoder()
              .decode(ByteBuffer.wrap(bytes))
              .toString()
              .replace("\r\n", "\n");
      if (!text.startsWith("---\n")) {
        return;
      }
      int end = text.indexOf("\n---", 4);
      if (end < 0 || (end + 4 < text.length() && text.charAt(end + 4) != '\n')) {
        LOG.warn("Agent '{}' skill file '{}' has malformed frontmatter", profile.name(), source);
        return;
      }
      Map<String, Object> frontmatter =
          SafeYaml.document(
                  text.substring(4, end).getBytes(StandardCharsets.UTF_8), source + " frontmatter")
              .values();
      if (frontmatter.containsKey("required_tools")) {
        checkRequiredTools(profile, source, frontmatter.get("required_tools"), granted);
      }
    } catch (IOException | RuntimeException e) {
      LOG.warn(
          "Agent '{}' could not inspect required_tools in skill file '{}'", profile.name(), source);
    }
  }

  private static void checkRequiredTools(
      AgentProfile profile, String source, Object rawRequired, Set<String> granted) {
    if (!(rawRequired instanceof List<?> list)) {
      LOG.warn(
          "Agent '{}' skill source '{}' has non-list required_tools declaration",
          profile.name(),
          source);
      return;
    }
    Set<String> missing = new LinkedHashSet<>();
    for (Object item : list) {
      if (item instanceof String name && !name.isBlank() && !granted.contains(name)) {
        missing.add(name);
      }
    }
    if (!missing.isEmpty()) {
      LOG.warn(
          "Agent '{}' skill source '{}' requires tools {} that are not granted in agent.tools {}",
          profile.name(),
          source,
          new ArrayList<>(missing),
          profile.tools());
    }
  }
}
