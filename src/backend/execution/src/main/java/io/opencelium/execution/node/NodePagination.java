package io.opencelium.execution.node;

import java.net.URI;
import java.util.Optional;

import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.paging.PagedResponse;
import io.opencelium.execution.paging.PagingKind;
import io.opencelium.execution.paging.WholeNumber;
import io.opencelium.execution.path.EvaluationThreads;

sealed interface NodePagination {

	Optional<PageTarget> target();

	Object startIn(NodeFields fields, NodeTexts texts, NodeErrors errors);

	/**
	 * Only a cursor can give a later request a body that the first request does not have. The errors and the items of
	 * this body must be known before the first request goes out.
	 */
	default Optional<NodeFields> ofALaterRequest(NodeFields fields) {
		return Optional.empty();
	}

	PagedResponse list(FilledOperationNode node, Object start, URI first, EvaluationThreads evaluations);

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

	record ByCursor(PageTarget place) implements NodePagination {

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
