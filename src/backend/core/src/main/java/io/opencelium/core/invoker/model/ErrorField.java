package io.opencelium.core.invoker.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The JSON form of 1 error of a check result: in the response of the check endpoint and in the item of a file with
 * errors in an upload result.
 *
 * @param line    the line number of the error, from 1; not in the JSON form for an error about the whole file
 * @param path    the element path of the error; not in the JSON form when no element is open at the error
 * @param code    the error code
 * @param message the fixed message of the error code
 */
@Schema(name = "InvokerFileError", description = "An error of an invoker file or of the JSON form of an invoker.")
public record ErrorField(
		@Schema(description = "The line number of the error in the file, from 1. Not in the item for an error about the"
				+ " whole file, and never in the error of a change.") @JsonInclude(JsonInclude.Include.NON_NULL)
		Integer line,
		@Schema(description = "The element path of the error in the file, or the JSONPath of its part in the JSON form"
				+ " of the full invoker for a change. Not in the item when no part is open at the error.")
		@JsonInclude(JsonInclude.Include.NON_NULL) String path,
		@Schema(description = "The error code.") String code,
		@Schema(description = "The fixed message of the error code. It never repeats a value of the file.")
		String message) {

	public static ErrorField of(CheckError error) {
		return new ErrorField(error.line(), error.path(), error.code().code(), error.code().message());
	}

}
