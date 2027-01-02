package io.opencelium.worker.config;

import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

class BootstrapPropertiesTest {

	static Stream<Arguments> correctTexts() {
		return Stream.of(check("name", BootstrapProperties::name, "Worker 1 (M\u00fcnchen)", "Worker 1 (M\u00fcnchen)"),
				check("host", BootstrapProperties::host, "rabbit.internal", "rabbit.internal"),
				check("host", BootstrapProperties::host, "192.0.2.7", "192.0.2.7"),
				check("port", BootstrapProperties::port, "1", 1), check("port", BootstrapProperties::port, "65535", 65535),
				check("tls", BootstrapProperties::tls, "true", true), check("tls", BootstrapProperties::tls, "off", false));
	}

	@ParameterizedTest(name = "{0}: {2}")
	@MethodSource("correctTexts")
	void checkGivesTheValueWhenTheTextIsCorrect(String name, Function<String, Object> check, String text, Object value) {
		assertThat(check.apply(text)).isEqualTo(value);
	}

	private static Arguments check(String name, Function<String, Object> check, String text, Object value) {
		return Arguments.of(name, check, text, value);
	}

}
