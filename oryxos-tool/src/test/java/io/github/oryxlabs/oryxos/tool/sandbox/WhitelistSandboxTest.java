package io.github.oryxlabs.oryxos.tool.sandbox;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.oryxlabs.oryxos.core.audit.AuditSink;
import io.github.oryxlabs.oryxos.core.audit.ModelCallRecord;
import io.github.oryxlabs.oryxos.core.audit.ToolCallRecord;
import io.github.oryxlabs.oryxos.core.execution.ExecutionContext;
import io.github.oryxlabs.oryxos.core.model.ToolCall;
import io.github.oryxlabs.oryxos.core.security.SecretResolver;
import io.github.oryxlabs.oryxos.core.tool.OryxTool;
import io.github.oryxlabs.oryxos.core.tool.ToolDescriptor;
import io.github.oryxlabs.oryxos.core.tool.ToolExecutor;
import io.github.oryxlabs.oryxos.core.tool.ToolResult;
import io.github.oryxlabs.oryxos.tool.ToolRegistry;
import io.github.oryxlabs.oryxos.tool.file.FileAccessPolicy;
import io.github.oryxlabs.oryxos.tool.http.HttpTargetPolicy;
import io.github.oryxlabs.oryxos.tool.policy.ToolPolicy;
import io.github.oryxlabs.oryxos.tool.shell.ProcessPolicy;
import io.github.oryxlabs.oryxos.tool.support.ToolFixture;
import io.github.oryxlabs.oryxos.tool.validation.ToolArgumentValidator;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Tag("us4-tools")
class WhitelistSandboxTest {
  @TempDir Path root;

  @Test
  @DisplayName("文件路径：白名单内放行、白名单外与同前缀误导目录拒绝")
  void filePath_allowsInsideRootAndRejectsOutsideRoot() {
    var sandbox = new WhitelistSandbox(List.of("/workspace"), List.of(), List.of());

    assertDoesNotThrow(
        () -> sandbox.enforce(new SandboxAction(ActionType.FILE_READ, "/workspace/report.txt")));
    assertDoesNotThrow(() ->
        sandbox.enforce(new SandboxAction(ActionType.FILE_WRITE, "/workspace/sub/output.md")));

    SandboxViolationException outside =
        assertThrows(
            SandboxViolationException.class,
            () -> sandbox.enforce(new SandboxAction(ActionType.FILE_READ, "/outside/secret.txt")));
    assertEquals("TARGET_DENIED", outside.code());

    assertThrows(
        SandboxViolationException.class,
        () ->
            sandbox.enforce(new SandboxAction(ActionType.FILE_READ, "/workspace-evil/secret.txt")));
    assertThrows(
        SandboxViolationException.class,
        () -> sandbox.enforce(new SandboxAction(ActionType.FILE_READ, "   ")));
    assertThrows(
        SandboxViolationException.class,
        () -> sandbox.enforce(new SandboxAction(ActionType.FILE_WRITE, null)));
  }

  @Test
  @DisplayName("相对路径穿越必须被拦")
  void relativePathTraversal_mustBeBlocked() {
    var sandbox = new WhitelistSandbox(List.of("/workspace"), List.of(), List.of());

    assertThrows(
        SandboxViolationException.class,
        () ->
            sandbox.enforce(
                new SandboxAction(ActionType.FILE_READ, "/workspace/../../outside/secret.txt")));
    assertThrows(
        SandboxViolationException.class,
        () ->
            sandbox.enforce(
                new SandboxAction(ActionType.FILE_WRITE, "/workspace/nested/../../outside.txt")));
  }

  @Test
  @DisplayName("Shell 命令：白名单内放行、白名单外拒绝、前导空格与大小写变体处理")
  void shellCommand_handlesAllowedRejectedLeadingWhitespaceAndCaseVariants() {
    var sandbox = new WhitelistSandbox(List.of(), List.of("ls", "echo"), List.of());

    assertDoesNotThrow(
        () -> sandbox.enforce(new SandboxAction(ActionType.SHELL_COMMAND, "ls -la")));
    assertDoesNotThrow(
        () -> sandbox.enforce(new SandboxAction(ActionType.SHELL_COMMAND, "   ls -la")));
    assertDoesNotThrow(
        () -> sandbox.enforce(new SandboxAction(ActionType.SHELL_COMMAND, "\techo hello")));

    SandboxViolationException denied =
        assertThrows(
            SandboxViolationException.class,
            () -> sandbox.enforce(new SandboxAction(ActionType.SHELL_COMMAND, "rm -rf /")));
    assertEquals("TARGET_DENIED", denied.code());

    assertThrows(
        SandboxViolationException.class,
        () -> sandbox.enforce(new SandboxAction(ActionType.SHELL_COMMAND, "LS -la")));
    assertThrows(
        SandboxViolationException.class,
        () -> sandbox.enforce(new SandboxAction(ActionType.SHELL_COMMAND, "   rm -rf /")));
    assertThrows(
        SandboxViolationException.class,
        () -> sandbox.enforce(new SandboxAction(ActionType.SHELL_COMMAND, "   ")));
    assertThrows(
        SandboxViolationException.class,
        () -> sandbox.enforce(new SandboxAction(ActionType.SHELL_COMMAND, null)));
  }

  @Test
  @DisplayName("通配符域名_不能被形似域名绕过")
  void wildcardDomain_cannotBeBypassedByLookalikeDomain() {
    var sandbox =
        new WhitelistSandbox(List.of(), List.of(), List.of("*.example.com", "trusted.internal"));

    assertDoesNotThrow(() ->
        sandbox.enforce(new SandboxAction(ActionType.HTTP_REQUEST, "https://api.example.com/x")));
    assertDoesNotThrow(() ->
        sandbox.enforce(new SandboxAction(ActionType.HTTP_REQUEST, "https://API.EXAMPLE.COM/v2")));
    assertDoesNotThrow(() ->
        sandbox.enforce(
            new SandboxAction(ActionType.HTTP_REQUEST, "https://trusted.internal/health")));

    SandboxViolationException lookalike =
        assertThrows(
            SandboxViolationException.class,
            () ->
                sandbox.enforce(
                    new SandboxAction(ActionType.HTTP_REQUEST, "https://evil-example.com/x")));
    assertEquals("TARGET_DENIED", lookalike.code());

    assertThrows(
        SandboxViolationException.class,
        () -> sandbox.enforce(new SandboxAction(ActionType.HTTP_REQUEST, "https://example.com/x")));
    assertThrows(
        SandboxViolationException.class,
        () -> sandbox.enforce(new SandboxAction(ActionType.HTTP_REQUEST, "https://other.org/x")));
    assertThrows(
        SandboxViolationException.class,
        () -> sandbox.enforce(new SandboxAction(ActionType.HTTP_REQUEST, "file:///etc/passwd")));
    assertThrows(
        SandboxViolationException.class,
        () -> sandbox.enforce(new SandboxAction(ActionType.HTTP_REQUEST, "not a valid uri")));
  }

  @Test
  @DisplayName("白名单配置为空时全部动作默认拒绝（fail-closed）")
  void emptyAllowlists_denyAllActionsFailClosed() {
    var sandbox = new WhitelistSandbox(List.of(), List.of(), List.of());

    assertThrows(
        SandboxViolationException.class,
        () -> sandbox.enforce(new SandboxAction(ActionType.FILE_READ, "/workspace/a.txt")));
    assertThrows(
        SandboxViolationException.class,
        () -> sandbox.enforce(new SandboxAction(ActionType.FILE_WRITE, "/workspace/a.txt")));
    assertThrows(
        SandboxViolationException.class,
        () -> sandbox.enforce(new SandboxAction(ActionType.SHELL_COMMAND, "ls")));
    assertThrows(
        SandboxViolationException.class,
        () ->
            sandbox.enforce(
                new SandboxAction(ActionType.HTTP_REQUEST, "https://api.example.com/x")));
  }

  @Test
  @DisplayName("生产策略收口与 ToolExecutor 零改动复用失败审计")
  void policyBackedSandbox_enforcesReadWriteSeparationAndAuditsViaToolExecutor() throws Exception {
    try (var fixture = new ToolFixture(root)) {
      Files.createDirectories(root.resolve("readonly"));
      Files.createDirectories(root.resolve("output"));
      Files.writeString(root.resolve("readonly/doc.txt"), "hello");
      var ctx = fixture.context("sandbox-agent");

      var filePolicy = new FileAccessPolicy(root, List.of("readonly"), List.of("output"));
      var processPolicy =
          new ProcessPolicy(
              root,
              Map.of("allowed_commands", List.of("/usr/bin/python3")),
              new SecretResolver(Map.of(), root.resolve("none"), ctx.redactor()));
      var httpPolicy =
          new HttpTargetPolicy(List.of(new HttpTargetPolicy.Target("http", "127.0.0.1", 8080)));
      Sandbox sandbox = new WhitelistSandbox(filePolicy, processPolicy, httpPolicy);

      assertDoesNotThrow(
          () -> sandbox.enforce(new SandboxAction(ActionType.FILE_READ, "readonly/doc.txt")));
      assertThrows(
          SandboxViolationException.class,
          () -> sandbox.enforce(new SandboxAction(ActionType.FILE_WRITE, "readonly/doc.txt")));
      assertDoesNotThrow(
          () -> sandbox.enforce(new SandboxAction(ActionType.SHELL_COMMAND, "/usr/bin/python3")));
      assertThrows(
          SandboxViolationException.class,
          () -> sandbox.enforce(new SandboxAction(ActionType.SHELL_COMMAND, "/bin/sh")));
      assertDoesNotThrow(() ->
          sandbox.enforce(new SandboxAction(ActionType.HTTP_REQUEST, "http://127.0.0.1:8080/ok")));
      assertThrows(
          SandboxViolationException.class,
          () ->
              sandbox.enforce(
                  new SandboxAction(ActionType.HTTP_REQUEST, "http://127.0.0.1:9999/no")));

      var ioCount = new AtomicInteger();
      OryxTool guardedTool =
          new OryxTool() {
            @Override
            public ToolDescriptor descriptor() {
              return new ToolDescriptor(
                  "guarded_probe",
                  "Probe tool guarded by Sandbox",
                  "{\"type\":\"object\",\"properties\":{\"cmd\":{\"type\":\"string\"}},\"required\":[\"cmd\"],\"additionalProperties\":false}",
                  true,
                  false,
                  null,
                  null);
            }

            @Override
            public void authorize(Map<String, Object> arguments, ExecutionContext context) {
              sandbox.enforce(
                  new SandboxAction(ActionType.SHELL_COMMAND, (String) arguments.get("cmd")));
            }

            @Override
            public ToolResult execute(Map<String, Object> arguments, ExecutionContext context) {
              ioCount.incrementAndGet();
              return ToolResult.success("executed");
            }
          };

      fixture.tools = List.of("guarded_probe");
      var probeCtx = fixture.context("sandbox-agent");
      var auditRecords = new ArrayList<ToolCallRecord>();
      AuditSink sink =
          new AuditSink() {
            @Override
            public void modelCall(ModelCallRecord record) {}

            @Override
            public void toolCall(ToolCallRecord record) {
              auditRecords.add(record);
            }
          };
      var registry =
          new ToolRegistry(List.of(guardedTool), new ToolArgumentValidator(), new ToolPolicy());
      var executor = new ToolExecutor(registry, sink, duration -> {});

      var attempt =
          executor.execute(
              probeCtx,
              new ToolCall(
                  "call-deny-1", "guarded_probe", "guarded_probe", "{\"cmd\":\"/bin/sh\"}"));

      assertEquals(ToolResult.Outcome.DENIED, attempt.result().outcome());
      assertEquals("TARGET_DENIED", attempt.result().errorCode());
      assertEquals(0, attempt.result().attemptCount());
      assertEquals(0, ioCount.get());
      assertEquals(1, auditRecords.size());
      assertEquals("DENIED", auditRecords.get(0).status());
      assertEquals("TARGET_DENIED", auditRecords.get(0).errorCode());
      assertNotNull(auditRecords.get(0).resultRedacted());
      assertTrue(!auditRecords.get(0).resultRedacted().isBlank());
    }
  }
}
