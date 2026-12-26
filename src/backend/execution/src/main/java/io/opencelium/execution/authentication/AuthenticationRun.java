package io.opencelium.execution.authentication;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;

import org.springframework.stereotype.Component;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.request.HeldSizes;
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.request.SharedConnector;
import io.opencelium.execution.request.StepItemValues;

/**
 * Runs the authentication steps that 1 request needs, and then that request. This last request is the operation of a
 * connector test, or the {@link LastRequest} of another caller, for example of a node.
 * <p>
 * The last request needs an authentication step when it names a step item of that step, directly or through a
 * computed item, and also when the request of a needed step does. Before the first send, the run compares the address
 * of each needed step and of the last request with the accepted addresses of the connector, from the public values alone,
 * and it reads no protected value before that. Then it sends the needed steps in the order of the step references,
 * gives the values of their step items to the next requests, and sends the last request. The first failed step ends the
 * run.
 * <p>
 * A step item with a {@code lifetime} can have a kept value. After the comparison of the addresses, the run asks the
 * kept values of the connector for the valid values of these items, and it sends no step that only a kept item needs:
 * the request uses the kept value. The run sends the steps inside the call to the kept values, so that an implementation
 * can let 1 send of the steps at a time proceed for 1 connector. After the full response of a step, the run gives the
 * value of each of its step items with a lifetime to the kept values, with the number of seconds of that lifetime. The
 * lifetime is a number of the invoker or the number that the response of the step gives at the path of a step reference.
 * A response without a whole number from 1 to 2147483647 at that path gives no lifetime, and the value is used for the
 * run and not kept; it is no failure of the step. A value never stays without the outcome of its request: when the
 * steps end because a request cannot go out, the run drops the values of the steps, and when the last request, which is
 * sent after the call to the kept values, cannot go out or fails with an exception, the run ends the values that the steps
 * kept. A request that waits for its response holds nothing of the kept values.
 * <p>
 * A value of a step or of the connector can make a request incorrect, for example a line break in a header. Such a
 * request does not go out and ends the run. The outcome of a connector test lists it as the last request, failed with the
 * reason {@code INCORRECT_VALUE}. Another caller gets the step that cannot go out. The run then also ends the kept
 * values, because a kept value can be the incorrect one.
 * <p>
 * A request that names a kept item, directly or through a computed item, and gets the status code 401 shows that the
 * external system no longer accepts the kept value. The run then ends the kept values, asks them again, sends the steps
 * that the kept values no longer make unnecessary and sends the requests again. It repeats 1 time for each run, so a
 * second 401 ends the run as a failed request. The status code 403, and the status code 401 of a request that names no
 * kept item, give no repeat, because new steps cannot change their answer. For the pages of 1 list, the caller makes 1 run
 * for each page, and {@link PageStepValues} gives the values without a lifetime to the next page. Such a value counts as a
 * kept value there, so each page has a repeat of its own. The outcome of a connector test lists the requests of both
 * attempts in their order. The comparison of the addresses before the first send is not repeated; each request still
 * compares its address again at its own build.
 * <p>
 * The outcome of a connector test also lists each step that a kept value made unnecessary, as a kept step at its place in
 * the order of the step references; a step that only a kept step needs is no request of the run, and the outcome does not
 * list it. Each request has the ID and the name of its step or operation, and the time until its full response (none for a
 * kept step and for a request without a full response). Only a failed request also has the facts that its message can name:
 * its host, its items and its paths. The facts hold names, paths and the host of the public values, never a value of an
 * item.
 * <p>
 * Each step reads the protected values at its own build, through the supplier of the connector, after the Request
 * Builder compares the address of that step again. No object of the run keeps a copy of them after the build. A kept
 * value is a text of the run for its request, as the value of a step item is.
 * <p>
 * The run asks the request client for the paths of the step items that a request of the run names, and for no other
 * path of a step, with the paths of their lifetimes as optional paths. The values of the step items stay in the memory
 * until the last request, so the kept and the new values of an attempt have {@link HeldSizes#valueCharacters()} of the
 * connector or less together. A step whose values go above this limit fails
 * as a step that gives no value, and the run keeps no value of it. A request goes through the proxy of the
 * connector, which the run asks for at each send, because the request client zeroes the proxy password after it.
 * <p>
 * The run of a workflow can be stopped. So the run of the steps looks at its {@link RunStop} before it builds each request:
 * each step, the last request, and each request of the repeat. After the stop, it sends none of them. It looks after the
 * wait for the kept values, because another node can send the steps during this wait. Nothing stops a connector test.
 */
@Component
public final class AuthenticationRun {

	/** Takes no value: the run of a connector without a step item that has a lifetime. */
	private static final KeptValues.Keep KEEPS_NOTHING = new KeptValues.Keep() {

		@Override
		public void value(String item, String value, int lifetimeSeconds) {
		}

		@Override
		public void drop() {
		}

	};

	private final RequestBuilder builder;

	private final RequestClient client;

	/**
	 * @param builder builds each request of the run
	 * @param client  sends each request of the run
	 */
	public AuthenticationRun(RequestBuilder builder, RequestClient client) {
		this.builder = builder;
		this.client = client;
	}

	/**
	 * Runs the authentication steps that the operation needs, and then the request of the operation, without kept
	 * values: each needed step is sent, and no value stays after the run.
	 *
	 * @param operation the operation, with its request and its responses
	 * @param steps     the authentication steps of the invoker, in the order of the invoker
	 * @param config    the items of the config of the invoker, with the access of each item and the text of each
	 *                  private item
	 * @param connector the values, the accepted addresses, the limits and the proxy of the connector
	 * @return as {@link #run(Operation, List, List, ConnectorParts, KeptValues)}
	 * @throws IllegalArgumentException as {@link #run(Operation, List, List, ConnectorParts, KeptValues)}
	 * @throws IllegalStateException    as {@link #run(Operation, List, List, ConnectorParts, KeptValues)}
	 */
	public RunOutcome run(Operation operation, List<Operation> steps, List<ConfigItem> config,
			ConnectorParts connector) {
		return run(operation, steps, config, connector, KeptValues.none());
	}

	/**
	 * Runs the authentication steps that the operation needs, and then the request of the operation, with the kept
	 * values of the connector.
	 *
	 * @param operation the operation, with its request and its responses
	 * @param steps     the authentication steps of the invoker, in the order of the invoker
	 * @param config    the items of the config of the invoker, with the access of each item, the text of each private
	 *                  item, and the lifetime of each step item that has one
	 * @param connector the values, the accepted addresses, the limits and the proxy of the connector
	 * @param kept      the kept values of the connector
	 * @return each sent request in its order, no address, or the new address of a request; the run sends no request
	 *         when a request has a new address or no address before the first send. After a repeat, the sent requests
	 *         of the first attempt come first, with the request that got the status code 401. A request that a value makes
	 *         incorrect is the last one, as a failed request that did not go out.
	 * @throws IllegalArgumentException when a text of the invoker has an incorrect placeholder, which the check of an
	 *                                  invoker refuses; the message holds no part of the text
	 * @throws IllegalStateException    when a request fails in another way than a failure of the connection, as the
	 *                                  request client says; the message holds no part of a value
	 */
	public RunOutcome run(Operation operation, List<Operation> steps, List<ConfigItem> config,
			ConnectorParts connector, KeptValues kept) {
		ConnectorParts withTheInvoker = connector.with(config, steps);
		InvokerRequests requests = new InvokerRequests(builder, client, withTheInvoker);
		List<SentRequest> sent = new ArrayList<>();
		for (Round<Attempt> round : rounds(new OperationRequest(operation, requests), requests, withTheInvoker, kept,
				new PageStepValues(), new RunStop())) {
			sent.addAll(round.steps());
			switch (round.end()) {
				case RunEnd.FailedStep<Attempt> _ -> {
					// The failed step is the last one of the steps.
				}
				case RunEnd.Refused<Attempt>(_, Refusal reason, _) -> {
					return outcomeOf(reason, sent);
				}
				case RunEnd.Last<Attempt>(Attempt.Refused(Refusal reason), _) -> {
					if (reason instanceof Refusal.IncorrectValue) {
						sent.add(requests.incorrectOf(null, operation));
					}
					return outcomeOf(reason, sent);
				}
				case RunEnd.Last<Attempt>(Attempt.Made made, _) ->
					sent.add(requests.sentOf(null, operation, List.of(), made));
				case RunEnd.Stopped<Attempt> _ -> throw new IllegalStateException("Nothing stops a connector test.");
			}
		}
		return new RunOutcome.Sent(sent);
	}

	/**
	 * Runs the authentication steps that the last request of a caller needs, and then this request.
	 *
	 * @param last      the last request; the run sends it 1 time, or 2 times after a repeat
	 * @param connector the connector with the items and the authentication steps of its invoker; the limits are the ones of
	 *                  the steps
	 * @param kept      the kept values of the connector
	 * @param shared    the values without a lifetime of the runs before this one, for the pages of 1 list; a new object for
	 *                  the first page and for each other request. The run adds its own values.
	 * @param stop      the stop of the run of the workflow. After it, no request goes out.
	 * @param <R>       what the last request gives
	 * @return the result of the last request, or the step that ended the run; {@link RunEnd.Stopped} only when the stop kept
	 *         a request from going out
	 * @throws IllegalStateException when a request fails in another way than a failure of the connection, as the request
	 *                               client says; the message holds no part of a value
	 */
	public <R> RunEnd<R> run(LastRequest<R> last, ConnectorParts connector, KeptValues kept, PageStepValues shared,
			RunStop stop) {
		InvokerRequests requests = new InvokerRequests(builder, client, connector);
		return rounds(last, requests, connector, kept, shared, stop).getLast().end();
	}

	/**
	 * The outcome of a connector test whose last request cannot go out.
	 *
	 * @param requests the requests of the run, with that request as the last one when a value makes it incorrect; no part
	 *                 of the outcome when that request has no accepted address
	 */
	private static RunOutcome outcomeOf(Refusal reason, List<SentRequest> requests) {
		return switch (reason) {
			case RunOutcome.NoAddress noAddress -> noAddress;
			case RunOutcome.NewAddress newAddress -> newAddress;
			case Refusal.IncorrectValue _ -> new RunOutcome.Sent(requests);
		};
	}

	/** @return the 1 attempt of the run, or the 2 attempts of a run with a repeat */
	private static <R> List<Round<R>> rounds(LastRequest<R> last, InvokerRequests requests, ConnectorParts connector,
			KeptValues kept, PageStepValues shared, RunStop stop) {
		Set<String> itemNames = last.itemNames();
		Function<Set<String>, RunPlan> planWith = valid -> RunPlan.of(itemNames, connector.shared(), valid);
		RunPlan all = planWith.apply(Set.of());
		Optional<RunEnd.Refused<R>> refused = refusedBeforeTheFirstSend(all, last, connector.shared());
		if (refused.isPresent()) {
			return List.of(new Round<>(List.of(), refused.get(), false));
		}
		Round<R> first = runOnce(all, planWith, last, requests, kept, shared, stop, false);
		if (!first.keptValueRefused()) {
			return List.of(first);
		}
		kept.end();
		shared.end();
		return List.of(first, runOnce(all, planWith, last, requests, kept, shared, stop, true));
	}

	/**
	 * The result of the comparison of the address of each request of the run with the accepted addresses, from the
	 * public values alone, in the order of the run.
	 *
	 * @return the first request that does not have an accepted address; empty when each request has one
	 */
	private static <R> Optional<RunEnd.Refused<R>> refusedBeforeTheFirstSend(RunPlan plan, LastRequest<R> last,
			SharedConnector connector) {
		return StepAddresses.firstRefused(plan, connector)
			.map(step -> new RunEnd.Refused<R>(step.stepId(), step.reason(), false))
			.or(() -> StepAddresses.refusalOf(last.address(), connector.acceptedAddresses())
				.map(reason -> new RunEnd.Refused<>(null, reason, false)));
	}

	/**
	 * Sends the authentication steps that the valid kept values do not make unnecessary, and then the last request, 1
	 * time.
	 *
	 * @param all      the plan without kept values
	 * @param planWith gives the plan without the steps that these valid kept items make unnecessary
	 * @param repeat   {@code true} for the second attempt of the run
	 */
	private static <R> Round<R> runOnce(RunPlan all, Function<Set<String>, RunPlan> planWith, LastRequest<R> last,
			InvokerRequests requests, KeptValues kept, PageStepValues shared, RunStop stop, boolean repeat) {
		Set<String> keepable = all.lifetimeItems();
		KeptValues used = keepable.isEmpty() ? KeptValues.none() : kept;
		KeptValues.Send<StepsResult> send = (valid, keep) -> {
			Map<String, String> known = shared.with(valid);
			return sendSteps(all, planWith.apply(known.keySet()), known, keep, shared, requests, stop);
		};
		StepsResult sentSteps = keepable.isEmpty() ? send.send(Map.of(), KEEPS_NOTHING) : kept.use(keepable, send);
		boolean afterAnotherOne = repeat || sentSteps.sent().stream().anyMatch(AuthenticationRun::wentOut);
		return switch (sentSteps) {
			case StepsResult.Failed failed -> new Round<>(failed.sent(),
					new RunEnd.FailedStep<>(failed.sent().getLast()), failed.keptValueRefused());
			case StepsResult.Refused refused -> {
				if (refused.reason() instanceof Refusal.IncorrectValue) {
					// A kept value can be the incorrect one, and it would stop each run until the end of its lifetime.
					used.end();
				}
				yield new Round<>(refused.sent(),
						new RunEnd.Refused<>(refused.stepId(), refused.reason(), afterAnotherOne), false);
			}
			case StepsResult.Stopped stopped -> new Round<>(stopped.sent(), new RunEnd.Stopped<>(), false);
			case StepsResult.Done done when stop.isSet() -> new Round<>(done.sent(), new RunEnd.Stopped<>(), false);
			case StepsResult.Done done -> {
				LastRequest.Result<R> result = sendLast(last, done.stepValues(), used);
				yield new Round<>(done.sent(), new RunEnd.Last<>(result.value(), afterAnotherOne),
						refusesAKeptValue(result.answer(), done.last()));
			}
		};
	}

	/**
	 * Sends the authentication steps of the plan in their order, with the valid kept values as the values of their
	 * items, and gives the value of each step item with a lifetime to the kept values after the response of its step. The
	 * values without a lifetime go to the shared values. The list of the sent requests also has each step that a kept value
	 * made unnecessary, at its place in the order of the plan without kept values: the steps before the failed step, and all
	 * of them when no step failed. A step that a value makes incorrect does not go out, and it is the last one of the list,
	 * as a failed step. A step that the stop keeps from going out is not in the list.
	 *
	 * @param all  the plan without kept values
	 * @param plan the plan that this send follows, without the steps that the valid kept values make unnecessary
	 */
	private static StepsResult sendSteps(RunPlan all, RunPlan plan, Map<String, String> kept, KeptValues.Keep keep,
			PageStepValues shared, InvokerRequests requests, RunStop stop) {
		Map<String, String> stepValues = new HashMap<>(kept);
		List<SentRequest> sent = new ArrayList<>();
		for (RunPlan.Planned planned : plan.steps()) {
			if (stop.isSet()) {
				return new StepsResult.Stopped(withKeptSteps(sent, all, plan, false));
			}
			switch (requests.attempt(planned.step(), planned.valuePaths(), planned.lifetimePaths(),
					new StepItemValues(stepValues))) {
				case Attempt.Refused refused -> {
					keep.drop();
					if (refused.reason() instanceof Refusal.IncorrectValue) {
						sent.add(requests.incorrectOf(planned.stepId(), planned.step()));
					}
					return new StepsResult.Refused(withKeptSteps(sent, all, plan, false), planned.stepId(),
							refused.reason());
				}
				case Attempt.Made made -> {
					RequestOutcome outcome = takeValues(planned, made.outcome(), stepValues, keep, shared,
							requests.maxStepValueCharacters());
					sent.add(requests.sentOf(planned.stepId(), planned.step(), planned.valuePaths(),
							new Attempt.Made(outcome, made.durationMs())));
					if (outcome.reason() != null) {
						LastRequest.Answer answer = LastRequest.Answer.of(outcome.reason(), outcome.statusCode());
						return new StepsResult.Failed(withKeptSteps(sent, all, plan, false),
								refusesAKeptValue(answer, planned));
					}
				}
			}
		}
		return new StepsResult.Done(withKeptSteps(sent, all, plan, true), stepValues, plan.last());
	}

	/**
	 * The sent requests with each step that a kept value made unnecessary. A kept step goes before the first sent step
	 * that follows it in the order of the plan without kept values. A kept step that follows each sent step goes at the
	 * end when the steps are complete, and is no part of the list when a step failed before it, because the run never
	 * reached it.
	 *
	 * @param sent     the sent steps in their order
	 * @param all      the plan without kept values
	 * @param plan     the plan that the send followed
	 * @param complete {@code true} when no step failed
	 */
	private static List<SentRequest> withKeptSteps(List<SentRequest> sent, RunPlan all, RunPlan plan,
			boolean complete) {
		List<RunPlan.Planned> keptSteps = plan.keptSteps(all);
		if (keptSteps.isEmpty()) {
			return sent;
		}
		Map<String, Integer> positions = new HashMap<>();
		List<RunPlan.Planned> allSteps = all.steps();
		for (int i = 0; i < allSteps.size(); i++) {
			positions.put(allSteps.get(i).stepId(), i);
		}
		// The kept steps are in the order of their positions, so 1 walk through the 2 lists is sufficient.
		List<SentRequest> listed = new ArrayList<>();
		int nextKept = 0;
		for (SentRequest step : sent) {
			while (nextKept < keptSteps.size()
					&& positions.get(keptSteps.get(nextKept).stepId()) < positions.get(step.stepId())) {
				listed.add(keptRequestOf(keptSteps.get(nextKept)));
				nextKept++;
			}
			listed.add(step);
		}
		if (complete) {
			keptSteps.subList(nextKept, keptSteps.size()).forEach(kept -> listed.add(keptRequestOf(kept)));
		}
		return listed;
	}

	private static SentRequest keptRequestOf(RunPlan.Planned step) {
		return new SentRequest(step.stepId(), step.stepId(), step.step().name(), true, null, null, null,
				RequestFacts.NONE);
	}

	/** @return {@code true} for a request that the run sent: no kept step and no request that a value makes incorrect */
	private static boolean wentOut(SentRequest request) {
		return !request.kept() && request.reason() != RequestOutcome.Reason.INCORRECT_VALUE;
	}

	/**
	 * Puts the value of each step item of the step into the step values, and gives it to the kept values when the item
	 * has a lifetime that the invoker or the response gives, else to the shared values. The call is at the full response of
	 * the step, because the lifetime starts then. A failed step has no values.
	 *
	 * @param maxCharacters the most characters that the step values have together
	 * @return the outcome of the step; no value when the step values are above the limit of the characters, and then the
	 *         kept values and the shared values got none of the step
	 */
	private static RequestOutcome takeValues(RunPlan.Planned planned, RequestOutcome outcome,
			Map<String, String> stepValues, KeptValues.Keep keep, PageStepValues shared, long maxCharacters) {
		if (outcome.reason() != null) {
			return outcome;
		}
		Map<String, String> values = new HashMap<>();
		planned.itemPaths().forEach((item, path) -> {
			String value = outcome.values().get(path);
			if (value != null) {
				values.put(item, value);
			}
		});
		stepValues.putAll(values);
		if (stepValues.values().stream().mapToLong(String::length).sum() > maxCharacters) {
			return new RequestOutcome(RequestOutcome.Reason.NO_VALUE, outcome.statusCode());
		}
		values.forEach((item, value) -> {
			ItemLifetime lifetime = planned.lifetimes().get(item);
			OptionalInt found = lifetime == null ? OptionalInt.empty() : lifetime.secondsIn(outcome);
			found.ifPresentOrElse(seconds -> keep.value(item, value, seconds), () -> shared.add(item, value));
		});
		return outcome;
	}

	/**
	 * Sends the last request with the values of the steps, after the steps. When it cannot go out or fails with an
	 * exception, the external system did not accept the values, and the kept values end the values that the steps kept.
	 *
	 * @param kept the kept values that ran the steps
	 */
	private static <R> LastRequest.Result<R> sendLast(LastRequest<R> last, Map<String, String> stepValues,
			KeptValues kept) {
		LastRequest.Result<R> result;
		try {
			result = last.send(new StepItemValues(stepValues));
		}
		catch (RuntimeException failure) {
			try {
				kept.end();
			}
			catch (RuntimeException endFailed) {
				failure.addSuppressed(endFailed);
			}
			throw failure;
		}
		if (result.answer() == LastRequest.Answer.NOT_SENT) {
			kept.end();
		}
		return result;
	}

	/**
	 * @return {@code true} when the request got the status code 401 and used a kept value: the external system refuses
	 *         the kept value, so the steps must run again. Another status code, and a request without a kept item, give
	 *         {@code false}.
	 */
	private static boolean refusesAKeptValue(LastRequest.Answer answer, RunPlan.Planned request) {
		return answer == LastRequest.Answer.UNAUTHORIZED && request.namesKeptItem();
	}

	/**
	 * What 1 attempt of the run gave.
	 *
	 * @param steps            each sent step in its order, also the failed one, each step that a kept value made
	 *                         unnecessary, and a step that a value makes incorrect
	 * @param end              the end of the attempt
	 * @param keptValueRefused {@code true} when a request that used a kept value got the status code 401, so that the run
	 *                         repeats the attempt 1 time
	 */
	private record Round<R>(List<SentRequest> steps, RunEnd<R> end, boolean keptValueRefused) {

	}

	/** What the send of the authentication steps gave. */
	private sealed interface StepsResult {

		/**
		 * @return the sent steps in their order, with each step that a kept value made unnecessary, and with a step that a
		 *         value makes incorrect as the last one
		 */
		List<SentRequest> sent();

		/**
		 * Each step went out and none failed.
		 *
		 * @param stepValues the value of each step item, kept or new, by item name; a value can be a credential
		 * @param last       the last request in the plan that sent the steps, which notes whether it names a kept item
		 */
		record Done(List<SentRequest> sent, Map<String, String> stepValues, RunPlan.Planned last)
				implements StepsResult {

			/** Only the number of requests and of values: a value can be a credential, and a log line shows a record. */
			@Override
			public String toString() {
				return "Done[sent=" + sent.size() + ", stepValues=" + stepValues.size() + "]";
			}

		}

		/**
		 * The last one of the steps failed.
		 *
		 * @param keptValueRefused {@code true} when it got the status code 401 and used a kept value
		 */
		record Failed(List<SentRequest> sent, boolean keptValueRefused) implements StepsResult {

		}

		/** The step with this ID cannot go out. */
		record Refused(List<SentRequest> sent, String stepId, Refusal reason) implements StepsResult {

		}

		/** The next step did not go out because of the stop. */
		record Stopped(List<SentRequest> sent) implements StepsResult {

		}

	}

}
