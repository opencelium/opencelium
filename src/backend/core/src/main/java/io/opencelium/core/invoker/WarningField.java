package io.opencelium.core.invoker;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The JSON form of 1 warning of an invoker file: in the check result and in the item of an upload result. The fields of
 * a warning about the whole file are only {@code code} and {@code message}.
 *
 * @param line    the line number of the changed part, from 1; not in the JSON form for a warning about the whole file
 * @param path    the element path of the changed part; not in the JSON form for a warning about the whole file
 * @param code    the warning code
 * @param message the fixed message of the warning code
 */
public record WarningField(@JsonInclude(JsonInclude.Include.NON_NULL) Integer line,
		@JsonInclude(JsonInclude.Include.NON_NULL) String path, String code, String message) {

	public static WarningField of(InvokerWarning warning) {
		return new WarningField(warning.line(), warning.path(), warning.code().code(), warning.code().message());
	}

}
