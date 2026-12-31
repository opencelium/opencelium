package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.RequestCounts;
import io.opencelium.execution.authentication.RequestMessages;
import io.opencelium.execution.path.ReceivedResponse;

public sealed interface NodeResult permits NodeResult.Done, NodeResult.Divided, NodeResult.FailedRequest,
		NodeResult.Stopped, IncorrectNode {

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
	 * An empty list can have no request. The node has no response, because each request has one of its own.
	 * More requests can fail than {@code errors} has, because the number of the errors has a limit.
	 */
	record Divided(RequestCounts requests, List<FailedPart> errors, int repeats) implements NodeResult {

		public Divided {
			errors = List.copyOf(errors);
		}

	}

	/**
	 * {@code statusCode} can be the one of an authentication step, {@code lastStatusCode} never. {@code response} is
	 * {@code null} for such a step, for an error response that a proxy with credentials can have written, because it
	 * can hold one, and after a stop before the next try, because no response stays in the memory during a wait.
	 */
	record FailedRequest(String alias, List<Integer> round, String path, String step, Integer statusCode,
			NodeErrorCode code, String message, ReceivedResponse response, FilledRequest filledRequest,
			Integer lastStatusCode, boolean noReadableResponse, int repeats) implements NodeResult {

		public FailedRequest {
			round = List.copyOf(round);
		}

		public FailedRequest(String alias, List<Integer> round, String path, String step, Integer statusCode,
				NodeErrorCode code, String message, ReceivedResponse response, FilledRequest filledRequest) {
			this(alias, round, path, step, statusCode, code, message, response, filledRequest,
					step == null ? statusCode : null, false, 0);
		}

		FailedRequest withTheEarlierRequests(Integer ofTheNode, boolean hidesTheResponse) {
			return new FailedRequest(alias, round, path, step, statusCode, code, message, response, filledRequest, ofTheNode,
					hidesTheResponse, repeats);
		}

		FailedRequest afterAnEarlierTry(FailedRequest earlier, int tries) {
			return new FailedRequest(alias, round, path, step, statusCode, code,
					RequestMessages.withTheTries(message, tries), response, filledRequest,
					lastStatusCode == null ? earlier.lastStatusCode : lastStatusCode, noReadableResponse, repeats);
		}

		FailedRequest withoutTheResponse() {
			return new FailedRequest(alias, round, path, step, statusCode, code, message, null, filledRequest,
					lastStatusCode, noReadableResponse, repeats);
		}

		FailedRequest withTheRepeats(int ofAllPages) {
			return new FailedRequest(alias, round, path, step, statusCode, code, message, response, filledRequest,
					lastStatusCode, noReadableResponse, ofAllPages);
		}

		/**
		 * Only a response that shows the failure itself, because another one can look like a correct one. None after a
		 * page of a list and for a request of a divided list: a later node could take a part for the whole.
		 */
		public Optional<ReceivedResponse> readableResponse() {
			boolean showsTheFailure = code == NodeErrorCode.STATUS_CODE || code == NodeErrorCode.ERROR_CONDITION;
			return showsTheFailure && !noReadableResponse ? Optional.ofNullable(response) : Optional.empty();
		}

		/**
		 * Without the message and the response: the message can name a value of a filter, and a log line can show the
		 * text of a record.
		 */
		@Override
		public String toString() {
			return "FailedRequest[alias=" + alias + ", round=" + round + ", path=" + path + ", step=" + step
					+ ", statusCode=" + statusCode + ", code=" + code + ", lastStatusCode=" + lastStatusCode
					+ ", noReadableResponse=" + noReadableResponse + ", repeats=" + repeats + "]";
		}

	}

	/** {@code requests} is {@code null} for a node without a divided list. */
	record Stopped(@Nullable Integer statusCode, int repeats, @Nullable RequestCounts requests) implements NodeResult {

		public Stopped(@Nullable Integer statusCode, int repeats) {
			this(statusCode, repeats, null);
		}

		public Stopped(@Nullable Integer statusCode) {
			this(statusCode, 0);
		}

	}

}
