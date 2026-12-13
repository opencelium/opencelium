package io.opencelium.core.auth.session;

import java.util.List;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import io.opencelium.core.auth.OpenEndpoint;
import io.opencelium.core.config.ApiDocs;

/**
 * The access to the API documentation and the tokens in it, only when it is on.
 * <ul>
 * <li>The open endpoints of the API documentation: the OpenAPI document in JSON and in YAML, and the pages and files of
 * the Swagger UI. A developer reads them before a login, so they need no session JWT. When the API documentation is
 * off, no bean opens these paths, and a request to them needs a session JWT as each other request.</li>
 * <li>The token of each endpoint in the OpenAPI document ({@link ApiDocsTokens}).</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(ApiDocs.ENABLED)
class ApiDocsAccessConfig {

	@Bean
	OpenEndpoint apiDocsJson() {
		return new OpenEndpoint(HttpMethod.GET, ApiDocs.DOCS_PATH);
	}

	@Bean
	OpenEndpoint apiDocsYaml() {
		return new OpenEndpoint(HttpMethod.GET, ApiDocs.YAML_PATH);
	}

	/** The Swagger UI and each of its files, under the path of the OpenAPI document. */
	@Bean
	OpenEndpoint apiDocsPages() {
		return new OpenEndpoint(HttpMethod.GET, ApiDocs.DOCS_PATH + "/**");
	}

	@Bean
	OpenApiCustomizer apiDocsTokens(List<OpenEndpoint> openEndpoints) {
		return new ApiDocsTokens(openEndpoints);
	}

}
