package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.authentication.RequestMessages;
import io.opencelium.execution.path.ReceivedResponse;

public sealed interface NodeResult permits NodeResult.Done, NodeResult.FailedRequest, NodeResult.Stopped,
		IncorrectNode {

	/** An incorrect node sent no request. */
	default int repeats() {
		return 0;
	}

	record Done(ReceivedResponse response, FilledRequest filledRequest, int repeats) implements NodeResult {

		public Done(ReceivedResponse response, FilledRequest filledRequest) {
			this(response, filledRequest, 0);
		}

	}

	/**
	 * {@code statusCode} can be the one of an authentication step, {@code lastStatusCode} never. {@code response} is
	 * {@code null} for such a step, for an error response that a proxy with credentials can have written, because it
	 * can hold one, and after a stop before the next try, because no response stays in the memory during a wait.
	 */
	record FailedRequest(String alias, List<Integer> round, String path, String step, Integer statusCode,
			NodeErrorCode code, String message, ReceivedResponse response, FilledRequest filledRequest,
			Integer lastStatusCode, boolean afterAPage, int repeats) implements NodeResult {

		public FailedRequest {
			round = List.copyOf(round);
		}

		public FailedRequest(String alias, List<Integer> round, String path, String step, Integer statusCode,
				NodeErrorCode code, String message, ReceivedResponse response, FilledRequest filledRequest) {
			this(alias, round, path, step, statusCode, code, message, response, filledRequest,
					step == null ? statusCode : null, false, 0);
		}

		FailedRequest withTheEarlierRequests(Integer ofTheNode, boolean aPageCame) {
			return new FailedRequest(alias, round, path, step, statusCode, code, message, response, filledRequest, ofTheNode,
					aPageCame, repeats);
		}

		FailedRequest afterAnEarlierTry(FailedRequest earlier, int tries) {
			return new FailedRequest(alias, round, path, step, statusCode, code,
					RequestMessages.withTheTries(message, tries), response, filledRequest,
					lastStatusCode == null ? earlier.lastStatusCode : lastStatusCode, afterAPage, repeats);
		}

		FailedRequest withoutTheResponse() {
			return new FailedRequest(alias, round, path, step, statusCode, code, message, null, filledRequest,
					lastStatusCode, afterAPage, repeats);
		}

		FailedRequest withTheRepeats(int ofAllPages) {
			return new FailedRequest(alias, round, path, step, statusCode, code, message, response, filledRequest,
					lastStatusCode, afterAPage, ofAllPages);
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
					+ ", afterAPage=" + afterAPage + ", repeats=" + repeats + "]";
		}

	}

	record Stopped(@Nullable Integer statusCode, int repeats) implements NodeResult {

		public Stopped(@Nullable Integer statusCode) {
			this(statusCode, 0);
		}

	}

}
