package io.opencelium.execution.engine.intake;

import java.nio.charset.StandardCharsets;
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
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.SavedText;
import io.opencelium.execution.engine.flow.ErrorsOfANode;
import io.opencelium.execution.engine.flow.NodeInRounds;
import io.opencelium.execution.engine.flow.StopSign;
import io.opencelium.execution.node.OpenRequests;
import io.opencelium.execution.secrets.SavedValueCipher;
import io.opencelium.execution.state.Round;
import io.opencelium.execution.state.SavedEnd;
import io.opencelium.execution.state.SavedValue;
import io.opencelium.execution.state.WorkingFile;

/// Writes each step of 1 run into the working file before the report of the step goes on, so that the thread of the node
/// waits for the write. It gives each step its time, so that a later process can give the same one.
final class RunSteps implements RunReports, OpenRequests {

	private final String run;

	private final RunReports reports;

	private final WorkingFile workingFile;

	private final SavedValueCipher cipher;

	private final ExecutionData data;

	private final NodeInputs inputs;

	private final StopSign stop;

	private final InstantSource clock;

	private final AtomicLong lastStep = new AtomicLong();

	/// By node and round: 1 node can be open in 2 rounds of a LOOP at the same time.
	private final Map<NodeInRounds, Long> openNodes = new ConcurrentHashMap<>();

	/// `earlier` is `null` for a run that did not start before.
	RunSteps(String run, RunReports reports, WorkingFile workingFile, SavedValueCipher cipher, ExecutionData data,
			NodeInputs inputs, StopSign stop, InstantSource clock, @Nullable SavedSteps earlier) {
		this.run = run;
		this.reports = reports;
		this.workingFile = workingFile;
		this.cipher = cipher;
		this.data = data;
		this.inputs = inputs;
		this.stop = stop;
		this.clock = clock;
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
		workingFile.saveRunStart(run, time);
		reports.runStarted(run, nodes, time);
	}

	@Override
	public void nodeStarted(String run, String alias, CurrentRounds rounds, @Nullable Instant at) {
		Instant time = timeOf(at);
		if (savesSteps()) {
			long step = openNodes.computeIfAbsent(new NodeInRounds(alias, rounds.numbers()),
					_ -> lastStep.incrementAndGet());
			workingFile.saveStart(run, step, alias, roundsOf(inputs.loopsAround(alias), rounds.numbers()), time);
		}
		reports.nodeStarted(run, alias, rounds, time);
	}

	@Override
	public void loopHasRounds(String run, String loop, CurrentRounds rounds, int number) {
		if (savesSteps()) {
			long step = openNodes.get(new NodeInRounds(loop, rounds.numbers()));
			saveWithTheKey(() -> workingFile.saveLoopRounds(run, step, number, data.listToSave(loop, rounds.numbers())
				.map(list -> List.of(encrypted(step, loop, rounds.numbers(), list)))
				.orElse(List.of())));
		}
		reports.loopHasRounds(run, loop, rounds, number);
	}

	@Override
	public void roundEnded(String run, String loop, CurrentRounds rounds) {
		if (savesSteps()) {
			List<String> loops = new ArrayList<>(inputs.loopsAround(loop));
			loops.add(loop);
			workingFile.saveRoundEnd(run, roundsOf(loops, rounds.numbers()));
		}
		reports.roundEnded(run, loop, rounds);
	}

	@Override
	public void nodeEnded(NodeEndReport end, @Nullable Instant at) {
		Instant time = timeOf(at);
		if (savesSteps()) {
			List<Integer> numbers = end.rounds().numbers();
			long step = openNodes.remove(new NodeInRounds(end.alias(), numbers));
			saveWithTheKey(() -> workingFile.saveEnd(step, savedEndOf(step, end, time), data
				.textsToSave(end.alias(), numbers)
				.map(text -> encrypted(step, end.alias(), numbers, text))
				.toList()));
		}
		reports.nodeEnded(end, time);
	}

	@Override
	public void runEnded(RunEndReport end) {
		reports.runEnded(end);
	}

	@Override
	public void goesOut(String alias, List<Integer> round) {
		// Also after the end of the run at the end of the process: without the mark, a later process sends it again.
		workingFile.saveOpenRequest(run, openNodes.get(new NodeInRounds(alias, round)), true);
	}

	@Override
	public void failed(String alias, List<Integer> round) {
		workingFile.saveOpenRequest(run, openNodes.get(new NodeInRounds(alias, round)), false);
	}

	/// A run that ended at the end of the process has no open key.
	private boolean savesSteps() {
		return !stop.hasEndedBeforeItsNodes();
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
	Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MILLIS);
	}

	private Instant timeOf(@Nullable Instant at) {
		return at == null ? now() : at;
	}

	private SavedEnd savedEndOf(long step, NodeEndReport end, Instant at) {
		if (end.state() != NodeEndState.FAILED) {
			return new SavedEnd(end, at, false, null);
		}
		ErrorsOfANode errors = stop.errorsOf(end.alias(), end.rounds().numbers());
		return new SavedEnd(end, at, errors.accepted(), cipher.encrypt(step, SavedErrors.bytesOf(errors.errors())));
	}

	private SavedValue encrypted(long step, String alias, List<Integer> numbers, SavedText text) {
		return new SavedValue(
				roundsOf(inputs.loopsAround(alias).subList(0, text.loops()), numbers.subList(0, text.loops())),
				cipher.encrypt(step, text.text().getBytes(StandardCharsets.UTF_8)));
	}

	private static List<Round> roundsOf(List<String> loops, List<Integer> numbers) {
		return IntStream.range(0, numbers.size()).mapToObj(i -> new Round(loops.get(i), numbers.get(i))).toList();
	}

}
