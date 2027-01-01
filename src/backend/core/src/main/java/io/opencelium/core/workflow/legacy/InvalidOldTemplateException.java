package io.opencelium.core.workflow.legacy;

import org.jspecify.annotations.Nullable;

/// The file gives no order of its steps, or a field binding names no field of a method.
final class InvalidOldTemplateException extends RuntimeException {

	private final @Nullable String index;

	InvalidOldTemplateException(@Nullable String index) {
		this.index = index == null ? null : TextCut.forAnError(index);
	}

	@Nullable String index() {
		return index;
	}

}
