package io.opencelium.core.auth.session;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPatternParser;

import io.opencelium.core.auth.OpenEndpoint;
import io.opencelium.core.auth.OpenPath;
import io.opencelium.core.config.ApiDocs;

final class ApiDocsTokens implements OpenApiCustomizer {

	static final String NO_VALID_TOKEN = "A request without a valid token gets this status code with the header"
			+ " WWW-Authenticate and no body.";

	private static final String DELETED_USER = " The session JWT of an OpenCelium user who was deleted after its login"
			+ " gets the same answer.";

	private static final String LOCKED_USER = "access-denied: the OpenCelium user is locked.";

	private static final String UNAUTHORIZED = "401";

	private static final String FORBIDDEN = "403";

	private final List<OpenEndpoint> openEndpoints;

	private final List<OpenPath> openPaths;

	ApiDocsTokens(List<OpenEndpoint> openEndpoints, List<OpenPath> openPaths) {
		this.openEndpoints = List.copyOf(openEndpoints);
		this.openPaths = List.copyOf(openPaths);
	}

	@Override
	public void customise(OpenAPI openApi) {
		if (openApi.getPaths() == null) {
			return;
		}
		openApi.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
			if (isOpen(path, method)) {
				operation.setSecurity(List.of());
			}
			else {
				if (operation.getSecurity() == null) {
					operation.setSecurity(List.of(new SecurityRequirement().addList(tokenOf(path))));
				}
				boolean withSessionJwt = ApiDocs.SESSION_JWT.equals(tokenOf(path));
				addAnswer(operation, UNAUTHORIZED, withSessionJwt ? NO_VALID_TOKEN + DELETED_USER : NO_VALID_TOKEN,
						new ApiResponse().content(new Content()));
				if (withSessionJwt) {
					addAnswer(operation, FORBIDDEN, LOCKED_USER, new ApiResponse());
				}
			}
		}));
	}

	private boolean isOpen(String path, PathItem.HttpMethod method) {
		PathContainer container = PathContainer.parsePath(path);
		HttpMethod httpMethod = HttpMethod.valueOf(method.name().toUpperCase(Locale.ROOT));
		return openPaths.stream().anyMatch(open -> matches(open.path(), container)) || openEndpoints.stream()
			.anyMatch(endpoint -> endpoint.method().equals(httpMethod) && matches(endpoint.path(), container));
	}

	private static boolean matches(String openPath, PathContainer path) {
		return PathPatternParser.defaultInstance.parse(openPath).matches(path);
	}

	private static String tokenOf(String path) {
		if (FilterChainConfig.LOGIN_CODE_CHAIN_PATHS.contains(path)) {
			return ApiDocs.LOGIN_CODE;
		}
		if (FilterChainConfig.REFRESH_CHAIN_PATHS.contains(path)) {
			return ApiDocs.REFRESH_TOKEN;
		}
		return ApiDocs.SESSION_JWT;
	}

	/** A declared answer without a text stays as it is, so that the build check names it. */
	private static void addAnswer(Operation operation, String status, String text, ApiResponse undeclared) {
		if (operation.getResponses() == null) {
			operation.setResponses(new ApiResponses());
		}
		Map<String, ApiResponse> responses = operation.getResponses();
		ApiResponse declared = responses.get(status);
		if (declared == null) {
			operation.getResponses().addApiResponse(status, undeclared.description(text));
		}
		else if (ApiDocs.isWritten(declared.getDescription(), status)) {
			declared.setDescription(declared.getDescription() + " " + text);
		}
	}

}
