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
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.request.SharedConnector;
import io.opencelium.execution.request.StepItemValues;

@Component
public final class AuthenticationRun {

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

	public AuthenticationRun(RequestBuilder builder, RequestClient client) {
		this.builder = builder;
		this.client = client;
	}

	public RunOutcome run(Operation operation, List<Operation> steps, List<ConfigItem> config,
			ConnectorParts connector) {
		return run(operation, steps, config, connector, KeptValues.none());
	}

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

	public <R> RunEnd<R> run(LastRequest<R> last, ConnectorParts connector, KeptValues kept, PageStepValues shared,
			RunStop stop) {
		InvokerRequests requests = new InvokerRequests(builder, client, connector);
		return rounds(last, requests, connector, kept, shared, stop).getLast().end();
	}

	public <R> RunEnd<R> run(LastRequest<R> last, ConnectorParts connector, KeptValues kept, PageStepValues shared,
			RunStop stop, RequestTurn turn) {
		throw new UnsupportedOperationException();
	}

	private static RunOutcome outcomeOf(Refusal reason, List<SentRequest> requests) {
		return switch (reason) {
			case RunOutcome.NoAddress noAddress -> noAddress;
			case RunOutcome.NewAddress newAddress -> newAddress;
			case Refusal.IncorrectValue _ -> new RunOutcome.Sent(requests);
		};
	}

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
		if (!shared.takeTheRepeatAfterUnauthorized()) {
			return List.of(first);
		}
		return List.of(first, runOnce(all, planWith, last, requests, kept, shared, stop, true));
	}

	/**
	 * Each address before the first send, and from no protected value: when 1 request has no accepted address, the run
	 * reads no protected value and sends no step.
	 */
	private static <R> Optional<RunEnd.Refused<R>> refusedBeforeTheFirstSend(RunPlan plan, LastRequest<R> last,
			SharedConnector connector) {
		return StepAddresses.firstRefused(plan, connector)
			.map(step -> new RunEnd.Refused<R>(step.stepId(), step.reason(), false))
			.or(() -> StepAddresses.refusalOf(last.address(), connector.acceptedAddresses())
				.map(reason -> new RunEnd.Refused<>(null, reason, false)));
	}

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
					// A kept value can be the incorrect one, and it would stop each request until its lifetime ends.
					used.end();
				}
				yield new Round<>(refused.sent(),
						new RunEnd.Refused<>(refused.stepId(), refused.reason(), afterAnotherOne), false);
			}
			case StepsResult.Stopped stopped -> new Round<>(stopped.sent(), new RunEnd.Stopped<>(), false);
			case StepsResult.Done done when stop.isSet() -> new Round<>(done.sent(), new RunEnd.Stopped<>(), false);
			case StepsResult.Done done -> {
				// Outside the call to the kept values, where another send can wait: this response can take long.
				LastRequest.Result<R> result = sendLast(last, done.stepValues(), used);
				yield new Round<>(done.sent(), new RunEnd.Last<>(result.value(), afterAnotherOne),
						refusesAKeptValue(result.answer(), done.last()));
			}
		};
	}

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

	private static boolean wentOut(SentRequest request) {
		return !request.kept() && request.reason() != RequestOutcome.Reason.INCORRECT_VALUE;
	}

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
		// Directly after the response of the step, because the lifetime of a value starts then.
		values.forEach((item, value) -> {
			ItemLifetime lifetime = planned.lifetimes().get(item);
			OptionalInt found = lifetime == null ? OptionalInt.empty() : lifetime.secondsIn(outcome);
			found.ifPresentOrElse(seconds -> keep.value(item, value, seconds), () -> shared.add(item, value));
		});
		return outcome;
	}

	/**
	 * When the request does not go out or its send fails with an exception, nothing shows that the values of the steps
	 * are correct, so they must not stay.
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

	private static boolean refusesAKeptValue(LastRequest.Answer answer, RunPlan.Planned request) {
		return answer == LastRequest.Answer.UNAUTHORIZED && request.namesKeptItem();
	}

	private record Round<R>(List<SentRequest> steps, RunEnd<R> end, boolean keptValueRefused) {

	}

	private sealed interface StepsResult {

		List<SentRequest> sent();

		record Done(List<SentRequest> sent, Map<String, String> stepValues, RunPlan.Planned last)
				implements StepsResult {

			/** Without the step values, which can be credentials: a log line can show the text of a record. */
			@Override
			public String toString() {
				return "Done[sent=" + sent.size() + ", stepValues=" + stepValues.size() + "]";
			}

		}

		record Failed(List<SentRequest> sent, boolean keptValueRefused) implements StepsResult {

		}

		record Refused(List<SentRequest> sent, String stepId, Refusal reason) implements StepsResult {

		}

		record Stopped(List<SentRequest> sent) implements StepsResult {

		}

	}

}
