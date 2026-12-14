package io.opencelium.core.config.apidocs;

import java.util.Set;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springdoc.core.customizers.OpenApiCustomizer;

import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiProblem;

/**
 * Gives each response of the OpenAPI document its true body. springdoc derives the body of each declared status code
 * from the return type of the endpoint method, and that type is not the body of an error or of a response without a
 * body.
 * <ul>
 * <li>An error response, with a status code of 400 or more, gets the error body. So an endpoint declares only its
 * status codes and its error codes. An error that declares its own error body, with more fields, keeps it, and so does
 * a response that declares an empty content: it has no body.</li>
 * <li>A response with the status code 204 or 304 has no body.</li>
 * </ul>
 */
final class ResponseBodies implements OpenApiCustomizer {

	private static final int FIRST_ERROR_STATUS = 400;

	private static final Set<String> NO_BODY_STATUSES = Set.of("204", "304");

	private static final String PROBLEM_REF = "#/components/schemas/" + ApiProblem.NAME;

	@Override
	public void customise(OpenAPI openApi) {
		if (openApi.getPaths() == null) {
			return;
		}
		openApi.getPaths()
			.values()
			.forEach(path -> path.readOperations().forEach(ResponseBodies::correctBodies));
	}

	private static void correctBodies(Operation operation) {
		if (operation.getResponses() == null) {
			return;
		}
		operation.getResponses().forEach((status, response) -> {
			if (NO_BODY_STATUSES.contains(status)) {
				response.setContent(null);
			}
			else if (isError(status) && !hasOwnBody(response)) {
				response.setContent(problemContent());
			}
		});
	}

	/** An error body that the endpoint declares, or an empty content for a response without a body. */
	private static boolean hasOwnBody(ApiResponse response) {
		Content content = response.getContent();
		return content != null && (content.isEmpty() || content.containsKey(ApiDocs.PROBLEM_JSON));
	}

	private static boolean isError(String status) {
		try {
			return Integer.parseInt(status) >= FIRST_ERROR_STATUS;
		}
		catch (NumberFormatException ex) {
			return false;
		}
	}

	private static Content problemContent() {
		return new Content().addMediaType(ApiDocs.PROBLEM_JSON,
				new MediaType().schema(new Schema<>().$ref(PROBLEM_REF)));
	}

}
