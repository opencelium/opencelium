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
import io.opencelium.core.config.BootstrapPropertyException;

/**
 * The bootstrap property of the API documentation, and the fixed values of springdoc around it. The API documentation
 * is the OpenAPI document of the REST API at {@value ApiDocs#DOCS_PATH} and the Swagger UI at
 * {@value ApiDocs#UI_PATH}.
 * <ul>
 * <li>{@value ApiDocs#ENABLED} turns the API documentation on. It is {@code false} when it is left out, and a value
 * other than {@code true} or {@code false}, in any case and without a space, stops the start: springdoc itself would
 * read any other value as on, also {@code "false "}. The fixed property source then holds the value in lower case, so
 * springdoc and core always read the same value.</li>
 * <li>The paths and the options of the Swagger UI are fixed values, in a property source before every other one, so
 * that no yml file and no environment variable changes them. The Swagger UI loads no file and no configuration from
 * another host, and a URL parameter cannot make it show another OpenAPI document. The OpenAPI document holds only the
 * endpoints under {@link ApiPath#PREFIX}, and a response that an endpoint does not declare never shows in it.</li>
 * </ul>
 */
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
		environment.getPropertySources().addFirst(new MapPropertySource(FIXED_SOURCE_NAME, values));
	}

	private static boolean isBoolean(String value) {
		return value.equalsIgnoreCase(TRUE) || value.equalsIgnoreCase(FALSE);
	}

	/**
	 * The values that no operator changes:
	 * <ul>
	 * <li>the paths of the OpenAPI document and of the Swagger UI, and the OpenAPI version 3.1;</li>
	 * <li>only the endpoints of core under {@link ApiPath#PREFIX}, so the error page of Spring Boot is not an
	 * endpoint;</li>
	 * <li>no response from an exception handler that an endpoint does not declare, and JSON as the media type of a body
 * that an endpoint does not name;</li>
	 * <li>no URL of the default OpenAPI document of the Swagger UI, no configuration from a URL parameter, and no
	 * validator of another host;</li>
	 * <li>1 locale for the OpenAPI document: springdoc keeps 1 built document for each locale that a request names in
	 * {@code Accept-Language}, and the document is open, so a caller could make it build the document again with each
	 * request;</li>
	 * <li>no static resource handler of Spring Boot: core serves no static file, and the handler would serve the files
	 * of the Swagger UI library at {@code /webjars/**} and {@code /**} outside these paths. The handler of springdoc for
	 * the Swagger UI stays.</li>
	 * </ul>
	 */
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
		values.put("springdoc.swagger-ui.disable-swagger-default-url", TRUE);
		values.put("springdoc.swagger-ui.query-config-enabled", FALSE);
		values.put("springdoc.swagger-ui.validator-url", "none");
		values.put("springdoc.allowed-locales", Locale.ENGLISH.toLanguageTag());
		values.put("spring.web.resources.add-mappings", FALSE);
		return values;
	}

	@Override
	public int getOrder() {
		// After ConfigDataEnvironmentPostProcessor, so application.yml has been loaded.
		return Ordered.LOWEST_PRECEDENCE;
	}

}
