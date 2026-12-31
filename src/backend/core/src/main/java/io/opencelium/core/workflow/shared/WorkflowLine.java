package io.opencelium.core.workflow.shared;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import io.opencelium.core.auth.UserLine;
import io.opencelium.core.config.ApiPath;

/**
 * The objects of a workflow with many small values need many times the memory of its JSON text: 4 open reads of 1
 * workflow filled a heap of 512 MB. An endpoint is in this line only with the annotation {@code InUserLine}.
 */
@Component
class WorkflowLine implements WebMvcConfigurer {

	private static final String PATH = ApiPath.PREFIX + "/workflows";

	private static final String TEMPLATE_PATH = ApiPath.PREFIX + "/workflow-templates";

	/** The frontend can send some requests of 1 page at the same time. */
	private static final int MAX_WAITING_REQUESTS = 10;

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(new UserLine(MAX_WAITING_REQUESTS, WorkflowError.WORKFLOWS_BUSY::response))
			.addPathPatterns(PATH, PATH + "/**", TEMPLATE_PATH, TEMPLATE_PATH + "/**");
	}

}
