package io.opencelium.core.invoker;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The JSON form of 1 error of a check result: in the response of the check endpoint and in the item of a file with
 * errors in an upload result.
 *
 * @param line    the line number of the error, from 1; not in the JSON form for an error about the whole file
 * @param path    the element path of the error; not in the JSON form when no element is open at the error
 * @param code    the error code
 * @param message the fixed message of the error code
 */
public record ErrorField(@JsonInclude(JsonInclude.Include.NON_NULL) Integer line,
		@JsonInclude(JsonInclude.Include.NON_NULL) String path, String code, String message) {

	public static ErrorField of(CheckError error) {
		return new ErrorField(error.line(), error.path(), error.code().code(), error.code().message());
	}

}
