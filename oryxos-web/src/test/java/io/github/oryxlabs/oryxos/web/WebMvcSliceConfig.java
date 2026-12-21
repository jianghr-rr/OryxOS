package io.github.oryxlabs.oryxos.web;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.oryxlabs.oryxos.core.runtime.TimeSource;
import io.github.oryxlabs.oryxos.core.security.Redactor;
import io.github.oryxlabs.oryxos.web.api.ApiExceptionHandler;
import io.github.oryxlabs.oryxos.web.api.PublicDtoMapper;
import io.github.oryxlabs.oryxos.web.execution.HttpExecutionAdapter;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MvcResult;

/** Minimal Spring Boot slice configuration for offline {@code @WebMvcTest} verification. */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import(ApiExceptionHandler.class)
class WebMvcSliceConfig {

  @Bean
  Redactor redactor() {
    return new Redactor();
  }

  @Bean
  PublicDtoMapper publicDtoMapper(Redactor redactor) {
    return new PublicDtoMapper(redactor);
  }

  @Bean(destroyMethod = "close")
  HttpExecutionAdapter httpExecutionAdapter(
      PublicDtoMapper mapper, ApiExceptionHandler errors, ObjectMapper json) {
    return new HttpExecutionAdapter(TimeSource.system(), mapper, errors, json);
  }

  static void awaitAsyncCompletion(MvcResult result) throws InterruptedException {
    MockHttpServletRequest request = result.getRequest();
    assertNotNull(
        request.getAsyncContext(),
        "Expected servlet async execution to be started before awaiting completion");
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (request.isAsyncStarted() && System.nanoTime() < deadline) {
      Thread.sleep(5);
    }
    assertFalse(request.isAsyncStarted(), "Async servlet response did not complete within 5s");
  }
}
