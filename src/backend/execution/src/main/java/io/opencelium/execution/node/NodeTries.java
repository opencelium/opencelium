package io.opencelium.execution.node;

import java.time.Duration;
import java.time.InstantSource;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.request.RetryAfter;

/// The object of 1 execution of a node. Each page of a list and each request of a divided list has its own tries, but
/// the repeats of all of them count together.
final class NodeTries {

	private static final NodeRetry ONLY_1_TRY = new NodeRetry(1, Duration.ZERO);

	private static final Set<Integer> STATUS_CODES_WITH_A_REPEAT = Set.of(408, 429, 500, 502, 503, 504);

	private final FilledNode node;

	private final NodeRetry retry;

	private final RunStop stop;

	private final RunWait wait;

	private final InstantSource clock;

	private final OpenRequest open;

	/// Of the first request, which was open at the end of an earlier process.
	private NodeProgress earlier;

	private int repeats;

	NodeTries(FilledNode node, RunStop stop, RunWait wait, InstantSource clock, OpenRequest open,
			NodeProgress earlier) {
		this.node = node;
		this.retry = node.retry() == null ? ONLY_1_TRY : node.retry();
		this.stop = stop;
		this.wait = wait;
		this.clock = clock;
		this.open = open;
		this.earlier = earlier;
		this.repeats = earlier.repeats();
	}

	int repeats() {
		return repeats;
	}

	NodeResult ofARequest(Function<Boolean, RequestEnd> request) {
		return switch (ofAPage(request)) {
			case RequestEnd.Ended(NodeResult result, _, _) -> result;
			case RequestEnd.NextPage _ -> throw new IllegalStateException("Only a list has a next page.");
		};
	}

	/// The request gets `true` when an earlier try went out.
	RequestEnd ofAPage(Function<Boolean, RequestEnd> request) {
		NodeProgress before = earlier;
		earlier = NodeProgress.NONE;
		if (before.lost() && !before.canTryAgain(retry)) {
			return new RequestEnd.Ended(failureOf(before));
		}
		int number = before.usedTries() + 1;
		Duration ownLength = retry.delay();
		for (int later = 2; later < number; later++) {
			ownLength = lengthAfter(ownLength);
		}
		RequestEnd end;
		Optional<NodeResult.FailedRequest> failure;
		Duration length;
		if (number == 1) {
			end = request.apply(false);
			number = 2;
			failure = failureWithARepeat(end);
			length = lengthOfTheWait(end, ownLength);
		}
		else {
			// Not examined again: the earlier process decided that this try comes.
			failure = Optional.of(failureOf(before));
			end = new RequestEnd.Ended(failure.get());
			Duration remaining = before.tries().waitLength();
			// A lost request went out after its wait, so its next try has a new wait.
			length = before.lost() || remaining == null ? ownLength : remaining;
		}
		// A too long wait ends the tries. Not a shorter wait: the external system refuses a try before its time.
		while (failure.isPresent() && number <= retry.maxAttempts()
				&& length.compareTo(RetryAfter.LONGEST_WAIT) <= 0) {
			NodeResult.FailedRequest last = failure.get();
			// No variable may hold the response of the failed try during the wait: the response can be large, and the
			// wait can take 1 hour.
			end = new RequestEnd.Ended(last);
			if (!waitBeforeTheTry(number, length, last)) {
				return stoppedBeforeARepeat(end);
			}
			end = request.apply(true);
			if (end instanceof RequestEnd.Ended(NodeResult.Stopped _, _, _)) {
				stop.preventsTheNextTry();
				return stoppedBeforeARepeat(new RequestEnd.Ended(last));
			}
			repeats++;
			end = afterAnEarlierTry(end, last, number);
			number++;
			ownLength = lengthAfter(ownLength);
			failure = failureWithARepeat(end);
			length = lengthOfTheWait(end, ownLength);
		}
		if (number > 2 && end instanceof RequestEnd.NextPage) {
			open.beforeTheNextPage(repeats);
		}
		return end;
	}

	/// The failed request that an earlier process left. No process saves a response.
	private NodeResult.FailedRequest failureOf(NodeProgress before) {
		FailedPart failure = before.openFailure(node.alias(), node.path());
		return new NodeResult.FailedRequest(node.alias(), node.round(), failure.path(), failure.step(),
				failure.statusCode(), failure.code(), failure.message(), null, node.filledRequest())
			.withTheEarlierRequests(before.tries().statusCode(), false);
	}

	/// The write has the failure, because a stop can end this wait in a later process.
	private boolean waitBeforeTheTry(int number, Duration length, NodeResult.FailedRequest last) {
		FailedPart error = new FailedPart(last.path(), 0, null, last.step(), last.statusCode(), last.code(),
				last.message());
		open.beforeARepeat(new NodeProgress.Tries(number - 1, repeats, length, error, last.lastStatusCode()));
		return wait.beforeTheNextTry(length);
	}

	/// When the next process continues the run, it executes the node again, so the node has no result here.
	private RequestEnd stoppedBeforeARepeat(RequestEnd failure) {
		return stop.leavesItsNodesOpen() ? new RequestEnd.Ended(new NodeResult.Stopped(null)) : failure;
	}

	private Duration lengthOfTheWait(RequestEnd end, Duration ownLength) {
		return end instanceof RequestEnd.Ended(_, RetryAfter retryAfter, _) && retryAfter != null
				? retryAfter.waitFrom(clock.instant()) : ownLength;
	}

	private static Optional<NodeResult.FailedRequest> failureWithARepeat(RequestEnd end) {
		return end instanceof RequestEnd.Ended(NodeResult.FailedRequest failed, _, boolean refused)
				&& (refused || canSucceedLater(failed)) ? Optional.of(failed.withoutTheResponse()) : Optional.empty();
	}

	private static boolean canSucceedLater(NodeResult.FailedRequest failed) {
		return switch (failed.code()) {
			case NO_CONNECTION, TIMEOUT -> true;
			case STATUS_CODE -> STATUS_CODES_WITH_A_REPEAT.contains(failed.statusCode());
			default -> false;
		};
	}

	private static RequestEnd afterAnEarlierTry(RequestEnd end, NodeResult.FailedRequest earlier, int number) {
		return end instanceof RequestEnd.Ended(NodeResult.FailedRequest failed, RetryAfter retryAfter, boolean refused)
				? new RequestEnd.Ended(failed.afterAnEarlierTry(earlier, number), retryAfter, refused) : end;
	}

	private static Duration lengthAfter(Duration length) {
		Duration next = length.multipliedBy(2);
		return next.compareTo(RetryAfter.LONGEST_WAIT) > 0 ? RetryAfter.LONGEST_WAIT : next;
	}

	NodeResult withTheRepeats(NodeResult result) {
		return switch (result) {
			case NodeResult.Done done -> new NodeResult.Done(done.response(), done.filledRequest(), repeats);
			case NodeResult.Divided divided -> new NodeResult.Divided(divided.requests(), divided.errors(), repeats);
			case NodeResult.FailedRequest failed -> failed.withTheRepeats(repeats);
			case NodeResult.Stopped stopped -> new NodeResult.Stopped(stopped.statusCode(), repeats, stopped.requests());
			case IncorrectNode incorrect -> incorrect;
		};
	}

}
