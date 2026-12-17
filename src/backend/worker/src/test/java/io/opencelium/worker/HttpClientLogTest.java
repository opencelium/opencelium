package io.opencelium.worker;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Apache HttpClient writes each request header, also a credential, to its logger {@code headers} and each byte of a
 * request to its logger {@code wire} at the level DEBUG. The configuration of the worker keeps both at INFO when their
 * parent logger is at DEBUG, as an operator can set it to search for a fault. The case makes the 2 loggers first, as
 * Apache HttpClient makes them at its first request.
 */
@SpringBootTest(properties = "logging.level.org.apache.hc=DEBUG")
class HttpClientLogTest {

	private static final String HEADERS_LOGGER = "org.apache.hc.client5.http.headers";

	private static final String WIRE_LOGGER = "org.apache.hc.client5.http.wire";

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
