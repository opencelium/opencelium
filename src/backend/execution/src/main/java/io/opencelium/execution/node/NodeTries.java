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

	private final NodeRetry retry;

	private final RunStop stop;

	private final RunWait wait;

	private final InstantSource clock;

	private int repeats;

	NodeTries(@Nullable NodeRetry retry, RunStop stop, RunWait wait, InstantSource clock) {
		this.retry = retry == null ? ONLY_1_TRY : retry;
		this.stop = stop;
		this.wait = wait;
		this.clock = clock;
	}

	NodeResult ofARequest(Function<Boolean, RequestEnd> request) {
		return switch (ofAPage(request)) {
			case RequestEnd.Ended(NodeResult result, _, _) -> result;
			case RequestEnd.NextPage _ -> throw new IllegalStateException("Only a list has a next page.");
		};
	}

	/// The request gets `true` when an earlier try went out.
	RequestEnd ofAPage(Function<Boolean, RequestEnd> request) {
		RequestEnd end = request.apply(false);
		Duration ownLength = retry.delay();
		for (int number = 2; number <= retry.maxAttempts(); number++) {
			Optional<NodeResult.FailedRequest> earlier = failureWithARepeat(end);
			if (earlier.isEmpty()) {
				return end;
			}
			Duration length = lengthOfTheWait(end, ownLength);
			if (length.compareTo(RetryAfter.LONGEST_WAIT) > 0) {
				// Not a shorter wait: the external system refuses a try before its time.
				return end;
			}
			// No variable may hold the response of the failed try during the wait: the response can be large, and the
			// wait can take 1 hour.
			end = new RequestEnd.Ended(earlier.get());
			if (!wait.beforeTheNextTry(length)) {
				return stoppedBeforeARepeat(end);
			}
			end = request.apply(true);
			if (end instanceof RequestEnd.Ended(NodeResult.Stopped _, _, _)) {
				stop.preventsTheNextTry();
				return stoppedBeforeARepeat(new RequestEnd.Ended(earlier.get()));
			}
			repeats++;
			end = afterAnEarlierTry(end, earlier.get(), number);
			ownLength = lengthAfter(ownLength);
		}
		return end;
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
