package io.opencelium.worker;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.execution.host.DataDirectory;
import io.opencelium.worker.testsupport.WithoutABroker;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Apache HttpClient writes each request header, also a credential, to its logger {@code headers} and each byte of a
 * request to its logger {@code wire} at the level DEBUG. The configuration of the worker keeps both at INFO when their
 * parent logger is at DEBUG, as an operator can set it to search for a fault. The case makes the 2 loggers first, as
 * Apache HttpClient makes them at its first request.
 * <p>
 * The JDK writes the host of each TLS connection to its logger {@code jdk.event.security} at the level DEBUG, and a host
 * can be a value of a run. The configuration keeps this logger at INFO too.
 */
@SpringBootTest(properties = { "logging.level.org.apache.hc=DEBUG", "logging.level.jdk.event=DEBUG" })
@WithoutABroker
class HttpClientLogTest {

	private static final String HEADERS_LOGGER = "org.apache.hc.client5.http.headers";

	private static final String WIRE_LOGGER = "org.apache.hc.client5.http.wire";

	private static final String TLS_LOGGER = "jdk.event.security";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add(DataDirectory.PROPERTY, () -> dataDir.toString());
	}

	@Test
	void configurationKeepsTheLoggerOfTheTlsConnectionsAtInfoWhenItsParentLoggerIsAtDebug() {
		LoggerFactory.getLogger(TLS_LOGGER);

		assertThat(LoggingSystem.get(getClass().getClassLoader()).getLoggerConfiguration(TLS_LOGGER).getEffectiveLevel())
			.isEqualTo(LogLevel.INFO);
	}

	@Test
	void configurationKeepsTheHeaderAndWireLoggersAtInfoWhenTheParentLoggerOfApacheHttpClientIsAtDebug() {
		LoggerFactory.getLogger(HEADERS_LOGGER);
		LoggerFactory.getLogger(WIRE_LOGGER);
		LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

		assertThat(logging.getLoggerConfiguration(HEADERS_LOGGER).getEffectiveLevel())
			.as("the level of the logger of the headers")
			.isEqualTo(LogLevel.INFO);
		assertThat(logging.getLoggerConfiguration(WIRE_LOGGER).getEffectiveLevel())
			.as("the level of the logger of the bytes")
			.isEqualTo(LogLevel.INFO);
	}

}
