package io.opencelium.execution.engine.intake;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.IfBranch;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.NodeEndState;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.common.transport.RunReports;
import io.opencelium.common.workflow.OnError;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.SavedText;
import io.opencelium.execution.engine.flow.ErrorsOfANode;
import io.opencelium.execution.engine.flow.FinishedWork;
import io.opencelium.execution.engine.flow.LoopStart;
import io.opencelium.execution.engine.flow.NodeInRounds;
import io.opencelium.execution.engine.shared.NodePath;
import io.opencelium.execution.node.FailedPart;
import io.opencelium.execution.node.NodeProgress;
import io.opencelium.execution.node.NodeSplit;
import io.opencelium.execution.path.Pauses;
import io.opencelium.execution.secrets.SavedValueCipher;
import io.opencelium.execution.state.Round;
import io.opencelium.execution.state.SavedEnd;
import io.opencelium.execution.state.SavedProgress;
import io.opencelium.execution.state.SavedState;
import io.opencelium.execution.state.SavedStep;
import io.opencelium.execution.state.SavedTries;
import io.opencelium.execution.state.SavedValue;

/// The steps of 1 run that an earlier process saved: their errors, their states for core and the progress of the open
/// nodes.
final class SavedSteps {

	private final String run;

	private final SavedState state;

	private final SavedValueCipher cipher;

	private final InstantSource clock;

	private final Map<NodeInRounds, SavedStep> steps = new HashMap<>();

	private final List<ReportedError> failures = new ArrayList<>();

	private final List<ReportedError> acceptedErrors = new ArrayList<>();

	SavedSteps(String run, SavedState state, SavedValueCipher cipher, InstantSource clock) {
		this.run = run;
		this.state = state;
		this.cipher = cipher;
		this.clock = clock;
		for (SavedStep step : state.steps()) {
			steps.put(new NodeInRounds(step.alias(), numbersOf(step.rounds())), step);
			SavedEnd end = step.end();
			if (end != null && end.report().state() == NodeEndState.FAILED) {
				(end.accepted() ? acceptedErrors : failures).addAll(errorsOf(step));
			}
		}
	}

	/// Fails when a value of the run does not decrypt: the engine could then not continue the run.
	static void decryptEach(SavedState state, SavedValueCipher cipher) {
		for (SavedStep step : state.steps()) {
			SavedProgress progress = step.progress();
			SavedEnd end = step.end();
			Stream
				.concat(Stream.of(progress.calculated(), progress.errors(), progress.tries().error(),
						end == null ? null : end.errors()), step.values().stream().map(SavedValue::value))
				.filter(Objects::nonNull)
				.forEach(value -> cipher.decrypt(step.number(), value));
		}
	}

	/// The errors of the failed nodes that stop the run.
	List<ReportedError> failures() {
		return failures;
	}

	List<ReportedError> acceptedErrors() {
		return acceptedErrors;
	}

	/// For a run that core ends: each saved state. An open node gets no end.
	void giveTheStates(List<OrderEntry> order, RunReports reports) {
		new Walk(reports, OpenNodes.LEFT_TO_CORE, Map.of(), Map.of(), null, null, null).walk(order, CurrentRounds.NONE);
	}

	/// For a run that continues: its states, and its values into `data`. A run with a failure, also of a lost request,
	/// sends nothing more, so its open nodes end here. `steps` saves each end that the file does not have.
	FinishedWork restore(List<OrderEntry> order, Map<String, WorkflowNode> nodes, RunReports reports,
			ExecutionData data, RunConditions conditions, RunSteps steps) {
		boolean fails = !failures.isEmpty()
				|| state.steps().stream().anyMatch(step -> isLost(step) && failsTheRun(step, nodes.get(step.alias())));
		List<ReportedError> stopping = new ArrayList<>(failures);
		List<ReportedError> accepted = new ArrayList<>(acceptedErrors);
		Map<NodeInRounds, ErrorsOfANode> failedNow = new HashMap<>();
		for (SavedStep step : state.steps()) {
			if (isFinished(step) || !endsAsFailed(step, nodes, fails)) {
				continue;
			}
			ErrorsOfANode errors = new ErrorsOfANode(errorsAtRestoreOf(step),
					nodes.get(step.alias()).onError() == OnError.CONTINUE);
			failedNow.put(new NodeInRounds(step.alias(), numbersOf(step.rounds())), errors);
			(errors.accepted() ? accepted : stopping).addAll(errors.errors());
		}
		Walk walk = new Walk(reports, fails ? OpenNodes.ENDED : OpenNodes.EXECUTED_AGAIN, nodes, failedNow,
				fails ? null : data, fails ? null : conditions, steps);
		walk.walk(order, CurrentRounds.NONE);
		return new FinishedWork(walk.finished, walk.branches, stopping, accepted, walk.loops);
	}

	/// `NONE` for a node that the earlier process did not start, and for one that it ended.
	NodeProgress progressOf(NodeInRounds node) {
		SavedStep step = steps.get(node);
		return step == null || isFinished(step) ? NodeProgress.NONE : progressOf(step);
	}

	/// `null` also for a node that the earlier process did not start, and for one that it ended.
	@Nullable String calculatedValuesOf(NodeInRounds node) {
		SavedStep step = steps.get(node);
		byte[] calculated = step == null || isFinished(step) ? null : step.progress().calculated();
		return calculated == null ? null : textOf(step.number(), calculated);
	}

	/// Each open node keeps its number, so that its next save changes its row.
	Map<NodeInRounds, Long> openSteps() {
		Map<NodeInRounds, Long> open = new HashMap<>();
		steps.forEach((node, step) -> {
			if (!isFinished(step)) {
				open.put(node, step.number());
			}
		});
		return open;
	}

	long lastNumber() {
		return state.steps().stream().mapToLong(SavedStep::number).max().orElse(0);
	}

	/// A node that a stop ended did not do its work.
	private static boolean isFinished(SavedStep step) {
		return step.end() != null && step.end().report().state() != NodeEndState.STOPPED;
	}

	private static boolean isLost(SavedStep step) {
		return step.openRequest() && !isFinished(step);
	}

	/// A lost request that has no try left and that no `onError` continues.
	private boolean failsTheRun(SavedStep step, WorkflowNode node) {
		NodeSplit split = node.split();
		return !progressOf(step).canTryAgain(node.retry()) && node.onError() == OnError.STOP
				&& (split == null || split.onError() == OnError.STOP);
	}

	/// Whether the restore gives an open node its end. Each other node executes again or stays open.
	private boolean endsAsFailed(SavedStep step, Map<String, WorkflowNode> nodes, boolean fails) {
		if (fails) {
			// A node keeps its failed requests after a stop, also the one of a try before a wait.
			return isLost(step) || step.progress().failed() > 0 || step.progress().tries().error() != null;
		}
		if (!isLost(step)) {
			return false;
		}
		WorkflowNode node = nodes.get(step.alias());
		// The flow executes a node with `split` again when a later request or a later node needs it.
		return !node.isDivided() && !progressOf(step).canTryAgain(node.retry());
	}

	private List<ReportedError> errorsAtRestoreOf(SavedStep step) {
		NodeProgress progress = progressOf(step);
		List<ReportedError> errors = new ArrayList<>();
		progress.requests()
			.errors()
			.forEach(part -> errors.add(RequestNodes.errorOf(step.alias(), part).inRounds(numbersOf(step.rounds()))));
		FailedPart open = progress.openFailure(step.alias(), NodePath.of(step.alias()));
		if (open != null) {
			errors.add(errorOfTheOpenRequest(step, progress, open));
		}
		return errors;
	}

	/// Not `RequestNodes.errorOf`, because only a node with a divided list names the request.
	private static ReportedError errorOfTheOpenRequest(SavedStep step, NodeProgress progress, FailedPart failure) {
		Integer request = step.progress().requests() == null ? null
				: progress.requests().done() + progress.requests().failed();
		return new ReportedError(step.alias(), failure.path(), failure.code().text(), null, null, null, null,
				failure.step(), failure.statusCode(), null, failure.message(), numbersOf(step.rounds()), request, null);
	}

	private NodeProgress progressOf(SavedStep step) {
		SavedProgress saved = step.progress();
		SavedTries tries = saved.tries();
		byte[] errors = saved.errors();
		byte[] last = tries.error();
		return new NodeProgress(step.openRequest(),
				new NodeProgress.Tries(tries.failed(), tries.repeats(), remainingWaitOf(tries),
						last == null ? null : partsOf(step.number(), last).getFirst(), tries.statusCode()),
				new NodeProgress.Requests(saved.done(), saved.failed(),
						errors == null ? List.of() : partsOf(step.number(), errors), saved.loginFailed()));
	}

	private List<FailedPart> partsOf(long step, byte[] encrypted) {
		return SavedErrors.partsOf(cipher.decrypt(step, encrypted));
	}

	private @Nullable Duration remainingWaitOf(SavedTries tries) {
		Instant end = tries.waitEnd();
		Duration full = tries.waitLength();
		if (end == null || full == null) {
			return null;
		}
		Duration left = Duration.between(clock.instant(), end);
		if (left.isNegative()) {
			return Duration.ZERO;
		}
		// Not more than the full length, because the clock of the host can go back.
		return left.compareTo(full) > 0 ? full : left;
	}

	private static List<Integer> numbersOf(List<Round> rounds) {
		return rounds.stream().map(Round::number).toList();
	}

	private List<ReportedError> errorsOf(SavedStep step) {
		byte[] errors = step.end().errors();
		return errors == null ? List.of() : SavedErrors.errorsOf(cipher.decrypt(step.number(), errors));
	}

	private String textOf(long step, byte[] encrypted) {
		return new String(cipher.decrypt(step, encrypted), StandardCharsets.UTF_8);
	}

	/// A stream, so that only 1 text is in the memory before the run keeps its value.
	private Stream<SavedText> textsOf(SavedStep step) {
		return step.values()
			.stream()
			.map(value -> new SavedText(value.rounds().size(), textOf(step.number(), value.value())));
	}

	/// What the walk does with a node that started and did not end.
	private enum OpenNodes {

		LEFT_TO_CORE, ENDED, EXECUTED_AGAIN

	}

	/// Goes through the order as the flow does, but only through the nodes with a saved step.
	private final class Walk {

		private final RunReports reports;

		private final OpenNodes openNodes;

		/// Only for a run that continues, for the LOOPs that it executes again.
		private final Map<String, WorkflowNode> nodes;

		/// The open nodes that get their end here, as failed, with their errors.
		private final Map<NodeInRounds, ErrorsOfANode> failedNow;

		/// `null` when the run sends nothing more, so it needs no value.
		private final @Nullable ExecutionData data;

		private final @Nullable RunConditions conditions;

		/// `null` for a run that core ends, which saves nothing.
		private final @Nullable RunSteps runSteps;

		private final Set<NodeInRounds> finished = new HashSet<>();

		private final Map<NodeInRounds, IfBranch> branches = new HashMap<>();

		private final Map<NodeInRounds, FinishedWork.OpenLoop> loops = new HashMap<>();

		private final Pauses pauses = new Pauses();

		Walk(RunReports reports, OpenNodes openNodes, Map<String, WorkflowNode> nodes,
				Map<NodeInRounds, ErrorsOfANode> failedNow, @Nullable ExecutionData data,
				@Nullable RunConditions conditions, @Nullable RunSteps runSteps) {
			this.reports = reports;
			this.openNodes = openNodes;
			this.nodes = nodes;
			this.failedNow = failedNow;
			this.data = data;
			this.conditions = conditions;
			this.runSteps = runSteps;
		}

		void walk(List<OrderEntry> entries, CurrentRounds rounds) {
			for (OrderEntry entry : entries) {
				NodeInRounds node = new NodeInRounds(entry.alias(), rounds.numbers());
				SavedStep step = steps.get(node);
				// A node without a step did not start, and no node in its block did.
				if (step != null) {
					give(entry, node, step, rounds);
				}
				pauses.letOtherRunsWork();
			}
		}

		private void give(OrderEntry entry, NodeInRounds node, SavedStep step, CurrentRounds rounds) {
			if (!isFinished(step) && !failedNow.containsKey(node) && openNodes == OpenNodes.EXECUTED_AGAIN
					&& step.loopRounds() == null) {
				// The flow executes it again. Only a divided list has values of this node already.
				if (data != null && step.progress().requests() != null) {
					data.requestsContinued(node.alias(), node.rounds(), textsOf(step));
				}
				return;
			}
			if (isFinished(step) || failedNow.containsKey(node)) {
				finished.add(node);
			}
			reports.nodeStarted(run, entry.alias(), rounds, step.startedAt());
			switch (entry) {
				case OrderEntry.Step _, OrderEntry.Script _ -> {
					restoreValues(step, node);
					end(step, node, rounds);
				}
				case OrderEntry.If decision -> giveIf(decision, node, step, rounds);
				case OrderEntry.Parallel parallel -> {
					end(step, node, rounds);
					parallel.branches().forEach(branch -> walk(branch, rounds));
				}
				case OrderEntry.Loop loop -> giveLoop(loop, node, step, rounds);
			}
		}

		private void giveIf(OrderEntry.If decision, NodeInRounds node, SavedStep step, CurrentRounds rounds) {
			end(step, node, rounds);
			IfBranch branch = step.end() == null ? null : step.end().report().branch();
			if (branch == null) {
				return;
			}
			branches.put(node, branch);
			if (conditions != null) {
				conditions.endReadsOfTheDecision(branch == IfBranch.THEN, decision, rounds.numbers());
			}
			walk(branch == IfBranch.THEN ? decision.then() : decision.otherwise(), rounds);
		}

		private void giveLoop(OrderEntry.Loop loop, NodeInRounds node, SavedStep step, CurrentRounds around) {
			Integer number = step.loopRounds();
			boolean continued = !isFinished(step) && openNodes == OpenNodes.EXECUTED_AGAIN;
			if (number != null) {
				Set<Integer> ended = giveRounds(loop, step, around, number, continued);
				if (continued) {
					LoopStart.Rounds rounds = new LoopStart.Rounds(number, nodes.get(loop.alias()).concurrency());
					loops.put(node, new FinishedWork.OpenLoop(rounds, ended));
				}
			}
			if (!continued) {
				end(step, node, around);
			}
		}

		private Set<Integer> giveRounds(OrderEntry.Loop loop, SavedStep step, CurrentRounds around, int number,
				boolean continued) {
			String alias = loop.alias();
			reports.loopHasRounds(run, alias, around, number);
			if (data != null) {
				if (continued) {
					// The 1 value of a LOOP that did not end is its list.
					textsOf(step).forEach(list -> data.loopContinued(alias, around.numbers(), list));
				}
				else {
					data.loopRestored(alias, around.numbers(), number);
				}
			}
			Set<Integer> endedRounds = new HashSet<>();
			for (int i = 0; i < number; i++) {
				CurrentRounds round = around.inRound(alias, i);
				walk(loop.body(), round);
				List<Round> ended = new ArrayList<>(step.rounds());
				ended.add(new Round(alias, i));
				if (state.endedRounds().contains(ended)) {
					endedRounds.add(i);
					if (data != null) {
						data.roundEnded(alias, round.numbers());
					}
					reports.roundEnded(run, alias, round);
				}
				pauses.letOtherRunsWork();
			}
			if (data != null && !continued) {
				data.loopEnded(alias, around.numbers());
			}
			return endedRounds;
		}

		/// Only for a node that the flow does not execute again.
		private void restoreValues(SavedStep step, NodeInRounds node) {
			if (data == null) {
				return;
			}
			if (failedNow.containsKey(node)) {
				data.nodeLost(node.alias(), node.rounds(), textsOf(step));
				return;
			}
			data.nodeRestored(node.alias(), node.rounds(), textsOf(step));
			RequestCounts requests = step.end().report().requests();
			if (requests != null) {
				data.requestsRestored(node.alias(), node.rounds(), requests.done() + requests.failed());
			}
		}

		/// After [#restoreValues], because a new end saves the values that the run keeps from the node.
		private void end(SavedStep step, NodeInRounds node, CurrentRounds rounds) {
			ErrorsOfANode failure = failedNow.get(node);
			SavedEnd end = step.end();
			if (failure == null && end != null) {
				reports.nodeEnded(end.report(), end.at());
			}
			else if (failure != null || openNodes == OpenNodes.ENDED) {
				NodeEndState endState = failure == null ? NodeEndState.STOPPED : NodeEndState.FAILED;
				runSteps.saveAndReport(endOf(step, endState, rounds), null, failure, data != null);
			}
		}

		/// The end of a node that the file has no end of, from its progress.
		private NodeEndReport endOf(SavedStep step, NodeEndState endState, CurrentRounds rounds) {
			SavedProgress progress = step.progress();
			Integer total = progress.requests();
			int openAndFailed = isLost(step) || progress.tries().error() != null ? 1 : 0;
			RequestCounts requests = total == null ? null
					: new RequestCounts(total, progress.done(), progress.failed() + openAndFailed);
			// A node with a divided list has no status code.
			Integer statusCode = total == null ? progress.tries().statusCode() : null;
			return new NodeEndReport(run, step.alias(), endState, statusCode, null, rounds, progressOf(step).repeats(),
					requests);
		}

	}

}
