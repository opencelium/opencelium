package io.opencelium.core.config.web;

import java.util.List;

import org.springframework.boot.http.converter.autoconfigure.ClientHttpMessageConvertersCustomizer;
import org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;

/**
 * No YAML body in core. The library of the API documentation brings a YAML parser for the file of the OpenAPI document,
 * and Spring then adds a YAML converter by itself. Without this configuration each endpoint would read a request body
 * in YAML and write a response in YAML, through a second, unconfigured mapper, whether the API documentation is on or
 * off; and each HTTP client of core would read YAML, which the worker cannot. The YAML file of the OpenAPI document is
 * text and needs no converter.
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
