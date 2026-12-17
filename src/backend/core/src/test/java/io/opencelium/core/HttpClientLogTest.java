package io.opencelium.core;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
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
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.RequestOutcome;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Apache HttpClient writes each request header, also a credential, and each byte of a request to its loggers below
 * {@code org.apache.hc.client5.http} at the level DEBUG. The configuration of core keeps those loggers at INFO, so a
 * parent logger at DEBUG, as an operator can set it to search for a fault, writes no credential to the log. The case
 * sets {@code org.apache.hc} to DEBUG and sends a request with a credential header to the external system.
 */
@MongoIntegrationTest
@TestPropertySource(properties = "logging.level.org.apache.hc=DEBUG")
class HttpClientLogTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, HttpClientLogTest.class, () -> dataDir);
	}

	@Autowired
	RequestClient client;

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void sendShowsNoHeaderValueInTheLogWhenTheParentLoggerOfApacheHttpClientIsAtDebug(CapturedOutput output) {
		try (FakeExternalSystem externalSystem = new FakeExternalSystem()) {
			externalSystem.server().stubFor(any(anyUrl()).willReturn(aResponse().withStatus(200)));
			String apiKey = "Key-" + UUID.randomUUID();
			PreparedRequest request = new PreparedRequest("GET", URI.create(externalSystem.url() + "/status"),
					Map.of("X-Api-Key", apiKey), null);

			RequestOutcome outcome = client.send(request, new RequestLimits(Duration.ofSeconds(10), true, 1024));

			assertThat(outcome).isEqualTo(new RequestOutcome(null, 200));
			assertThat(output.getAll()).doesNotContain(apiKey);
		}
	}

}
