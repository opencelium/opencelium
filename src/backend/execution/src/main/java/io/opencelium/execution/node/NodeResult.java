package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;

import io.opencelium.execution.path.ReceivedResponse;

public sealed interface NodeResult permits NodeResult.Done, NodeResult.FailedRequest, NodeResult.Stopped,
		IncorrectNode {

	default int repeats() {
		throw new UnsupportedOperationException();
	}

	record Done(ReceivedResponse response, FilledRequest filledRequest) implements NodeResult {

	}

	/**
	 * {@code statusCode} can be the one of an authentication step, {@code lastStatusCode} never. {@code response} is
	 * {@code null} for such a step, and for an error response that a proxy with credentials can have written: it can
	 * hold a credential.
	 */
	record FailedRequest(String alias, List<Integer> round, String path, String step, Integer statusCode,
			NodeErrorCode code, String message, ReceivedResponse response, FilledRequest filledRequest,
			Integer lastStatusCode, boolean afterAPage) implements NodeResult {

		public FailedRequest {
			round = List.copyOf(round);
		}

		public FailedRequest(String alias, List<Integer> round, String path, String step, Integer statusCode,
				NodeErrorCode code, String message, ReceivedResponse response, FilledRequest filledRequest) {
			this(alias, round, path, step, statusCode, code, message, response, filledRequest,
					step == null ? statusCode : null, false);
		}

		FailedRequest withTheEarlierRequests(Integer ofTheNode, boolean aPageCame) {
			return new FailedRequest(alias, round, path, step, statusCode, code, message, response, filledRequest, ofTheNode,
					aPageCame);
		}

		/**
		 * Only a response that shows the failure itself, because another one can look like a correct one. After a page
		 * of a list there is none, because a later node could take a part of the list for the full list.
		 */
		public Optional<ReceivedResponse> readableResponse() {
			boolean showsTheFailure = code == NodeErrorCode.STATUS_CODE || code == NodeErrorCode.ERROR_CONDITION;
			return showsTheFailure && !afterAPage ? Optional.ofNullable(response) : Optional.empty();
		}

		/**
		 * Without the message and the response: the message can name a value of a filter, and a log line can show the
		 * text of a record.
		 */
		@Override
		public String toString() {
			return "FailedRequest[alias=" + alias + ", round=" + round + ", path=" + path + ", step=" + step
					+ ", statusCode=" + statusCode + ", code=" + code + ", lastStatusCode=" + lastStatusCode
					+ ", afterAPage=" + afterAPage + "]";
		}

	}

	record Stopped(Integer statusCode) implements NodeResult {

	}

}
