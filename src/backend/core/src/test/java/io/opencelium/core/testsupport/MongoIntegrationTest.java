package io.opencelium.core.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.annotation.AliasFor;

/**
 * A full {@code @SpringBootTest} against the local MongoDB whose per-class database is dropped after the last test.
 * The class still declares its own {@code @DynamicPropertySource} that calls
 * {@link LocalMongo#register(org.springframework.test.context.DynamicPropertyRegistry, Class, java.util.function.Supplier)},
 * because Spring caches contexts by that method: an inherited one would share one context, and one database, across
 * classes.
 * <p>
 * The web environment is a mock servlet environment by default. A test of the limits of the servlet container sets
 * {@code RANDOM_PORT}, so that the application runs with its web server on a random port.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest
@ExtendWith(LocalMongo.Cleanup.class)
public @interface MongoIntegrationTest {

	/** The web environment of the application: {@code MOCK} by default. */
	@AliasFor(annotation = SpringBootTest.class)
	SpringBootTest.WebEnvironment webEnvironment() default SpringBootTest.WebEnvironment.MOCK;

}
