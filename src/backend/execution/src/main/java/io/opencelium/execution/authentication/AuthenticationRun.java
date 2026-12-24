package io.opencelium.execution.authentication;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.path.ResponsePath;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.request.RequestPreparation;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.request.StepItemValues;

/**
 * Runs the authentication steps that the request of 1 operation needs, and then that request.
 * <p>
 * An operation needs an authentication step when its request names a step item of that step, directly or through a
 * computed item, and also when the request of a needed step does. Before the first send, the run compares the address
 * of each needed step and of the operation with the accepted addresses of the connector, from the public values alone,
 * and it reads no protected value before that. Then it sends the needed steps in the order of the step references,
 * gives the values of their step items to the next requests, and sends the request of the operation last. The first
 * failed step ends the run.
 * <p>
 * A step item with a {@code lifetime} can have a kept value. After the comparison of the addresses, the run asks the
 * kept values of the connector for the valid values of these items, and it sends no step that only a kept item needs:
 * the request uses the kept value. The run sends the steps inside the call to the kept values, so that an implementation
 * can let 1 send of the steps at a time proceed for 1 connector. After the full response of a step, the run gives the
 * value of each of its step items with a lifetime to the kept values, with the number of seconds of that lifetime. The
 * lifetime is a number of the invoker or the number that the response of the step gives at the path of a step reference.
 * A response without a whole number from 1 to 2147483647 at that path gives no lifetime, and the value is used for the
 * run and not kept; it is no failure of the step. A value never stays without the outcome of its request: when the
 * steps end because a request has no address or a new address, the run drops the values of the steps, and when the
 * request of the operation, which is sent after the call to the kept values, has no address or fails with an exception,
 * the run ends the values that the steps kept. A request that waits for its response holds nothing of the kept values.
 * <p>
 * A request that names a kept item, directly or through a computed item, and gets the status code 401 shows that the
 * external system no longer accepts the kept value. The run then ends the kept values, asks them again, sends the steps
 * that the kept values no longer make unnecessary and sends the requests again. It repeats 1 time for each run, so a
 * second 401 ends the run as a failed request. The status code 403, and the status code 401 of a request that names no
 * kept item, give no repeat, because new steps cannot change their answer. The outcome lists the requests of both
 * attempts in their order. The comparison of the addresses before the first send is not repeated; each request still
 * compares its address again at its own build.
 * <p>
 * The outcome also lists each step that a kept value made unnecessary, as a kept step at its place in the order of the
 * step references; a step that only a kept step needs is no request of the run, and the outcome does not list it. Each
 * request has the ID and the name of its step or operation, the time until its full response (none for a kept step and
 * for a request without a full response), and the facts that a message about it can name: its host, its items and its
 * paths. The facts hold names, paths and the host of the public values, never a value of an item.
 * <p>
 * Each request reads the protected values at its own build, through the supplier of the connector, after the Request
 * Builder compares the address of that request again. No object of the run keeps a copy of them after the build. A kept
 * value is a text of the run for its request, as the value of a step item is.
 * <p>
 * The run asks the request client for the paths of the step items that a request of the run names, and for no other
 * path of a step, with the paths of their lifetimes as optional paths. The values of the step items stay in the memory
 * until the last request, so the kept and the new values of an attempt have
 * {@value ResponsePath#MAX_VALUE_CHARACTERS} characters or less together. A step whose values go above this limit fails
 * as a step that gives no value, and the run keeps no value of it. A request goes through the proxy of the
 * connector, which the run asks for at each send, because the request client zeroes the proxy password after it.
 */
@Component
public final class AuthenticationRun {

	private static final int UNAUTHORIZED = 401;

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
	 *         of the first attempt come first, with the request that got the status code 401.
	 * @throws IllegalArgumentException when a request needs a value above a limit of the Request Builder; the message
	 *                                  holds no part of a value
	 * @throws IllegalStateException    when a request fails in another way than a failure of the connection, as the
	 *                                  request client says; the message holds no part of a value
	 */
	public RunOutcome run(Operation operation, List<Operation> steps, List<ConfigItem> config,
			ConnectorParts connector, KeptValues kept) {
		RunPlan all = RunPlan.of(operation, steps, config);
		Optional<RunOutcome> refused = refusedBeforeTheFirstSend(all, config, connector);
		if (refused.isPresent()) {
			return refused.get();
		}
		Round first = runOnce(all, operation, steps, config, connector, kept);
		if (first.keptValueRefused() && first.outcome() instanceof RunOutcome.Sent firstAttempt) {
			kept.end();
			return joined(firstAttempt, runOnce(all, operation, steps, config, connector, kept).outcome());
		}
		return first.outcome();
	}

	/**
	 * Sends the authentication steps that the valid kept values do not make unnecessary, and then the request of the
	 * operation, 1 time.
	 *
	 * @param all the plan without kept values
	 */
	private Round runOnce(RunPlan all, Operation operation, List<Operation> steps, List<ConfigItem> config,
			ConnectorParts connector, KeptValues kept) {
		Set<String> keepable = all.lifetimeItems();
		StepsResult sentSteps = keepable.isEmpty() ? sendSteps(all, all, Map.of(), KEEPS_NOTHING, config, connector)
				: kept.use(keepable, (valid, keep) -> sendSteps(all, RunPlan.of(operation, steps, config, valid.keySet()),
						valid, keep, config, connector));
		return switch (sentSteps) {
			case StepsResult.Ended ended -> new Round(ended.outcome(), ended.keptValueRefused());
			case StepsResult.Done done ->
				sendOperation(done, config, connector, keepable.isEmpty() ? KeptValues.none() : kept);
		};
	}

	/**
	 * The outcome of the run after a repeat: the requests of the first attempt, then the outcome of the repeat. A repeat
	 * that sent requests adds them to the list. A repeat without an address or with a new address ends the run with that
	 * outcome, as the first attempt does.
	 */
	private static RunOutcome joined(RunOutcome.Sent first, RunOutcome repeat) {
		return switch (repeat) {
			case RunOutcome.Sent repeated -> {
				List<SentRequest> requests = new ArrayList<>(first.requests());
				requests.addAll(repeated.requests());
				yield new RunOutcome.Sent(requests);
			}
			case RunOutcome.NoAddress noAddress -> noAddress;
			case RunOutcome.NewAddress newAddress -> newAddress;
		};
	}

	/**
	 * Sends the authentication steps of the plan in their order, with the valid kept values as the values of their
	 * items, and gives the value of each step item with a lifetime to the kept values after the response of its step.
	 * The list of the sent requests also has each step that a kept value made unnecessary, at its place in the order of
	 * the plan without kept values: the steps before the failed step, and all of them when no step failed.
	 *
	 * @param all  the plan without kept values
	 * @param plan the plan that this send follows, without the steps that the valid kept values make unnecessary
	 */
	private StepsResult sendSteps(RunPlan all, RunPlan plan, Map<String, String> kept, KeptValues.Keep keep,
			List<ConfigItem> config, ConnectorParts connector) {
		Map<String, String> stepValues = new HashMap<>(kept);
		List<SentRequest> sent = new ArrayList<>();
		for (RunPlan.Planned planned : plan.steps()) {
			switch (attempt(planned, config, connector, stepValues)) {
				case Attempt.Refused refused -> {
					keep.drop();
					return new StepsResult.Ended(refused.outcome(), false);
				}
				case Attempt.Made made -> {
					RequestOutcome outcome = takeValues(planned, made.outcome(), stepValues, keep);
					sent.add(sentOf(planned, new Attempt.Made(outcome, made.durationMs()), config, connector));
					if (outcome.reason() != null) {
						return new StepsResult.Ended(new RunOutcome.Sent(withKeptSteps(sent, all, plan, false)),
								refusesAKeptValue(outcome, planned));
					}
				}
			}
		}
		return new StepsResult.Done(withKeptSteps(sent, all, plan, true), stepValues, plan.operation());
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
		List<SentRequest> listed = new ArrayList<>(sent);
		for (RunPlan.Planned keptStep : keptSteps) {
			SentRequest entry = new SentRequest(keptStep.stepId(), keptStep.stepId(), keptStep.operation().name(), true,
					null, null, null, RequestFacts.NONE);
			int at = indexOfFirstAfter(listed, positions, positions.get(keptStep.stepId()));
			if (at >= 0) {
				listed.add(at, entry);
			}
			else if (complete) {
				listed.add(entry);
			}
		}
		return listed;
	}

	/** @return the index of the first step in the list whose place in the plan is after the position; -1 for none */
	private static int indexOfFirstAfter(List<SentRequest> listed, Map<String, Integer> positions, int position) {
		for (int i = 0; i < listed.size(); i++) {
			String stepId = listed.get(i).stepId();
			if (stepId != null && positions.get(stepId) > position) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * Puts the value of each step item of the step into the step values, and gives it to the kept values when the item
	 * has a lifetime that the invoker or the response gives. The call is at the full response of the step, because the
	 * lifetime starts then. A failed step has no values.
	 *
	 * @return the outcome of the step; no value when the step values are above the limit of the characters, and then the
	 *         kept values got none of the step
	 */
	private static RequestOutcome takeValues(RunPlan.Planned planned, RequestOutcome outcome,
			Map<String, String> stepValues, KeptValues.Keep keep) {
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
		if (stepValues.values().stream().mapToLong(String::length).sum() > ResponsePath.MAX_VALUE_CHARACTERS) {
			return new RequestOutcome(RequestOutcome.Reason.NO_VALUE, outcome.statusCode());
		}
		values.forEach((item, value) -> {
			ItemLifetime lifetime = planned.lifetimes().get(item);
			if (lifetime != null) {
				lifetime.secondsIn(outcome).ifPresent(seconds -> keep.value(item, value, seconds));
			}
		});
		return outcome;
	}

	/**
	 * Sends the request of the operation with the values of the steps, after the steps. When that request has no address
	 * or a new address, or fails with an exception, the run has no outcome for it, and the kept values end the values
	 * that the steps kept. A request that got the status code 401 with a kept value is the cause of a repeat.
	 *
	 * @param kept the kept values that ran the steps
	 */
	private Round sendOperation(StepsResult.Done steps, List<ConfigItem> config, ConnectorParts connector,
			KeptValues kept) {
		RunPlan.Planned operation = steps.operation();
		Attempt attempt;
		try {
			attempt = attempt(operation, config, connector, steps.stepValues());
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
		return switch (attempt) {
			case Attempt.Refused refused -> {
				kept.end();
				yield new Round(refused.outcome(), false);
			}
			case Attempt.Made made -> {
				List<SentRequest> sent = new ArrayList<>(steps.sent());
				sent.add(sentOf(operation, made, config, connector));
				yield new Round(new RunOutcome.Sent(sent), refusesAKeptValue(made.outcome(), operation));
			}
		};
	}

	/**
	 * @return {@code true} when the request got the status code 401 and used a kept value: the external system refuses
	 *         the kept value, so the steps must run again. Another status code, and a request without a kept item, give
	 *         {@code false}.
	 */
	private static boolean refusesAKeptValue(RequestOutcome outcome, RunPlan.Planned request) {
		return outcome.reason() == RequestOutcome.Reason.STATUS_CODE && outcome.statusCode() != null
				&& outcome.statusCode() == UNAUTHORIZED && !request.keptItems().isEmpty();
	}

	/** Builds the request with the step values and sends it; no request goes out for no address or a new address. */
	private Attempt attempt(RunPlan.Planned planned, List<ConfigItem> config, ConnectorParts connector,
			Map<String, String> stepValues) {
		Operation current = planned.operation();
		return switch (builder.prepare(current.request(), config, connector.publicValues(),
				connector.acceptedAddresses(), connector.protectedValues(), new StepItemValues(stepValues))) {
			case RequestPreparation.NoAddress _ -> new Attempt.Refused(new RunOutcome.NoAddress());
			case RequestPreparation.NewAddress newAddress ->
				new Attempt.Refused(new RunOutcome.NewAddress(newAddress.address()));
			case RequestPreparation.Prepared prepared -> send(prepared.request(), planned, connector);
		};
	}

	/** The request that went out, as the outcome lists it, with its operation, its duration and its facts. */
	private static SentRequest sentOf(RunPlan.Planned planned, Attempt.Made made, List<ConfigItem> config,
			ConnectorParts connector) {
		Operation operation = planned.operation();
		RequestOutcome outcome = made.outcome();
		return new SentRequest(planned.stepId(), operation.id(), operation.name(), false, outcome.reason(),
				outcome.statusCode(), made.durationMs(), RequestFactsReader.of(planned, outcome, config, connector));
	}

	/**
	 * The result of the comparison of the address of each request of the run with the accepted addresses, from the
	 * public values alone, in the order of the run.
	 *
	 * @return no address or the new address of the first request that does not have an accepted address; empty when
	 *         each request has one
	 */
	private static Optional<RunOutcome> refusedBeforeTheFirstSend(RunPlan plan, List<ConfigItem> config,
			ConnectorParts connector) {
		for (RunPlan.Planned planned : plan.requests()) {
			Optional<RequestAddress> address = RequestAddress.of(planned.operation().request().url(), config,
					connector.publicValues());
			if (address.isEmpty()) {
				return Optional.of(new RunOutcome.NoAddress());
			}
			if (!connector.acceptedAddresses().contains(address.get().text())) {
				return Optional.of(new RunOutcome.NewAddress(address.get()));
			}
		}
		return Optional.empty();
	}

	/**
	 * Sends the request through the proxy of the connector when it has one; the proxy is new for each request. The
	 * paths of the step items of the request are value paths, and the paths of their lifetimes are optional. The
	 * duration is the time of the send call, from the call to the outcome, so it also holds the evaluation of the error
	 * conditions that follows the full response; the proxy of the connector is not part of it.
	 */
	private Attempt.Made send(PreparedRequest request, RunPlan.Planned planned, ConnectorParts connector) {
		Operation operation = planned.operation();
		Optional<RequestProxy> proxy = connector.proxy().get();
		long start = System.nanoTime();
		RequestOutcome outcome = proxy.isPresent()
				? client.send(request, connector.limits(), operation.responses(), proxy.get(), planned.valuePaths(),
						planned.lifetimePaths())
				: client.send(request, connector.limits(), operation.responses(), planned.valuePaths(),
						planned.lifetimePaths());
		long elapsed = System.nanoTime() - start;
		return new Attempt.Made(outcome, gotAFullResponse(outcome) ? TimeUnit.NANOSECONDS.toMillis(elapsed) : null);
	}

	/**
	 * @return {@code true} when the full response came: the response of a status code outside {@code 2XX} counts when
	 *         its status line came, and the response of a {@code 2XX} status code counts when its body came in the time
	 *         limit and within the size limit. A failed connection, TLS or proxy, a time limit and a body above the
	 *         size limit give {@code false}.
	 */
	private static boolean gotAFullResponse(RequestOutcome outcome) {
		RequestOutcome.Reason reason = outcome.reason();
		return reason == null || switch (reason) {
			case STATUS_CODE, ERROR_CONDITION, NO_VALUE -> true;
			case PROXY, NO_CONNECTION, TLS, TIMEOUT, TOO_LARGE -> false;
		};
	}

	/** What the build and the send of 1 request gave. */
	private sealed interface Attempt {

		/**
		 * The request went out.
		 *
		 * @param outcome    what the request client gave back
		 * @param durationMs the time of the send in milliseconds; {@code null} when no full response came
		 */
		record Made(RequestOutcome outcome, Long durationMs) implements Attempt {

		}

		/** The request did not go out: no address or a new address, as the outcome says. */
		record Refused(RunOutcome outcome) implements Attempt {

		}

	}

	/**
	 * What 1 attempt of the run gave.
	 *
	 * @param outcome          the outcome of the attempt
	 * @param keptValueRefused {@code true} when a request that used a kept value got the status code 401, so that the run
	 *                         repeats the attempt 1 time; the outcome is then {@link RunOutcome.Sent}
	 */
	private record Round(RunOutcome outcome, boolean keptValueRefused) {

	}

	/** What the send of the authentication steps gave. */
	private sealed interface StepsResult {

		/**
		 * Each step went out and none failed.
		 *
		 * @param sent       the sent steps in their order
		 * @param stepValues the value of each step item, kept or new, by item name; a value can be a credential
		 * @param operation  the request of the operation in the plan that sent the steps, with the kept items that it names
		 */
		record Done(List<SentRequest> sent, Map<String, String> stepValues, RunPlan.Planned operation)
				implements StepsResult {

			/** Only the number of requests and of values: a value can be a credential, and a log line shows a record. */
			@Override
			public String toString() {
				return "Done[sent=" + sent.size() + ", stepValues=" + stepValues.size() + "]";
			}

		}

		/**
		 * A step failed, or a request has no address or a new address: the attempt ends with this outcome.
		 *
		 * @param outcome          the outcome of the attempt
		 * @param keptValueRefused {@code true} when the step that failed got the status code 401 and used a kept value
		 */
		record Ended(RunOutcome outcome, boolean keptValueRefused) implements StepsResult {

		}

	}

}
