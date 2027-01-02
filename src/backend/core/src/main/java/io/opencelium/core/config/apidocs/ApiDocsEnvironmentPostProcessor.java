package io.opencelium.core.config.apidocs;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.http.MediaType;

import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.execution.host.BootstrapPropertyException;

public final class ApiDocsEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

	static final String FIXED_SOURCE_NAME = "openceliumApiDocs";

	private static final String TRUE = "true";

	private static final String FALSE = "false";

	private final Log log;

	public ApiDocsEnvironmentPostProcessor(DeferredLogFactory logFactory) {
		this.log = logFactory.getLog(ApiDocsEnvironmentPostProcessor.class);
	}

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		Optional<String> enabled = BootstrapProperties.read(Binder.get(environment), ApiDocs.ENABLED);
		if (enabled.isPresent() && !isBoolean(enabled.get())) {
			throw new BootstrapPropertyException(ApiDocs.ENABLED,
					"The API documentation is turned on with true and off with false. The value has another form.");
		}
		if (enabled.isEmpty()) {
			log.info(ApiDocs.ENABLED + " = " + FALSE + " (default)");
		}
		Map<String, Object> values = fixedValues();
		values.put(ApiDocs.ENABLED, enabled.map(value -> value.toLowerCase(Locale.ROOT)).orElse(FALSE));
		// First, so that no yml file and no environment variable changes a fixed value.
		environment.getPropertySources().addFirst(new MapPropertySource(FIXED_SOURCE_NAME, values));
	}

	/** springdoc reads each value other than {@code false} as on, also {@code "false "}. */
	private static boolean isBoolean(String value) {
		return value.equalsIgnoreCase(TRUE) || value.equalsIgnoreCase(FALSE);
	}

	private static Map<String, Object> fixedValues() {
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("springdoc.api-docs.path", ApiDocs.DOCS_PATH);
		values.put("springdoc.api-docs.version", "openapi_3_1");
		values.put("springdoc.paths-to-match", ApiPath.PREFIX + "/**");
		values.put("springdoc.packages-to-scan", "io.opencelium.core");
		values.put("springdoc.override-with-generic-response", FALSE);
		values.put("springdoc.default-produces-media-type", MediaType.APPLICATION_JSON_VALUE);
		values.put("springdoc.swagger-ui.path", ApiDocs.UI_PATH);
		values.put("springdoc.swagger-ui.enabled", TRUE);
		// The Swagger UI must show no document of another host, also not through a URL parameter, and no validator of
		// another host gets this one.
		values.put("springdoc.swagger-ui.disable-swagger-default-url", TRUE);
		values.put("springdoc.swagger-ui.query-config-enabled", FALSE);
		values.put("springdoc.swagger-ui.validator-url", "none");
		// springdoc keeps 1 built document for each locale of Accept-Language: without this list, a caller without a
		// token could make it build the document again with each request.
		values.put("springdoc.allowed-locales", Locale.ENGLISH.toLanguageTag());
		// Spring Boot would serve the files of the Swagger UI library also outside these paths.
		values.put("spring.web.resources.add-mappings", FALSE);
		return values;
	}

	@Override
	public int getOrder() {
		// After ConfigDataEnvironmentPostProcessor, so that application.yml is loaded.
		return Ordered.LOWEST_PRECEDENCE;
	}

}
