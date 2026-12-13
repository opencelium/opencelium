package io.opencelium.core.authz;

import java.lang.annotation.Annotation;
import java.util.List;
import java.util.Optional;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;

import io.opencelium.core.config.ApiDocs;

/**
 * Names the permission rule of an endpoint in the OpenAPI document, from the annotation that the endpoint has for it:
 * the rule is the scope of the session JWT, a line of the description, and the status code 403 with the error
 * {@code access-denied}. An endpoint without a permission rule stays as it is.
 */
final class ApiDocsPermissions implements OperationCustomizer {

	static final String INSTALLATION_ADMIN = "installation admin";

	static final String TENANT_ADMIN = "tenant admin";

	private static final String FORBIDDEN = "403";

	private static final String ACCESS_DENIED = "access-denied: the OpenCelium user does not pass the permission rule.";

	@Override
	public Operation customize(Operation operation, HandlerMethod handlerMethod) {
		ruleOf(handlerMethod).ifPresent(rule -> {
			operation.setSecurity(List.of(new SecurityRequirement().addList(ApiDocs.SESSION_JWT, rule)));
			if (ApiDocs.isWritten(operation.getDescription())) {
				operation.setDescription(operation.getDescription() + "\n\nPermission rule: " + rule + ".");
			}
			addAccessDenied(operation);
		});
		return operation;
	}

	private static Optional<String> ruleOf(HandlerMethod handlerMethod) {
		if (has(handlerMethod, InstallationAdminOnly.class)) {
			return Optional.of(INSTALLATION_ADMIN);
		}
		if (has(handlerMethod, TenantAdminOnly.class)) {
			return Optional.of(TENANT_ADMIN);
		}
		return Optional.empty();
	}

	/** The annotation is on the method or on the class of the controller, as the method security reads it. */
	private static boolean has(HandlerMethod handlerMethod, Class<? extends Annotation> rule) {
		return AnnotatedElementUtils.hasAnnotation(handlerMethod.getMethod(), rule)
				|| AnnotatedElementUtils.hasAnnotation(handlerMethod.getBeanType(), rule);
	}

	/**
	 * An endpoint that declares a 403 of its own, for example for an access level, gets this text after its own. A
	 * declared 403 without a text of its own stays as it is, so the build check names it.
	 */
	private static void addAccessDenied(Operation operation) {
		if (operation.getResponses() == null) {
			operation.setResponses(new ApiResponses());
		}
		ApiResponse declared = operation.getResponses().get(FORBIDDEN);
		if (declared == null) {
			operation.getResponses().addApiResponse(FORBIDDEN, new ApiResponse().description(ACCESS_DENIED));
		}
		else if (ApiDocs.isWritten(declared.getDescription(), FORBIDDEN)) {
			declared.setDescription(declared.getDescription() + " " + ACCESS_DENIED);
		}
	}

}
