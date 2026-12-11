package io.opencelium.core.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.FormContentFilter;

/**
 * Turns off the form content filter of Spring Boot. That filter runs before the Spring Security filter chain and reads
 * the whole body of a PUT, PATCH or DELETE request of the type {@code application/x-www-form-urlencoded} into memory,
 * with no size limit, so a caller without a token could fill the memory. No endpoint reads form parameters from such a
 * body.
 * <p>
 * The filter bean replaces the one of Spring Boot, and its registration is off, so the servlet container never runs
 * it. It is code and no property, so a configuration cannot turn the filter on again.
 */
@Configuration(proxyBeanMethods = false)
final class FormContentConfig {

	@Bean
	FormContentFilter formContentFilter() {
		return new FormContentFilter();
	}

	@Bean
	FilterRegistrationBean<FormContentFilter> formContentFilterRegistration(FormContentFilter filter) {
		FilterRegistrationBean<FormContentFilter> registration = new FilterRegistrationBean<>(filter);
		registration.setEnabled(false);
		return registration;
	}

}
