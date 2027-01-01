package io.opencelium.core.workflow.legacy;

import org.jspecify.annotations.Nullable;

/// The file gives no order of its steps, or a field binding names no field of a method.
final class InvalidOldTemplateException extends RuntimeException {

	private static final int MAX_INDEX_CHARACTERS = 100;

	private final @Nullable String index;

	InvalidOldTemplateException(@Nullable String index) {
		this.index = index == null ? null : TextCut.cut(index, MAX_INDEX_CHARACTERS);
	}

	@Nullable String index() {
		return index;
	}

}
