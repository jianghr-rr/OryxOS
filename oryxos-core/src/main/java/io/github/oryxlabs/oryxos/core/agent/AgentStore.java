package io.github.oryxlabs.oryxos.core.agent;

import java.nio.file.Path;

/** Persistence boundary for single-directory Agent definitions (.oryxos/agents/<name>/AGENT.md). */
public interface AgentStore {

  Path write(String name, String markdown);

  String readRaw(String name);

  void delete(Path agentFile);

  Path archive(String name);
}
