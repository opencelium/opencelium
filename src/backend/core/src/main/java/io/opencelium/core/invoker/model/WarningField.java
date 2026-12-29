package io.opencelium.core.invoker.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "InvokerFileWarning", description = "A change that core made in an invoker file, for example in the"
		+ " conversion of an old invoker file.")
public record WarningField(
		@Schema(description = "The line number of the changed part, from 1. Not in the item for a warning about the"
				+ " whole file.") @JsonInclude(JsonInclude.Include.NON_NULL) Integer line,
		@Schema(description = "The element path of the changed part. Not in the item for a warning about the whole"
				+ " file.") @JsonInclude(JsonInclude.Include.NON_NULL) String path,
		@Schema(description = "The warning code.") String code,
		@Schema(description = "The fixed message of the warning code.") String message) {

	public static WarningField of(InvokerWarning warning) {
		return new WarningField(warning.line(), warning.path(), warning.code().code(), warning.code().message());
	}

}
