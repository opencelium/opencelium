package io.opencelium.core.config;

import jakarta.servlet.MultipartConfigElement;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;

/**
 * The limits of a multipart request for each endpoint of core. They are fixed values of the code and no properties: an
 * endpoint relies on them to refuse a large upload before it keeps anything.
 * <ul>
 * <li>A request and each of its parts have at most {@value #MAX_REQUEST_MB} MB.</li>
 * <li>The memory threshold of a part is above that limit, so the servlet container keeps each part in memory and
 * writes no part to a disk.</li>
 * <li>The text parts of a request, the parts without a file name, have at most the form limit of
 * {@code web.FormContentConfig} together.</li>
 * <li>A request has at most {@value #MAX_PARTS} parts. An endpoint that takes files must not reach this limit with
 * its own limit of files, so that the endpoint gives its own error and not the error of the container.</li>
 * <li>The multipart request is resolved when the endpoint reads its parts, not before the endpoint runs. Thus the
 * endpoint gets each error of the container and writes its own response.</li>
 * </ul>
 * The beans replace the multipart beans of Spring Boot and its properties {@code spring.servlet.multipart.*}.
 */
@Configuration(proxyBeanMethods = false)
public final class MultipartConfig {

	/** The largest multipart request and the largest part in MB. */
	public static final int MAX_REQUEST_MB = 20;

	/** The largest number of parts that the servlet container reads from 1 request. */
	static final int MAX_PARTS = 102;

	private static final long BYTES_PER_MB = 1_048_576L;

	@Bean
	MultipartConfigElement multipartConfigElement() {
		long limit = MAX_REQUEST_MB * BYTES_PER_MB;
		return new MultipartConfigElement("", limit, limit, Math.toIntExact(limit + 1));
	}

	@Bean
	StandardServletMultipartResolver multipartResolver() {
		StandardServletMultipartResolver resolver = new StandardServletMultipartResolver();
		resolver.setResolveLazily(true);
		return resolver;
	}

	/**
	 * Sets the part limit of Tomcat. A customizer without an order runs after the customizer of Spring Boot, which sets
	 * the default of Tomcat, so this value is the last one.
	 */
	@Bean
	WebServerFactoryCustomizer<TomcatServletWebServerFactory> multipartPartLimit() {
		return factory -> factory.addConnectorCustomizers(connector -> connector.setMaxPartCount(MAX_PARTS));
	}

}
