package io.opencelium.execution.node;

import java.time.Duration;
import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.authentication.RequestMessages;

/// What an earlier process of the run saved of a node that did not end, so that the node continues. `lost` tells that a
/// request was open at the end of that process, and that it is not safe to send again.
public record NodeProgress(boolean lost, Tries tries, Requests requests) {

	public static final NodeProgress NONE = new NodeProgress(false, new Tries(0, 0, null, null, null),
			new Requests(0, 0, List.of(), false));

	/// The tries that the open request had. A lost request counts as 1 try.
	public int usedTries() {
		return tries.failed() + (lost ? 1 : 0);
	}

	public boolean canTryAgain(@Nullable NodeRetry retry) {
		return usedTries() < (retry == null ? 1 : retry.maxAttempts());
	}

	/// The repeats of all requests of the node, with the lost try when it was one.
	public int repeats() {
		return tries.repeats() + (lost && usedTries() > 1 ? 1 : 0);
	}

	/// The failure of the request that was open at the end of the process, or else of the try before the wait that was
	/// open. `null` without both. Only the list of a node counts its request, so `request` has no meaning here.
	public @Nullable FailedPart openFailure(String alias, String path) {
		return lost ? new FailedPart(path, 0, null, null, null, NodeErrorCode.REQUEST_LOST,
				RequestMessages.ofALostRequest(alias, usedTries())) : tries.error();
	}

	/// The tries of the open request: `failed` of them have their failure, and `error` is the one of the last of them.
	/// `waitLength` is what remains of the wait before the next try, or its full length when that wait starts now.
	/// `statusCode` is the last one of the node.
	public record Tries(int failed, int repeats, @Nullable Duration waitLength, @Nullable FailedPart error,
			@Nullable Integer statusCode) {
	}

	/// The requests of a divided list that ended.
	public record Requests(int done, int failed, List<FailedPart> errors, boolean loginFailed) {

		public Requests {
			errors = List.copyOf(errors);
		}

	}

}
