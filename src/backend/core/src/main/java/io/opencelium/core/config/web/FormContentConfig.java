package io.opencelium.core.config.web;

import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.FormContentFilter;

/**
 * The handling of a form body, a body of the type {@code application/x-www-form-urlencoded}. No endpoint of core reads
 * form parameters from a body, so core reads a form body as little as possible:
 * <ul>
 * <li>The form content filter of Spring Boot is off. That filter runs before the Spring Security filter chain and
 * reads the whole body of a PUT, PATCH or DELETE request into memory, with no size limit, so a caller without a token
 * could fill the memory. The filter bean replaces the one of Spring Boot, and its registration is off, so the servlet
 * container never runs it.</li>
 * <li>Tomcat reads a form body of a POST request of at most {@value #MAX_FORM_BODY_BYTES} bytes. Tomcat reads the
 * whole form body when a caller asks for a request parameter, for example Spring MVC before it gives the body to the
 * JSON reader. Tomcat refuses a larger form body: with a length before it reads the body, and in chunks after at most
 * the limit and 1 buffer. {@link ParameterRefusalAdvice} answers the request. Tomcat also counts the text parts of a
 * multipart request against this limit; an upload takes only file parts.</li>
 * </ul>
 * Both are code and no property, so a configuration cannot change them.
 */
@Configuration(proxyBeanMethods = false)
final class FormContentConfig {

	/** The largest form body in bytes that Tomcat reads. */
	static final int MAX_FORM_BODY_BYTES = 8 * 1024;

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

	/**
	 * Sets the form limit of Tomcat. A customizer without an order runs after the customizer of Spring Boot, which sets
	 * the value of its property {@code server.tomcat.max-http-form-post-size}, so this value is the last one.
	 */
	@Bean
	WebServerFactoryCustomizer<TomcatServletWebServerFactory> formBodyLimit() {
		return factory -> factory.addConnectorCustomizers(connector -> connector.setMaxPostSize(MAX_FORM_BODY_BYTES));
	}

}
