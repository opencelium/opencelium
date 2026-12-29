package io.opencelium.core.config.web;

import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.FormContentFilter;

@Configuration(proxyBeanMethods = false)
final class FormContentConfig {

	/** Tomcat also counts the text parts of a multipart request against this limit. */
	static final int MAX_FORM_BODY_BYTES = 8 * 1024;

	@Bean
	FormContentFilter formContentFilter() {
		return new FormContentFilter();
	}

	/**
	 * Off, and in the place of the filter of Spring Boot: that one runs before the security filter chain and reads the
	 * whole form body of a PUT, PATCH or DELETE request without a limit, so a caller without a token could fill the
	 * memory.
	 */
	@Bean
	FilterRegistrationBean<FormContentFilter> formContentFilterRegistration(FormContentFilter filter) {
		FilterRegistrationBean<FormContentFilter> registration = new FilterRegistrationBean<>(filter);
		registration.setEnabled(false);
		return registration;
	}

	/** Without an order, so that it runs after the customizer of Spring Boot, which sets the limit of its property. */
	@Bean
	WebServerFactoryCustomizer<TomcatServletWebServerFactory> formBodyLimit() {
		return factory -> factory.addConnectorCustomizers(connector -> connector.setMaxPostSize(MAX_FORM_BODY_BYTES));
	}

}
