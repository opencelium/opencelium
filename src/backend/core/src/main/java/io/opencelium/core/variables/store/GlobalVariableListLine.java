package io.opencelium.core.variables.store;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import io.opencelium.core.auth.UserLine;
import io.opencelium.core.variables.shared.GlobalVariableError;

/**
 * Lets core send only 1 list of the global variables at a time to each OpenCelium user, also with {@code all=true}. A list
 * can hold some megabytes, so a client that opens many lists and stops reading could fill the memory of core.
 */
@Component
class GlobalVariableListLine implements WebMvcConfigurer {

	private static final int MAX_WAITING_REQUESTS = 4;

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(new UserLine(MAX_WAITING_REQUESTS, GlobalVariableError.LIST_BUSY::response))
			.addPathPatterns(GlobalVariableController.PATH);
	}

}
