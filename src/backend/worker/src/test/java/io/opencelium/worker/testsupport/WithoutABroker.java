package io.opencelium.worker.testsupport;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/// For a `@SpringBootTest` that needs no RabbitMQ: nothing listens at the address of its broker. The application ends with
/// its class, because it tries to connect until then, and the log of a later class would get the state of its connection.
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@TestPropertySource(properties = { WorkerStartup.ONLY_THE_CONFIGURATION_OF_THE_JAR, WithoutABroker.HOST,
		WithoutABroker.PORT })
@DirtiesContext
public @interface WithoutABroker {

	String HOST = "spring.rabbitmq.host=127.0.0.1";

	String PORT = "spring.rabbitmq.port=1";

}
