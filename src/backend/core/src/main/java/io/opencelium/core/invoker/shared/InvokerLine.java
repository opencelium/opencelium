package io.opencelium.core.invoker.shared;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import io.opencelium.core.auth.UserLine;
import io.opencelium.core.config.ApiPath;

/**
 * Lets core handle only 1 invoker request at a time for each OpenCelium user: a list, a read, a check, an upload, a make, a
 * change or a download. An invoker with many operations needs many times the memory of its JSON text, so a few open
 * responses of 1 user could fill the memory of core.
 */
@Component
class InvokerLine implements WebMvcConfigurer {

	private static final String PATH = ApiPath.PREFIX + "/invokers";

	/** The frontend can send some requests of 1 page at the same time. */
	private static final int MAX_WAITING_REQUESTS = 10;

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(new UserLine(MAX_WAITING_REQUESTS, InvokerError.INVOKERS_BUSY::response))
			.addPathPatterns(PATH, PATH + "/**");
	}

}
