package io.opencelium.core.config;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The form of an error body in the OpenAPI document: the problem-details form of RFC 9457 with the error code. No
 * endpoint returns this type; it only describes the body that each error of a feature has.
 *
 * @param type     the type of the problem
 * @param title    the text of the status code
 * @param status   the status code
 * @param detail   the fixed text of the error
 * @param instance the path of the request
 * @param code     the error code
 * @param keys     the keys that the error names, only in some errors
 */
@Schema(name = ApiProblem.NAME,
		description = "An error in the problem-details form of RFC 9457 with the error code. The HTTP client reads the"
				+ " code, not the text.")
public record ApiProblem(@Schema(description = "The type of the problem: always about:blank.") String type,
		@Schema(description = "The text of the status code, for example Not Found.") String title,
		@Schema(description = "The status code of the response.") int status,
		@Schema(description = "A fixed text of the error for a person. It never repeats a value of the request.")
		String detail,
		@Schema(description = "The path of the request.") String instance,
		@Schema(description = "The error code, for example invoker-not-found. The description of each status code"
				+ " names its error codes.") String code,
		@Schema(description = "Only in some errors, which their description names: the keys of the request that the"
				+ " error is about, for example the invoker keys that no invoker of the OpenCelium user has.")
		List<String> keys) {

	/** The name of the schema in the OpenAPI document. */
	public static final String NAME = "Problem";

}
