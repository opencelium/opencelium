package io.opencelium.execution.engine.intake;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.SavedText;
import io.opencelium.execution.engine.flow.StopSign;
import io.opencelium.execution.secrets.SavedValueCipher;
import io.opencelium.execution.state.Round;
import io.opencelium.execution.state.SavedValue;
import io.opencelium.execution.state.WorkingFile;

/// Writes each step of 1 run into the working file before the report of the step goes on, so that the thread of the node
/// waits for the write.
final class RunSteps implements RunReports {

	private final RunReports reports;

	private final WorkingFile workingFile;

	private final SavedValueCipher cipher;

	private final ExecutionData data;

	private final NodeInputs inputs;

	private final StopSign stop;

	private final AtomicLong lastStep = new AtomicLong();

	/// By node and round: 1 node can be open in 2 rounds of a LOOP at the same time.
	private final Map<OpenNode, Long> openNodes = new ConcurrentHashMap<>();

	RunSteps(RunReports reports, WorkingFile workingFile, SavedValueCipher cipher, ExecutionData data,
			NodeInputs inputs, StopSign stop) {
		this.reports = reports;
		this.workingFile = workingFile;
		this.cipher = cipher;
		this.data = data;
		this.inputs = inputs;
		this.stop = stop;
	}

	@Override
	public void jobMessageRefused(String run) {
		reports.jobMessageRefused(run);
	}

	@Override
	public void runStarted(String run, List<String> nodes) {
		reports.runStarted(run, nodes);
	}

	@Override
	public void nodeStarted(String run, String alias, CurrentRounds rounds) {
		if (savesSteps()) {
			long step = lastStep.incrementAndGet();
			openNodes.put(new OpenNode(alias, rounds.numbers()), step);
			workingFile.saveStart(run, step, alias, roundsOf(inputs.loopsAround(alias), rounds.numbers()));
		}
		reports.nodeStarted(run, alias, rounds);
	}

	@Override
	public void loopHasRounds(String run, String loop, CurrentRounds rounds, int number) {
		if (savesSteps()) {
			long step = openNodes.get(new OpenNode(loop, rounds.numbers()));
			saveWithTheKey(() -> data.listToSave(loop, rounds.numbers())
				.ifPresent(list -> workingFile.saveValue(run, step, encrypted(step, loop, rounds.numbers(), list))));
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
	public void nodeEnded(NodeEndReport end) {
		if (savesSteps()) {
			List<Integer> numbers = end.rounds().numbers();
			long step = openNodes.remove(new OpenNode(end.alias(), numbers));
			saveWithTheKey(() -> workingFile.saveEnd(step, end, data.textsToSave(end.alias(), numbers)
				.map(text -> encrypted(step, end.alias(), numbers, text))
				.toList()));
		}
		reports.nodeEnded(end);
	}

	@Override
	public void runEnded(RunEndReport end) {
		reports.runEnded(end);
	}

	/// A run that ended at the end of the process has no open key, and no process continues it.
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

	private SavedValue encrypted(long step, String alias, List<Integer> numbers, SavedText text) {
		return new SavedValue(
				roundsOf(inputs.loopsAround(alias).subList(0, text.loops()), numbers.subList(0, text.loops())),
				cipher.encrypt(step, text.text().getBytes(StandardCharsets.UTF_8)));
	}

	private static List<Round> roundsOf(List<String> loops, List<Integer> numbers) {
		return IntStream.range(0, numbers.size()).mapToObj(i -> new Round(loops.get(i), numbers.get(i))).toList();
	}

	private record OpenNode(String alias, List<Integer> rounds) {
	}

}
