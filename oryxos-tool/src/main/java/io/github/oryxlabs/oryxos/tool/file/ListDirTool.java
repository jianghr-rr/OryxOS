package io.github.oryxlabs.oryxos.tool.file;

import io.github.oryxlabs.oryxos.core.execution.ExecutionContext;
import io.github.oryxlabs.oryxos.core.tool.*;
import io.github.oryxlabs.oryxos.tool.sandbox.ActionType;
import io.github.oryxlabs.oryxos.tool.sandbox.Sandbox;
import io.github.oryxlabs.oryxos.tool.sandbox.SandboxAction;
import io.github.oryxlabs.oryxos.tool.sandbox.WhitelistSandbox;
import java.nio.file.*;
import java.util.Map;
import java.util.Objects;

public final class ListDirTool implements OryxTool {
  private final FileAccessPolicy policy;
  private final Sandbox sandbox;

  public ListDirTool(FileAccessPolicy policy) {
    this(policy, new WhitelistSandbox(policy, null, null));
  }

  public ListDirTool(FileAccessPolicy policy, Sandbox sandbox) {
    this.policy = policy;
    this.sandbox = Objects.requireNonNull(sandbox, "sandbox");
  }

  public ToolDescriptor descriptor() {
    return staticDescriptor();
  }

  public static ToolDescriptor staticDescriptor() {
    return new ToolDescriptor(
        "list_dir",
        "List at most 1000 direct entries in an allowed directory",
        ReadFileTool.SCHEMA,
        true,
        false,
        null,
        null);
  }

  public void authorize(Map<String, Object> a, ExecutionContext c) {
    String rawPath = (String) a.get("path");
    sandbox.enforce(new SandboxAction(ActionType.FILE_READ, rawPath));
    policy.authorize(rawPath, false);
  }

  public ToolResult execute(Map<String, Object> a, ExecutionContext c) {
    String rawPath = (String) a.get("path");
    sandbox.enforce(new SandboxAction(ActionType.FILE_READ, rawPath));
    var path = policy.authorize(rawPath, false);
    c.dispatcher().check();
    try (var entries = Files.list(path)) {
      var names = entries.limit(1001).map(p -> p.getFileName().toString()).toList();
      return ToolResult.success(
          "truncated="
              + (names.size() > 1000)
              + "\n"
              + String.join("\n", names.stream().limit(1000).sorted().toList()));
    } catch (java.io.IOException e) {
      return ToolResult.failure(
          ToolResult.Outcome.ERROR, "DIRECTORY_READ_FAILED", "Cannot list the allowed directory");
    }
  }
}
