package io.opencelium.core.config;

import jakarta.servlet.MultipartConfigElement;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;

@Configuration(proxyBeanMethods = false)
public final class MultipartConfig {

	public static final int MAX_REQUEST_MB = 20;

	/**
	 * Above the file limit of each upload, so that the endpoint gives its own error and not the one of the servlet
	 * container.
	 */
	static final int MAX_PARTS = 102;

	private static final long BYTES_PER_MB = 1_048_576L;

	/** The memory threshold is above the limit, so that the servlet container writes no part to a disk. */
	@Bean
	MultipartConfigElement multipartConfigElement() {
		long limit = MAX_REQUEST_MB * BYTES_PER_MB;
		return new MultipartConfigElement("", limit, limit, Math.toIntExact(limit + 1));
	}

	@Bean
	StandardServletMultipartResolver multipartResolver() {
		StandardServletMultipartResolver resolver = new StandardServletMultipartResolver();
		// The endpoint reads the parts itself, so that it gets each error of the servlet container and writes its own
		// response.
		resolver.setResolveLazily(true);
		return resolver;
	}

	/** Without an order, so that it runs after the customizer of Spring Boot, which sets the limit of its property. */
	@Bean
	WebServerFactoryCustomizer<TomcatServletWebServerFactory> multipartPartLimit() {
		return factory -> factory.addConnectorCustomizers(connector -> connector.setMaxPartCount(MAX_PARTS));
	}

}
