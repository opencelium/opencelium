package io.opencelium.execution.paging;

import java.util.Optional;

import io.opencelium.common.invoker.Pagination;

/** What the request of the next page of a list has that the request of the page before does not have. */
public enum PagingKind {

	/** The number of the array elements before the page. */
	OFFSET("offset"),

	/** The number of the page. */
	PAGE("page"),

	/** The value that the page before gives. */
	CURSOR("cursor"),

	/** The URL that the page before gives. */
	LINK("link");

	private final String text;

	PagingKind(String text) {
		this.text = text;
	}

	/** @return the paging kind; empty for a text that is none, which the check of an invoker refuses */
	public static Optional<PagingKind> of(Pagination pagination) {
		for (PagingKind kind : values()) {
			if (kind.text.equals(pagination.kind())) {
				return Optional.of(kind);
			}
		}
		return Optional.empty();
	}

}
