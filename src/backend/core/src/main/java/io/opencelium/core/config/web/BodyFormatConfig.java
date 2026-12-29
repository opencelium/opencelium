package io.opencelium.core.config.web;

import java.util.List;

import org.springframework.boot.http.converter.autoconfigure.ClientHttpMessageConvertersCustomizer;
import org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;

/**
 * The library of the API documentation brings a YAML parser, and Spring then adds a YAML converter by itself: each
 * endpoint would read a body in YAML, with a mapper that core does not configure.
 */
@Configuration(proxyBeanMethods = false)
final class BodyFormatConfig {

	@Bean
	ServerHttpMessageConvertersCustomizer noYamlServerBodies() {
		return builder -> builder.configureMessageConvertersList(BodyFormatConfig::removeYaml);
	}

	@Bean
	ClientHttpMessageConvertersCustomizer noYamlClientBodies() {
		return builder -> builder.configureMessageConvertersList(BodyFormatConfig::removeYaml);
	}

	private static void removeYaml(List<HttpMessageConverter<?>> converters) {
		converters.removeIf(converter -> converter.getSupportedMediaTypes()
			.stream()
			.anyMatch(MediaType.APPLICATION_YAML::includes));
	}

}
