package io.opencelium.core.config.apidocs;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;

import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.execution.host.BootstrapPropertyException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The bootstrap property of the API documentation: it is off when it is left out, only {@code true} and {@code false}
 * are valid values, and the paths and the options of the Swagger UI are fixed values that no other property source
 * changes.
 */
@ExtendWith(OutputCaptureExtension.class)
class ApiDocsEnvironmentPostProcessorTest {

	private static final String ENABLED = "springdoc.api-docs.enabled";

	private final MockEnvironment environment = new MockEnvironment();

	@TempDir
	Path dataDir;

	@Test
	void theApiDocumentationIsOffWhenThePropertyIsLeftOut(CapturedOutput output) {
		postProcess();

		assertThat(environment.getProperty(ENABLED)).isEqualTo("false");
		assertThat(output).containsOnlyOnce(ENABLED + " = false (default)");
	}

	@ParameterizedTest
	@ValueSource(strings = { "true", "false", "TRUE", "False" })
	void trueAndFalseAreValidInEachCaseAndSpringdocReadsThemInLowerCase(String value) {
		environment.setProperty(ENABLED, value);

		postProcess();

		assertThat(environment.getProperty(ENABLED)).isEqualTo(value.toLowerCase(Locale.ROOT));
	}

	@ParameterizedTest
	@ValueSource(strings = { "maybe", "yes", "1", "on", "", " false", "false ", "true ", "\ttrue" })
	void aValueOtherThanTrueOrFalseStopsTheStartAndNamesTheProperty(String value) {
		environment.setProperty(ENABLED, value);

		assertThatThrownBy(this::postProcess).isInstanceOfSatisfying(BootstrapPropertyException.class,
				failure -> assertThat(failure.propertyName()).isEqualTo(ENABLED));
	}

	@Test
	void thePathsAndTheOptionsOfTheSwaggerUiAreFixedValuesThatAYmlFileDoesNotChange() {
		environment.setProperty(ENABLED, "true");
		environment.setProperty("springdoc.api-docs.path", "/v3/api-docs");
		environment.setProperty("springdoc.swagger-ui.path", "/swagger-ui.html");
		environment.setProperty("springdoc.swagger-ui.query-config-enabled", "true");
		environment.setProperty("springdoc.swagger-ui.validator-url", "https://validator.example.com");

		postProcess();

		assertThat(environment.getProperty("springdoc.api-docs.path")).isEqualTo("/api/docs");
		assertThat(environment.getProperty("springdoc.swagger-ui.path")).isEqualTo("/api/docs/ui");
		assertThat(environment.getProperty("springdoc.swagger-ui.query-config-enabled")).isEqualTo("false");
		assertThat(environment.getProperty("springdoc.swagger-ui.validator-url")).isEqualTo("none");
		assertThat(environment.getProperty("springdoc.paths-to-match")).isEqualTo("/api/**");
	}

	@Test
	void theOpenApiDocumentHas1LocaleAndCoreServesNoStaticFile() {
		environment.setProperty("springdoc.allowed-locales", "de,fr");
		environment.setProperty("spring.web.resources.add-mappings", "true");

		postProcess();

		assertThat(environment.getProperty("springdoc.allowed-locales")).isEqualTo("en");
		assertThat(environment.getProperty("spring.web.resources.add-mappings")).isEqualTo("false");
	}

	@Test
	void theStartOfCoreStopsWithAValueOtherThanTrueOrFalse() {
		assertThatThrownBy(() -> CoreStartup.run(Map.of(), dataDir,
				CoreStartup.mongoUri(LocalMongo.uri("api-docs-property")), CoreStartup.arg(ENABLED, "maybe")).close())
			.isInstanceOfSatisfying(BootstrapPropertyException.class,
					failure -> assertThat(failure.propertyName()).isEqualTo(ENABLED));
	}

	private void postProcess() {
		// Supplier::get as DeferredLogFactory: log immediately instead of deferring until logging is set up.
		new ApiDocsEnvironmentPostProcessor(Supplier::get).postProcessEnvironment(environment,
				new SpringApplication());
	}

}
