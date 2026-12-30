package io.opencelium.core.auth.session;

import java.util.List;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import io.opencelium.core.auth.OpenEndpoint;
import io.opencelium.core.auth.OpenPath;
import io.opencelium.core.config.ApiDocs;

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

	@Bean
	OpenEndpoint apiDocsPages() {
		return new OpenEndpoint(HttpMethod.GET, ApiDocs.DOCS_PATH + "/**");
	}

	@Bean
	OpenApiCustomizer apiDocsTokens(List<OpenEndpoint> openEndpoints, ObjectProvider<OpenPath> openPaths) {
		return new ApiDocsTokens(openEndpoints, openPaths.stream().toList());
	}

}
