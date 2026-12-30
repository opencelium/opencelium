package io.opencelium.core.config;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = ApiProblem.NAME,
		description = "An error in the problem-details form of RFC 9457 with the error code. The HTTP client reads the"
				+ " code, not the text.")
public record ApiProblem(@Schema(description = "The type of the problem: always about:blank.") String type,
		@Schema(description = "The text of the status code, for example Not Found.") String title,
		@Schema(description = "The status code of the response.") int status,
		@Schema(description = "A fixed text of the error for a person. It never repeats a value of the request.")
		String detail,
		@Schema(description = "The path of the request. Some errors do not have this field, because a path can hold a"
				+ " secret.") String instance,
		@Schema(description = "The error code, for example invoker-not-found. The description of each status code"
				+ " names its error codes.") String code,
		@Schema(description = "Only in some errors, which their description names: the keys of the request that the"
				+ " error is about, for example the invoker keys that no invoker of the OpenCelium user has.")
		List<String> keys) {

	public static final String NAME = "Problem";

}
