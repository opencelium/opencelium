package io.opencelium.execution.authentication;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.request.SharedConnector;
import io.opencelium.execution.request.StepItemValues;
import io.opencelium.execution.request.TooManyRequests;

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

	/** An OpenCelium user waits for the result of a connector test, so its requests take no turn. */
	private static final RequestTurn WITHOUT_A_LIMIT = new RequestTurn() {

		@Override
		public Taken take() {
			return Taken.AT_ONCE;
		}

		@Override
		public void requestEnded(@Nullable TooManyRequests refusal) {
		}

		@Override
		public void giveBack() {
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
				new PageStepValues(), new RunStop(), WITHOUT_A_LIMIT, true)) {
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
	 * Each request takes its turn from {@code turn}. The node waits for a turn outside the wait for a kept value, so
	 * that no other node waits behind it.
	 */
	public <R> RunEnd<R> run(LastRequest<R> last, ConnectorParts connector, KeptValues kept, PageStepValues shared,
			RunStop stop, RequestTurn turn) {
		InvokerRequests requests = new InvokerRequests(builder, client, connector);
		return rounds(last, requests, connector, kept, shared, stop, turn, false).getLast().end();
	}

	private static RunOutcome outcomeOf(Refusal reason, List<SentRequest> requests) {
		return switch (reason) {
			case RunOutcome.NoAddress noAddress -> noAddress;
			case RunOutcome.NewAddress newAddress -> newAddress;
			case Refusal.IncorrectValue _ -> new RunOutcome.Sent(requests);
		};
	}

	private static <R> List<Round<R>> rounds(LastRequest<R> last, InvokerRequests requests, ConnectorParts connector,
			KeptValues kept, PageStepValues shared, RunStop stop, RequestTurn turn, boolean connectorTest) {
		Set<String> itemNames = last.itemNames();
		Function<Set<String>, RunPlan> planWith = valid -> RunPlan.of(itemNames, connector.shared(), valid);
		RunPlan all = planWith.apply(Set.of());
		Optional<RunEnd.Refused<R>> refused = refusedBeforeTheFirstSend(all, last, connector.shared());
		if (refused.isPresent()) {
			return List.of(new Round<>(List.of(), refused.get(), false));
		}
		Supplier<RoundSteps> steps = () -> new RoundSteps(all, planWith, requests, shared, stop, turn, connectorTest);
		Round<R> first = runOnce(steps.get(), last, kept, false);
		if (!first.keptValueRefused()) {
			return List.of(first);
		}
		kept.end();
		shared.end();
		if (!shared.takeTheRepeatAfterUnauthorized()) {
			return List.of(first);
		}
		last.beforeTheRepeatAfterUnauthorized();
		return List.of(first, runOnce(steps.get(), last, kept, true));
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

	private static <R> Round<R> runOnce(RoundSteps steps, LastRequest<R> last, KeptValues kept, boolean repeat) {
		Set<String> keepable = steps.all.lifetimeItems();
		KeptValues used = keepable.isEmpty() ? KeptValues.none() : kept;
		StepsResult sentSteps;
		do {
			// Before the kept values, because no other node may wait behind the wait for the turn.
			if (steps.takeATurn() == RequestTurn.Taken.RUN_ENDS) {
				sentSteps = new StepsResult.Stopped(steps.sent);
			}
			else {
				sentSteps = keepable.isEmpty() ? steps.send(Map.of(), KEEPS_NOTHING) : kept.use(keepable, steps::send);
			}
		}
		while (sentSteps instanceof StepsResult.Next);
		boolean afterAnotherOne = repeat || sentSteps.sent().stream().anyMatch(AuthenticationRun::wentOut);
		return switch (sentSteps) {
			case StepsResult.Failed failed -> new Round<>(failed.sent(),
					new RunEnd.FailedStep<>(failed.sent().getLast(), failed.refused()), failed.keptValueRefused());
			case StepsResult.Refused refused -> {
				// A kept value can be the incorrect one, and it would stop each request until its lifetime ends. The
				// values of an earlier step are already kept when the node left the kept values after it.
				if (refused.reason() instanceof Refusal.IncorrectValue || steps.leftTheKeptValues) {
					used.end();
				}
				yield new Round<>(refused.sent(),
						new RunEnd.Refused<>(refused.stepId(), refused.reason(), afterAnotherOne), false);
			}
			case StepsResult.Stopped stopped -> new Round<>(stopped.sent(), new RunEnd.Stopped<>(), false);
			case StepsResult.Done done -> {
				if (!steps.takesTheTurnOfTheLastRequest()) {
					yield new Round<>(done.sent(), new RunEnd.Stopped<>(), false);
				}
				// Outside the call to the kept values, where another send can wait: this response can take long.
				LastRequest.Result<R> result = sendLast(last, done.stepValues(), used, steps.turn);
				boolean keptValueRefused = result.answer() == LastRequest.Answer.UNAUTHORIZED
						&& steps.namesAKeptValue(null, done.stepValues());
				if (result.answer() != LastRequest.Answer.NOT_SENT) {
					steps.endTheRequest(keptValueRefused, result.refusal());
				}
				yield new Round<>(done.sent(), new RunEnd.Last<>(result.value(), afterAnotherOne), keptValueRefused);
			}
			case StepsResult.Next _ -> throw new IllegalStateException("A step remains after the loop.");
		};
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

	/**
	 * When the request does not go out or its send fails with an exception, nothing shows that the values of the steps
	 * are correct, so they must not stay.
	 */
	private static <R> LastRequest.Result<R> sendLast(LastRequest<R> last, Map<String, String> stepValues,
			KeptValues kept, RequestTurn turn) {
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
			turn.giveBack();
			kept.end();
		}
		return result;
	}

	private record Round<R>(List<SentRequest> steps, RunEnd<R> end, boolean keptValueRefused) {

	}

	/**
	 * The authentication steps of 1 round. A node sends at most 1 step in each call of the kept values, because the
	 * next one needs a turn, and no other node may wait behind that wait. A connector test sends all its steps in 1
	 * call.
	 */
	private static final class RoundSteps {

		private final RunPlan all;

		private final Function<Set<String>, RunPlan> planWith;

		private final InvokerRequests requests;

		private final PageStepValues shared;

		private final RunStop stop;

		private final RequestTurn turn;

		private final boolean connectorTest;

		private final List<SentRequest> sent = new ArrayList<>();

		/** The values of the steps of this round, which stay also after the end of a lifetime. */
		private final Map<String, String> obtained = new HashMap<>();

		/** The values of {@link #obtained} that this round got after its last wait for a turn. */
		private final Map<String, String> fresh = new HashMap<>();

		private boolean leftTheKeptValues;

		RoundSteps(RunPlan all, Function<Set<String>, RunPlan> planWith, InvokerRequests requests,
				PageStepValues shared, RunStop stop, RequestTurn turn, boolean connectorTest) {
			this.all = all;
			this.planWith = planWith;
			this.requests = requests;
			this.shared = shared;
			this.stop = stop;
			this.turn = turn;
			this.connectorTest = connectorTest;
		}

		/** A value from before a wait for a turn counts as a kept one, so that a {@code 401} for it gets the repeat. */
		RequestTurn.Taken takeATurn() {
			RequestTurn.Taken taken = turn.take();
			if (taken == RequestTurn.Taken.AFTER_A_WAIT) {
				fresh.clear();
			}
			return taken;
		}

		/** {@code false} when the run ends. The first call gets the turn, and the request counts from a later one. */
		boolean takesTheTurnOfTheLastRequest() {
			if (stop.isSet() || takeATurn() == RequestTurn.Taken.RUN_ENDS) {
				return false;
			}
			RequestTurn.Taken taken;
			// The node holds no kept values here, so it can wait for the end of a refusal at once.
			do {
				taken = takeATurn();
			}
			while (taken == RequestTurn.Taken.NOT_NOW || taken == RequestTurn.Taken.AFTER_A_WAIT);
			return taken != RequestTurn.Taken.RUN_ENDS;
		}

		/** A {@code 401} that gets the automatic repeat is no refusal, so the turn does not get it. */
		void endTheRequest(boolean keptValueRefused, @Nullable TooManyRequests refusal) {
			turn.requestEnded(keptValueRefused && shared.hasTheRepeatAfterUnauthorized() ? null : refusal);
		}

		StepsResult send(Map<String, String> valid, KeptValues.Keep keep) {
			Map<String, String> values = new HashMap<>(obtained);
			// The kept values last, because another execution can have a newer one.
			values.putAll(shared.with(valid));
			RunPlan plan = planWith.apply(values.keySet());
			for (RunPlan.Planned planned : plan.steps()) {
				// Directly before the request, which counts from this call.
				RequestTurn.Taken taken = stop.isSet() ? RequestTurn.Taken.RUN_ENDS : turn.take();
				if (taken == RequestTurn.Taken.RUN_ENDS) {
					return new StepsResult.Stopped(listed(plan, false));
				}
				// The next call for a turn waits, and no other node may wait behind it.
				if (taken == RequestTurn.Taken.NOT_NOW) {
					return new StepsResult.Next(sent);
				}
				switch (requests.attempt(planned.step(), planned.valuePaths(), planned.lifetimePaths(),
						new StepItemValues(values))) {
					case Attempt.Refused refused -> {
						turn.giveBack();
						keep.drop();
						if (refused.reason() instanceof Refusal.IncorrectValue) {
							sent.add(requests.incorrectOf(planned.stepId(), planned.step()));
						}
						return new StepsResult.Refused(listed(plan, false), planned.stepId(), refused.reason());
					}
					case Attempt.Made made -> {
						RequestOutcome outcome = takeValues(planned, made.outcome(), values, keep);
						boolean keptValueRefused = LastRequest.Answer.of(outcome.reason(),
								outcome.statusCode()) == LastRequest.Answer.UNAUTHORIZED
								&& namesAKeptValue(planned.stepId(), values);
						TooManyRequests refusal = made.outcome().refusal();
						endTheRequest(keptValueRefused, refusal);
						sent.add(requests.sentOf(planned.stepId(), planned.step(), planned.valuePaths(),
								new Attempt.Made(outcome, made.durationMs())));
						if (outcome.reason() != null) {
							return new StepsResult.Failed(listed(plan, false), keptValueRefused, refusal != null);
						}
					}
				}
				if (!connectorTest && planned != plan.steps().getLast()) {
					leftTheKeptValues = true;
					return new StepsResult.Next(sent);
				}
			}
			return new StepsResult.Done(listed(plan, true), values);
		}

		/** A value counts as a kept one, unless this round got it from its step after its last wait for a turn. */
		boolean namesAKeptValue(String stepId, Map<String, String> values) {
			Set<String> kept = new HashSet<>(values.keySet());
			fresh.forEach((item, value) -> {
				if (value.equals(values.get(item))) {
					kept.remove(item);
				}
			});
			return planWith.apply(kept)
				.requests()
				.stream()
				.anyMatch(request -> Objects.equals(request.stepId(), stepId) && request.namesKeptItem());
		}

		/** Only the list of a connector test names the kept steps. */
		private List<SentRequest> listed(RunPlan plan, boolean complete) {
			return connectorTest ? withKeptSteps(sent, all, plan, complete) : sent;
		}

		private RequestOutcome takeValues(RunPlan.Planned planned, RequestOutcome outcome,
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
			if (stepValues.values().stream().mapToLong(String::length).sum() > requests.maxStepValueCharacters()) {
				return new RequestOutcome(RequestOutcome.Reason.NO_VALUE, outcome.statusCode());
			}
			obtained.putAll(values);
			fresh.putAll(values);
			// Directly after the response of the step, because the lifetime of a value starts then.
			values.forEach((item, value) -> {
				ItemLifetime lifetime = planned.lifetimes().get(item);
				OptionalInt found = lifetime == null ? OptionalInt.empty() : lifetime.secondsIn(outcome);
				found.ifPresentOrElse(seconds -> keep.value(item, value, seconds), () -> shared.add(item, value));
			});
			return outcome;
		}

	}

	private sealed interface StepsResult {

		List<SentRequest> sent();

		record Done(List<SentRequest> sent, Map<String, String> stepValues) implements StepsResult {

			/** Without the step values, which can be credentials: a log line can show the text of a record. */
			@Override
			public String toString() {
				return "Done[sent=" + sent.size() + ", stepValues=" + stepValues.size() + "]";
			}

		}

		record Failed(List<SentRequest> sent, boolean keptValueRefused, boolean refused) implements StepsResult {

		}

		record Refused(List<SentRequest> sent, String stepId, Refusal reason) implements StepsResult {

		}

		record Stopped(List<SentRequest> sent) implements StepsResult {

		}

		/** The node must leave the kept values, because its next request needs a turn or a wait for it. */
		record Next(List<SentRequest> sent) implements StepsResult {

		}

	}

}
