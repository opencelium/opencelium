package io.opencelium.execution.engine.intake;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.NodeEndState;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;
import io.opencelium.common.workflow.OnError;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.SavedText;
import io.opencelium.execution.engine.flow.ErrorsOfANode;
import io.opencelium.execution.engine.flow.NodeInRounds;
import io.opencelium.execution.engine.flow.StopSign;
import io.opencelium.execution.node.FailedPart;
import io.opencelium.execution.node.FilledRequest;
import io.opencelium.execution.node.NodeProgress;
import io.opencelium.execution.node.OpenRequests;
import io.opencelium.execution.path.RunJson;
import io.opencelium.execution.secrets.SavedValueCipher;
import io.opencelium.execution.state.Round;
import io.opencelium.execution.state.SavedEnd;
import io.opencelium.execution.state.SavedTries;
import io.opencelium.execution.state.SavedValue;
import io.opencelium.execution.state.WorkingFile;
import io.opencelium.execution.state.WorkingFileException;

/// Writes each step of 1 run into the working file before the report of the step goes on, so that the thread of the node
/// waits for the write. It gives each step its time, so that a later process can give the same one. A refused write stops
/// each open run, so the node then goes on to its end without the write.
final class RunSteps implements RunReports, OpenRequests {

	private final String run;

	private final RunReports reports;

	private final WorkingFile workingFile;

	private final SavedValueCipher cipher;

	private final ExecutionData data;

	private final NodeInputs inputs;

	private final Map<String, ReadyNode> requestNodes;

	private final StopSign stop;

	private final InstantSource clock;

	private final AtomicLong lastStep = new AtomicLong();

	/// By node and round: 1 node can be open in 2 rounds of a LOOP at the same time.
	private final Map<NodeInRounds, Long> openNodes = new ConcurrentHashMap<>();

	/// `null` for a run that did not start before.
	private final @Nullable SavedSteps earlier;

	/// `earlier` is `null` for a run that did not start before.
	RunSteps(String run, RunReports reports, WorkingFile workingFile, SavedValueCipher cipher, ExecutionData data,
			NodeInputs inputs, Map<String, ReadyNode> requestNodes, StopSign stop, InstantSource clock,
			@Nullable SavedSteps earlier) {
		this.run = run;
		this.reports = reports;
		this.workingFile = workingFile;
		this.cipher = cipher;
		this.data = data;
		this.inputs = inputs;
		this.requestNodes = requestNodes;
		this.stop = stop;
		this.clock = clock;
		this.earlier = earlier;
		if (earlier != null) {
			openNodes.putAll(earlier.openSteps());
			lastStep.set(earlier.lastNumber());
		}
	}

	@Override
	public void jobMessageRefused(String run) {
		reports.jobMessageRefused(run);
	}

	@Override
	public void runStarted(String run, List<String> nodes, @Nullable Instant at) {
		Instant time = timeOf(at);
		written(() -> workingFile.saveRunStart(run, time));
		reports.runStarted(run, nodes, time);
	}

	@Override
	public void nodeStarted(String run, String alias, CurrentRounds rounds, @Nullable Instant at) {
		Instant time = timeOf(at);
		if (savesSteps()) {
			long step = openNodes.computeIfAbsent(new NodeInRounds(alias, rounds.numbers()),
					_ -> lastStep.incrementAndGet());
			written(() -> workingFile.saveStart(run, step, alias,
					roundsOf(inputs.loopsAround(alias), rounds.numbers()), time));
		}
		reports.nodeStarted(run, alias, rounds, time);
	}

	@Override
	public void loopHasRounds(String run, String loop, CurrentRounds rounds, int number) {
		if (savesSteps()) {
			long step = openNodes.get(new NodeInRounds(loop, rounds.numbers()));
			written(() -> saveWithTheKey(() -> workingFile.saveLoopRounds(run, step, number,
					data.listToSave(loop, rounds.numbers())
						.map(list -> List.of(encrypted(step, loop, rounds.numbers(), list)))
						.orElse(List.of()))));
		}
		reports.loopHasRounds(run, loop, rounds, number);
	}

	@Override
	public void roundEnded(String run, String loop, CurrentRounds rounds) {
		if (savesSteps()) {
			List<String> loops = new ArrayList<>(inputs.loopsAround(loop));
			loops.add(loop);
			written(() -> workingFile.saveRoundEnd(run, roundsOf(loops, rounds.numbers())));
		}
		reports.roundEnded(run, loop, rounds);
	}

	@Override
	public void nodeEnded(NodeEndReport end, @Nullable Instant at) {
		saveAndReport(end, at, null, true);
	}

	/// `restored` has the errors of a node that the restore ends, because the stop sign gets them only later. A run that
	/// fails at the restore keeps no values, and its `data` does not have each LOOP, so it must not ask for them.
	void saveAndReport(NodeEndReport end, @Nullable Instant at, @Nullable ErrorsOfANode restored, boolean keepsValues) {
		Instant time = timeOf(at);
		if (savesSteps()) {
			List<Integer> numbers = end.rounds().numbers();
			long step = openNodes.remove(new NodeInRounds(end.alias(), numbers));
			written(() -> saveWithTheKey(() -> workingFile.saveEnd(step, savedEndOf(step, end, time, restored),
					!keepsValues ? List.of()
							: data.textsToSave(end.alias(), numbers)
								.map(text -> encrypted(step, end.alias(), numbers, text))
								.toList())));
		}
		reports.nodeEnded(end, time);
	}

	@Override
	public void runEnded(RunEndReport end) {
		reports.runEnded(end);
	}

	@Override
	public boolean goesOut(String alias, List<Integer> round, @Nullable FilledRequest request) {
		long step = openNodes.get(new NodeInRounds(alias, round));
		return written(() -> {
			// When the request of a node that continues gets lost, the later nodes read what went out. Before the mark,
			// whose write also puts these values on the disk.
			if (request != null && requestNodes.get(alias).onError() == OnError.CONTINUE && savesSteps()) {
				saveWithTheKey(() -> workingFile.saveRequestValues(run, step,
						data.requestTextsToSave(alias, round, RequestNodes.requestOf(request))
							.stream()
							.map(text -> encrypted(step, alias, round, text))
							.toList()));
			}
			// Also after the end of the run at the end of the process: without the mark, a later process sends it again.
			workingFile.saveOpenRequest(run, step, true);
		});
	}

	@Override
	public void failed(String alias, List<Integer> round) {
		written(() -> workingFile.saveOpenRequest(run, openNodes.get(new NodeInRounds(alias, round)), false));
	}

	@Override
	public NodeProgress progressOf(String alias, List<Integer> round) {
		return earlier == null ? NodeProgress.NONE : earlier.progressOf(new NodeInRounds(alias, round));
	}

	@Override
	public @Nullable String calculatedValuesOf(String alias, List<Integer> round) {
		return earlier == null ? null : earlier.calculatedValuesOf(new NodeInRounds(alias, round));
	}

	@Override
	public void calculated(String alias, List<Integer> round, String values, @Nullable Integer requests) {
		if (savesSteps()) {
			long step = openNodes.get(new NodeInRounds(alias, round));
			written(() -> saveWithTheKey(() -> workingFile.saveCalculated(run, step,
					cipher.encrypt(step, RunJson.utf8Of(values)), requests)));
		}
	}

	@Override
	public void tried(String alias, List<Integer> round, NodeProgress.Tries tries, boolean noneIsOpen) {
		if (savesSteps()) {
			long step = openNodes.get(new NodeInRounds(alias, round));
			Duration length = tries.waitLength();
			FailedPart error = tries.error();
			written(() -> saveWithTheKey(() -> workingFile.saveTries(run, step,
					new SavedTries(tries.failed(), tries.repeats(), length == null ? null : clock.instant().plus(length),
							length, error == null ? null : cipher.encrypt(step, SavedErrors.bytesOfParts(List.of(error))),
							tries.statusCode()),
					noneIsOpen)));
		}
	}

	@Override
	public void requestEnded(String alias, List<Integer> round, int number, NodeProgress.Requests requests,
			int repeats) {
		if (savesSteps()) {
			long step = openNodes.get(new NodeInRounds(alias, round));
			written(() -> saveWithTheKey(() -> workingFile.saveRequestEnd(run, step, requests.done(), requests.failed(),
					requests.loginFailed(), cipher.encrypt(step, SavedErrors.bytesOfParts(requests.errors())), repeats,
					data.textsOfARequest(alias, round, number)
						.map(text -> encrypted(step, alias, round, text))
						.toList())));
		}
	}

	/// A run that ended at the end of the process has no open key.
	private boolean savesSteps() {
		return !stop.hasEndedBeforeItsNodes();
	}

	/// `false` for a refused write.
	private static boolean written(Runnable write) {
		try {
			write.run();
			return true;
		}
		catch (WorkingFileException failure) {
			if (!failure.isRefusedWrite()) {
				throw failure;
			}
			return false;
		}
	}

	/// The end of the process can close the key during a save. It sets the sign first, so that this is no defect.
	private void saveWithTheKey(Runnable save) {
		try {
			save.run();
		}
		catch (RuntimeException | Error defect) {
			if (savesSteps()) {
				throw defect;
			}
		}
	}

	/// In whole milliseconds, which the file keeps.
	private Instant timeOf(@Nullable Instant at) {
		return at == null ? clock.instant().truncatedTo(ChronoUnit.MILLIS) : at;
	}

	private SavedEnd savedEndOf(long step, NodeEndReport end, Instant at, @Nullable ErrorsOfANode restored) {
		if (end.state() != NodeEndState.FAILED) {
			return new SavedEnd(end, at, false, null);
		}
		ErrorsOfANode errors = restored != null ? restored : stop.errorsOf(end.alias(), end.rounds().numbers());
		return new SavedEnd(end, at, errors.accepted(), cipher.encrypt(step, SavedErrors.bytesOf(errors.errors())));
	}

	private SavedValue encrypted(long step, String alias, List<Integer> numbers, SavedText text) {
		return new SavedValue(
				roundsOf(inputs.loopsAround(alias).subList(0, text.loops()), numbers.subList(0, text.loops())),
				cipher.encrypt(step, RunJson.utf8Of(text.text())));
	}

	private static List<Round> roundsOf(List<String> loops, List<Integer> numbers) {
		return IntStream.range(0, numbers.size()).mapToObj(i -> new Round(loops.get(i), numbers.get(i))).toList();
	}

}
