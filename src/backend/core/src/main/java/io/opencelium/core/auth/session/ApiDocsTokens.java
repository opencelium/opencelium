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
import io.opencelium.core.config.ApiDocs;

/**
 * Names the token of each endpoint in the OpenAPI document, with the rules of the security filter chains: an open
 * endpoint takes no token, the exchange takes a login code, the refresh and the logout take a refresh token, and each
 * other endpoint takes a session JWT. An endpoint that names its token already, for example with its permission rule,
 * keeps it. Each endpoint with a token gets the status code 401 of a request without a valid token, which has no body.
 */
final class ApiDocsTokens implements OpenApiCustomizer {

	static final String NO_VALID_TOKEN = "A request without a valid token gets this status code with the header"
			+ " WWW-Authenticate and no body.";

	private static final String UNAUTHORIZED = "401";

	private final List<OpenEndpoint> openEndpoints;

	ApiDocsTokens(List<OpenEndpoint> openEndpoints) {
		this.openEndpoints = List.copyOf(openEndpoints);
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
				addNoValidToken(operation);
			}
		}));
	}

	private boolean isOpen(String path, PathItem.HttpMethod method) {
		PathContainer container = PathContainer.parsePath(path);
		HttpMethod httpMethod = HttpMethod.valueOf(method.name().toUpperCase(Locale.ROOT));
		return openEndpoints.stream()
			.anyMatch(endpoint -> endpoint.method().equals(httpMethod)
					&& PathPatternParser.defaultInstance.parse(endpoint.path()).matches(container));
	}

	/** The token of the security filter chain that matches the path: the chains and this method read 1 path list. */
	private static String tokenOf(String path) {
		if (FilterChainConfig.LOGIN_CODE_CHAIN_PATHS.contains(path)) {
			return ApiDocs.LOGIN_CODE;
		}
		if (FilterChainConfig.REFRESH_CHAIN_PATHS.contains(path)) {
			return ApiDocs.REFRESH_TOKEN;
		}
		return ApiDocs.SESSION_JWT;
	}

	/**
	 * Adds the 401 of a request without a valid token. An endpoint that declares a 401 of its own, with an error body,
	 * keeps its body and gets this text after its own. A declared 401 without a text of its own stays as it is, so the
	 * build check names it.
	 */
	private static void addNoValidToken(Operation operation) {
		if (operation.getResponses() == null) {
			operation.setResponses(new ApiResponses());
		}
		Map<String, ApiResponse> responses = operation.getResponses();
		ApiResponse declared = responses.get(UNAUTHORIZED);
		if (declared == null) {
			operation.getResponses()
				.addApiResponse(UNAUTHORIZED, new ApiResponse().description(NO_VALID_TOKEN).content(new Content()));
		}
		else if (ApiDocs.isWritten(declared.getDescription(), UNAUTHORIZED)) {
			declared.setDescription(declared.getDescription() + " " + NO_VALID_TOKEN);
		}
	}

}
