package io.opencelium.core;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.testsupport.fixture.ShortSends;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Jayway JsonPath writes each value of a filter that it reads at the level TRACE, and each path that it evaluates at
 * the level DEBUG. A filter can compare with a personal value or a credential. The configuration of core keeps the
 * loggers below {@code com.jayway.jsonpath} at INFO, so a parent logger at TRACE, as an operator can set it to search
 * for a fault, writes no value of a filter to the log. The case reads a path with a filter and evaluates it against
 * the response of the external system, which has no part in the log either.
 */
@MongoIntegrationTest
@TestPropertySource(properties = "logging.level.com.jayway=TRACE")
class JsonPathLogTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, JsonPathLogTest.class, () -> dataDir);
	}

	@Autowired
	RequestClient client;

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void sendShowsNoValueOfAFilterInTheLogWhenTheParentLoggerOfJsonPathIsAtTrace(CapturedOutput output) {
		try (FakeExternalSystem externalSystem = new FakeExternalSystem()) {
			String filterValue = "Value-" + UUID.randomUUID();
			externalSystem.server()
				.stubFor(any(anyUrl())
					.willReturn(okJson("{\"users\":[{\"email\":\"" + filterValue + "\",\"id\":\"42\"}]}")));
			InvokerPath path = InvokerPath.parse("body.$.users[?(@.email == '" + filterValue + "')].id");
			PreparedRequest request = new PreparedRequest("GET", URI.create(externalSystem.url() + "/users"), Map.of(),
					null);

			RequestOutcome outcome = ShortSends.send(client, request,
					new RequestLimits(Duration.ofSeconds(10), true, 1024), List.of(), List.of(path));

			assertThat(outcome.values()).containsExactly(Map.entry(path, "42"));
			assertThat(output.getAll()).doesNotContain(filterValue);
		}
	}

}
