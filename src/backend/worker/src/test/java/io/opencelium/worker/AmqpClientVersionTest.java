package io.opencelium.worker;

import java.lang.module.ModuleDescriptor.Version;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The dependency management of Spring Boot has an older version of the library of RabbitMQ, with published vulnerabilities.
/// So this test reads the version that is in the application. 5.38.0 is the first version without one.
class AmqpClientVersionTest {

	@Test
	void theLibraryOfRabbitMqIsVersion5Point38OrLater() throws ReflectiveOperationException {
		// The compiler of the worker does not see the library.
		Class<?> client = Class.forName("com.rabbitmq.client.impl.ClientVersion");

		Version version = Version.parse((String) client.getField("VERSION").get(null));

		assertThat(version).isGreaterThanOrEqualTo(Version.parse("5.38.0"));
	}

}
