package io.opencelium.execution.engine.intake;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.IfBranch;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.NodeEndState;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.common.transport.RunReports;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.authentication.RequestMessages;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.SavedText;
import io.opencelium.execution.engine.flow.FinishedWork;
import io.opencelium.execution.engine.flow.NodeInRounds;
import io.opencelium.execution.engine.flow.StopSign;
import io.opencelium.execution.engine.shared.NodePath;
import io.opencelium.execution.node.NodeErrorCode;
import io.opencelium.execution.path.Pauses;
import io.opencelium.execution.secrets.SavedValueCipher;
import io.opencelium.execution.state.Round;
import io.opencelium.execution.state.SavedEnd;
import io.opencelium.execution.state.SavedState;
import io.opencelium.execution.state.SavedStep;
import io.opencelium.execution.state.SavedValue;

/// The steps of 1 run that an earlier process saved: their errors, and their states for core.
final class SavedSteps {

	private final String run;

	private final SavedState state;

	private final SavedValueCipher cipher;

	private final Map<NodeInRounds, SavedStep> steps = new HashMap<>();

	private final List<ReportedError> failures = new ArrayList<>();

	private final List<ReportedError> acceptedErrors = new ArrayList<>();

	SavedSteps(String run, SavedState state, SavedValueCipher cipher) {
		this.run = run;
		this.state = state;
		this.cipher = cipher;
		for (SavedStep step : state.steps()) {
			steps.put(new NodeInRounds(step.alias(), numbersOf(step.rounds())), step);
			SavedEnd end = step.end();
			if (end != null && end.report().state() == NodeEndState.FAILED) {
				(end.accepted() ? acceptedErrors : failures).addAll(errorsOf(step));
			}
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
		new Walk(reports, OpenNodes.LEFT_TO_CORE, null, null, null).walk(order, CurrentRounds.NONE);
	}

	/// For a run that continues: its states, and its values into `data`. A run with a lost request, a failure or an
	/// open LOOP sends nothing more, so its open nodes end at `now`.
	FinishedWork restore(List<OrderEntry> order, RunReports reports, ExecutionData data, RunConditions conditions,
			Instant now) {
		List<ReportedError> stopping = new ArrayList<>(failures);
		state.steps().stream().filter(SavedSteps::isLost).forEach(step -> stopping.add(lost(step)));
		// This process cannot continue an open LOOP. With another reason, that one stays the only error.
		if (stopping.isEmpty() && state.steps().stream().anyMatch(SavedSteps::isOpenLoop)) {
			stopping.add(StopSign.errorOfAnEndedProcess());
		}
		Walk walk = stopping.isEmpty() ? new Walk(reports, OpenNodes.EXECUTED_AGAIN, data, conditions, now)
				: new Walk(reports, OpenNodes.ENDED, null, null, now);
		walk.walk(order, CurrentRounds.NONE);
		return new FinishedWork(walk.finished, walk.branches, stopping, acceptedErrors);
	}

	/// Each open node keeps its number, so that its next save replaces its row.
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

	private static boolean isOpenLoop(SavedStep step) {
		return step.loopRounds() != null && !isFinished(step);
	}

	private static ReportedError lost(SavedStep step) {
		String alias = step.alias();
		return new ReportedError(alias, NodePath.of(alias), NodeErrorCode.REQUEST_LOST.text(), null, null, null, null,
				null, null, null, RequestMessages.ofALostRequest(alias), numbersOf(step.rounds()));
	}

	private static List<Integer> numbersOf(List<Round> rounds) {
		return rounds.stream().map(Round::number).toList();
	}

	private List<ReportedError> errorsOf(SavedStep step) {
		byte[] errors = step.end().errors();
		return errors == null ? List.of() : SavedErrors.errorsOf(cipher.decrypt(step.number(), errors));
	}

	private SavedText textOf(long step, SavedValue value) {
		return new SavedText(value.rounds().size(),
				new String(cipher.decrypt(step, value.value()), StandardCharsets.UTF_8));
	}

	/// What the walk does with a node that started and did not end.
	private enum OpenNodes {

		LEFT_TO_CORE, ENDED, EXECUTED_AGAIN

	}

	/// Goes through the order as the flow does, but only through the nodes with a saved step.
	private final class Walk {

		private final RunReports reports;

		private final OpenNodes openNodes;

		/// `null` when the run sends nothing more, so it needs no value.
		private final @Nullable ExecutionData data;

		private final @Nullable RunConditions conditions;

		private final @Nullable Instant now;

		private final Set<NodeInRounds> finished = new HashSet<>();

		private final Map<NodeInRounds, IfBranch> branches = new HashMap<>();

		private final Pauses pauses = new Pauses();

		Walk(RunReports reports, OpenNodes openNodes, @Nullable ExecutionData data,
				@Nullable RunConditions conditions, @Nullable Instant now) {
			this.reports = reports;
			this.openNodes = openNodes;
			this.data = data;
			this.conditions = conditions;
			this.now = now;
		}

		void walk(List<OrderEntry> entries, CurrentRounds rounds) {
			for (OrderEntry entry : entries) {
				NodeInRounds node = new NodeInRounds(entry.alias(), rounds.numbers());
				SavedStep step = steps.get(node);
				// A node without a step did not start, and no node in its block did.
				if (step != null && (isFinished(step) || openNodes != OpenNodes.EXECUTED_AGAIN)) {
					give(entry, node, step, rounds);
				}
				pauses.letOtherRunsWork();
			}
		}

		private void give(OrderEntry entry, NodeInRounds node, SavedStep step, CurrentRounds rounds) {
			if (isFinished(step)) {
				finished.add(node);
			}
			reports.nodeStarted(run, entry.alias(), rounds, step.startedAt());
			switch (entry) {
				case OrderEntry.Step _, OrderEntry.Script _ -> {
					restoreValues(step, node);
					end(step, rounds);
				}
				case OrderEntry.If decision -> giveIf(decision, node, step, rounds);
				case OrderEntry.Parallel parallel -> {
					end(step, rounds);
					parallel.branches().forEach(branch -> walk(branch, rounds));
				}
				case OrderEntry.Loop loop -> giveLoop(loop, step, rounds);
			}
		}

		private void giveIf(OrderEntry.If decision, NodeInRounds node, SavedStep step, CurrentRounds rounds) {
			end(step, rounds);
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

		private void giveLoop(OrderEntry.Loop loop, SavedStep step, CurrentRounds around) {
			Integer number = step.loopRounds();
			if (number != null) {
				giveRounds(loop, step, around, number);
			}
			end(step, around);
		}

		private void giveRounds(OrderEntry.Loop loop, SavedStep step, CurrentRounds around, int number) {
			String alias = loop.alias();
			reports.loopHasRounds(run, alias, around, number);
			if (data != null) {
				data.loopRestored(alias, around.numbers(), number);
			}
			for (int i = 0; i < number; i++) {
				CurrentRounds round = around.inRound(alias, i);
				walk(loop.body(), round);
				List<Round> ended = new ArrayList<>(step.rounds());
				ended.add(new Round(alias, i));
				if (state.endedRounds().contains(ended)) {
					if (data != null) {
						data.roundEnded(alias, round.numbers());
					}
					reports.roundEnded(run, alias, round);
				}
				pauses.letOtherRunsWork();
			}
			if (data != null) {
				data.loopEnded(alias, around.numbers());
			}
		}

		/// Only for a finished step, because the walk of a run that continues gives no other one.
		private void restoreValues(SavedStep step, NodeInRounds node) {
			if (data == null) {
				return;
			}
			data.nodeRestored(node.alias(), node.rounds(),
					step.values().stream().map(value -> textOf(step.number(), value)));
			RequestCounts requests = step.end().report().requests();
			if (requests != null) {
				data.requestsRestored(node.alias(), node.rounds(), requests.done() + requests.failed());
			}
		}

		private void end(SavedStep step, CurrentRounds rounds) {
			SavedEnd end = step.end();
			if (openNodes == OpenNodes.ENDED && isLost(step)) {
				reports.nodeEnded(endOf(step, NodeEndState.FAILED, rounds), now);
			}
			else if (end != null) {
				reports.nodeEnded(end.report(), end.at());
			}
			else if (openNodes == OpenNodes.ENDED) {
				reports.nodeEnded(endOf(step, NodeEndState.STOPPED, rounds), now);
			}
		}

		private NodeEndReport endOf(SavedStep step, NodeEndState endState, CurrentRounds rounds) {
			return new NodeEndReport(run, step.alias(), endState, null, null, rounds);
		}

	}

}
