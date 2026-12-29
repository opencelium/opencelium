package io.opencelium.worker;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.FormContentFilter;

@Configuration(proxyBeanMethods = false)
final class FormContentConfig {

	@Bean
	FormContentFilter formContentFilter() {
		return new FormContentFilter();
	}

	/**
	 * Off, and in the place of the filter of Spring Boot: that one runs before each endpoint and reads the whole form
	 * body of a PUT, PATCH or DELETE request without a limit, so any caller could fill the memory.
	 */
	@Bean
	FilterRegistrationBean<FormContentFilter> formContentFilterRegistration(FormContentFilter filter) {
		FilterRegistrationBean<FormContentFilter> registration = new FilterRegistrationBean<>(filter);
		registration.setEnabled(false);
		return registration;
	}

}
