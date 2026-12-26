package io.opencelium.core.invoker.store;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import io.opencelium.core.auth.UploadEndpoint;

/** Declares the upload of invoker files as an endpoint that takes a multipart request. */
@Configuration(proxyBeanMethods = false)
class InvokerUploadConfig {

	@Bean
	UploadEndpoint invokerUploadEndpoint() {
		return new UploadEndpoint(HttpMethod.POST, InvokerController.PATH);
	}

}
