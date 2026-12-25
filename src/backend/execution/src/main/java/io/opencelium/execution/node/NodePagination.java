package io.opencelium.execution.node;

import java.net.URI;
import java.util.Optional;

import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.paging.PagedResponse;
import io.opencelium.execution.paging.PagingKind;
import io.opencelium.execution.paging.WholeNumber;
import io.opencelium.execution.path.EvaluationThreads;

/**
 * The pagination of an {@code operation} node: what its first request has, and which list its first page starts. The
 * paging kinds that get the same value from the node have 1 implementation, and {@link #of} selects it.
 */
sealed interface NodePagination {

	/** @return the place in the request that gets the value of each page; empty when a page gives the full next URL */
	Optional<PageTarget> target();

	/**
	 * Reads the start value of the list.
	 *
	 * @param fields the fields that {@link PageTarget#completed} gave
	 * @param texts  gives the text with the values of its placeholders
	 * @param errors gets 1 error, of the target or of a value around it
	 * @return the JSON value of the target in the request of the first page, with the values of its placeholders;
	 *         {@code null} when this request has none, with an error, and when only a fill or a send can give the value
	 */
	Object startIn(NodeFields fields, NodeTexts texts, NodeErrors errors);

	/**
	 * Gives the fields of a request after the first one, when it can have other fields. Only the cursor of a page can make
	 * the body necessary, and with it the format of the body and the items in {@code contentType}.
	 *
	 * @param fields the fields that {@link PageTarget#completed} gave
	 * @return the fields with a text in place of the cursor, which each target accepts; empty when the first request has a
	 *         value at the target, or cannot have one, and when no page gives a cursor
	 */
	default Optional<NodeFields> ofALaterRequest(NodeFields fields) {
		return Optional.empty();
	}

	/**
	 * @param node        the node whose first page came
	 * @param start       the value that {@link #startIn} gave for the request of this page
	 * @param first       the URL of this request
	 * @param evaluations evaluate the paths of the pagination in each page
	 * @return the list, without a page
	 */
	PagedResponse list(FilledOperationNode node, Object start, URI first, EvaluationThreads evaluations);

	/**
	 * @param operation an operation of an invoker with a pagination
	 * @return the pagination; empty when it has no paging kind, or not the part from which the next value comes or to which
	 *         it goes. The check of an invoker refuses such a pagination.
	 */
	static Optional<NodePagination> of(Operation operation) {
		Optional<PageTarget> target = PageTarget.of(operation);
		boolean pagesGiveTheNextValue = operation.pagination().next() != null;
		return switch (PagingKind.of(operation.pagination()).orElse(null)) {
			case OFFSET, PAGE -> target.map(ByNumber::new);
			case CURSOR -> target.filter(_ -> pagesGiveTheNextValue).map(ByCursor::new);
			case LINK -> pagesGiveTheNextValue ? Optional.of(new ByUrl()) : Optional.empty();
			case null -> Optional.empty();
		};
	}

	/** The node or the invoker gives the number at which the list starts. */
	record ByNumber(PageTarget place) implements NodePagination {

		@Override
		public Optional<PageTarget> target() {
			return Optional.of(place);
		}

		@Override
		public Object startIn(NodeFields fields, NodeTexts texts, NodeErrors errors) {
			return place.isPossibleIn(fields, errors)
					? PageNumber.ofStart(place.givenIn(fields, texts), place.fieldIn(fields), texts, errors)
						.map(PageNumber::json)
						.orElse(null)
					: null;
		}

		@Override
		public PagedResponse list(FilledOperationNode node, Object start, URI first, EvaluationThreads evaluations) {
			return new PagedResponse(node.connector().operation(), WholeNumber.of(start).orElseThrow(), node.limits(),
					evaluations);
		}

	}

	/** The node or the invoker can give the cursor of the first page. Without one, the first request stays as it is. */
	record ByCursor(PageTarget place) implements NodePagination {

		/** Stands for the cursor of a page. */
		private static final String ANY_CURSOR = "";

		@Override
		public Optional<PageTarget> target() {
			return Optional.of(place);
		}

		@Override
		public Object startIn(NodeFields fields, NodeTexts texts, NodeErrors errors) {
			if (!place.isPossibleIn(fields, errors)) {
				return null;
			}
			Object start = place.givenIn(fields, texts);
			return texts.areOpen(start) ? null : texts.filledIn(start, place.fieldIn(fields));
		}

		@Override
		public Optional<NodeFields> ofALaterRequest(NodeFields fields) {
			return place.valueIn(fields) == null && place.closedParentIn(fields).isEmpty()
					? Optional.of(place.with(fields, ANY_CURSOR)) : Optional.empty();
		}

		@Override
		public PagedResponse list(FilledOperationNode node, Object start, URI first, EvaluationThreads evaluations) {
			return PagedResponse.ofCursor(node.connector().operation(), start, node.limits(), evaluations);
		}

	}

	/** The first request has the URL of the node, and each page gives the next one. */
	record ByUrl() implements NodePagination {

		@Override
		public Optional<PageTarget> target() {
			return Optional.empty();
		}

		@Override
		public Object startIn(NodeFields fields, NodeTexts texts, NodeErrors errors) {
			return null;
		}

		@Override
		public PagedResponse list(FilledOperationNode node, Object start, URI first, EvaluationThreads evaluations) {
			return PagedResponse.ofLink(node.connector().operation(), first, node.limits(), evaluations);
		}

	}

}
