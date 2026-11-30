package io.github.oryxlabs.oryxos.tool.notify;

import io.github.oryxlabs.oryxos.core.execution.ExecutionContext;
import io.github.oryxlabs.oryxos.core.tool.OryxTool;
import io.github.oryxlabs.oryxos.core.tool.ToolDescriptor;
import io.github.oryxlabs.oryxos.core.tool.ToolResult;
import io.github.oryxlabs.oryxos.tool.sandbox.ActionType;
import io.github.oryxlabs.oryxos.tool.sandbox.Sandbox;
import io.github.oryxlabs.oryxos.tool.sandbox.SandboxAction;
import java.util.Map;

/**
 * Built-in {@code notify} tool backed by a channel-neutral {@link NotifyChannelAdapter}.
 *
 * <p>Resolves outbound targets from the current agent profile's {@code notify_channels}
 * configuration and delegates destination authorization before delivery.
 */
public final class NotifyTool implements OryxTool {
  private final NotificationTargetResolver targets;
  private final NotifyChannelAdapter adapter;
  private final Sandbox sandbox;

  public NotifyTool(NotificationTargetResolver targets, NotifyChannelAdapter adapter) {
    this(targets, adapter, null);
  }

  public NotifyTool(
      NotificationTargetResolver targets, NotifyChannelAdapter adapter, Sandbox sandbox) {
    this.targets = targets;
    this.adapter = adapter;
    this.sandbox = sandbox;
  }

  @Override
  public ToolDescriptor descriptor() {
    return staticDescriptor();
  }

  public static ToolDescriptor staticDescriptor() {
    return new ToolDescriptor(
        "notify",
        "Send content to a notification target declared by this Agent",
        "{\"type\":\"object\",\"properties\":{\"content\":{\"type\":\"string\",\"minLength\":1},\"targetName\":{\"type\":\"string\",\"minLength\":1}},\"required\":[\"content\"],\"additionalProperties\":false}",
        false,
        true,
        null,
        null);
  }

  @Override
  public void authorize(Map<String, Object> a, ExecutionContext c) {
    NotifyTarget target = targets.resolve(c.agent(), a.get("targetName")).toNotifyTarget();
    enforceSandbox(target);
    adapter.authorize(target);
  }

  @Override
  public ToolResult execute(Map<String, Object> a, ExecutionContext c) {
    NotifyTarget target = targets.resolve(c.agent(), a.get("targetName")).toNotifyTarget();
    enforceSandbox(target);
    return adapter.send(target, (String) a.get("content"), c);
  }

  private void enforceSandbox(NotifyTarget target) {
    if (sandbox != null && target.config().get("url") instanceof String url && !url.isBlank()) {
      sandbox.enforce(new SandboxAction(ActionType.HTTP_REQUEST, url));
    }
  }
}
