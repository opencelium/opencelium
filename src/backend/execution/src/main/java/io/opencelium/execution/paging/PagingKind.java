package io.opencelium.execution.paging;

import java.util.Optional;

import io.opencelium.common.invoker.Pagination;

/** Stored invokers have these texts. */
public enum PagingKind {

	OFFSET("offset"),

	PAGE("page"),

	CURSOR("cursor"),

	LINK("link");

	private final String text;

	PagingKind(String text) {
		this.text = text;
	}

	public static Optional<PagingKind> of(Pagination pagination) {
		for (PagingKind kind : values()) {
			if (kind.text.equals(pagination.kind())) {
				return Optional.of(kind);
			}
		}
		return Optional.empty();
	}

}
