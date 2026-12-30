package io.opencelium.execution.node;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.authentication.RunStop;

/// The object of 1 execution of a node. Each page of a list has its own tries, but the repeats of all pages count
/// together.
final class NodeTries {

	private static final NodeRetry ONLY_1_TRY = new NodeRetry(1, Duration.ZERO);

	private static final Duration LONGEST_WAIT = Duration.ofHours(1);

	private static final Set<Integer> STATUS_CODES_WITH_A_REPEAT = Set.of(408, 429, 500, 502, 503, 504);

	private final NodeRetry retry;

	private final RunStop stop;

	private final RunWait wait;

	private int repeats;

	NodeTries(@Nullable NodeRetry retry, RunStop stop, RunWait wait) {
		this.retry = retry == null ? ONLY_1_TRY : retry;
		this.stop = stop;
		this.wait = wait;
	}

	static NodeTries only1(RunStop stop) {
		return new NodeTries(null, stop, _ -> false);
	}

	NodeResult ofARequest(Function<Boolean, NodeResult> request) {
		return switch (ofAPage(afterATry -> new RequestEnd.Ended(request.apply(afterATry)))) {
			case RequestEnd.Ended(NodeResult result) -> result;
			case RequestEnd.NextPage _ -> throw new IllegalStateException("Only a list has a next page.");
		};
	}

	/// The request gets `true` when an earlier try went out.
	RequestEnd ofAPage(Function<Boolean, RequestEnd> request) {
		RequestEnd end = request.apply(false);
		Duration length = retry.delay();
		for (int number = 2; number <= retry.maxAttempts(); number++) {
			Optional<NodeResult.FailedRequest> earlier = failureWithARepeat(end);
			if (earlier.isEmpty()) {
				return end;
			}
			// No variable may hold the response of the failed try during the wait: the response can be large, and the
			// wait can take 1 hour.
			end = new RequestEnd.Ended(earlier.get());
			if (!wait.beforeTheNextTry(length)) {
				return end;
			}
			end = request.apply(true);
			if (end instanceof RequestEnd.Ended(NodeResult.Stopped _)) {
				stop.preventsTheNextTry();
				return new RequestEnd.Ended(earlier.get());
			}
			repeats++;
			end = afterAnEarlierTry(end, earlier.get(), number);
			length = lengthAfter(length);
		}
		return end;
	}

	private static Optional<NodeResult.FailedRequest> failureWithARepeat(RequestEnd end) {
		return end instanceof RequestEnd.Ended(NodeResult.FailedRequest failed) && canSucceedLater(failed)
				? Optional.of(failed.withoutTheResponse()) : Optional.empty();
	}

	private static boolean canSucceedLater(NodeResult.FailedRequest failed) {
		return switch (failed.code()) {
			case NO_CONNECTION, TIMEOUT -> true;
			case STATUS_CODE -> STATUS_CODES_WITH_A_REPEAT.contains(failed.statusCode());
			default -> false;
		};
	}

	private static RequestEnd afterAnEarlierTry(RequestEnd end, NodeResult.FailedRequest earlier, int number) {
		return end instanceof RequestEnd.Ended(NodeResult.FailedRequest failed)
				? new RequestEnd.Ended(failed.afterAnEarlierTry(earlier, number)) : end;
	}

	private static Duration lengthAfter(Duration length) {
		Duration next = length.multipliedBy(2);
		return next.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : next;
	}

	NodeResult withTheRepeats(NodeResult result) {
		return switch (result) {
			case NodeResult.Done done -> new NodeResult.Done(done.response(), done.filledRequest(), repeats);
			case NodeResult.FailedRequest failed -> failed.withTheRepeats(repeats);
			case NodeResult.Stopped stopped -> new NodeResult.Stopped(stopped.statusCode(), repeats);
			case IncorrectNode incorrect -> incorrect;
		};
	}

}
