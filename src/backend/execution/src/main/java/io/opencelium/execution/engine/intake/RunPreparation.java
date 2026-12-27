package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptRunner;

/**
 * Examines the full workflow of a run before its first request, so that a run with a mistake does not fail in the middle
 * and leave incomplete data in the external systems. It sends nothing.
 */
@Component
public final class RunPreparation {

	private final NodeAction nodes;

	private final Optional<RunScriptEngine> scriptEngine;

	/**
	 * @param nodes        prepares each node that sends a request
	 * @param scriptEngine examines the code of each script, and runs it later; empty when the host application has no script
	 *                     engine
	 */
	public RunPreparation(NodeAction nodes, Optional<RunScriptEngine> scriptEngine) {
		this.nodes = nodes;
		this.scriptEngine = scriptEngine;
	}

	/**
	 * Makes the script runner of 1 run. {@link #errorsOf} prepares the scripts of the run with it, and the execution of the
	 * same run then runs them without a second preparation. An unknown time zone gives no exception here: {@link #errorsOf}
	 * reports it for each workflow with a script, so no script runs then.
	 *
	 * @param message the data of the run, with the limits of its scripts and their time zone
	 * @param stop    the stop of the run, after which no script starts
	 * @return the script runner, which has no script yet; empty when the host application has no script engine
	 */
	Optional<ScriptRunner> scriptsOf(JobMessage message, RunStop stop) {
		RunLimits limits = message.limits();
		ZoneId timeZone = RunTimeZone.of(message).orElse(ZoneOffset.UTC);
		return scriptEngine.map(engine -> new ScriptRunner(engine,
				new ScriptLimits(limits.maxScriptSeconds(), limits.maxScriptMemoryMb()), timeZone, stop));
	}

	/**
	 * Finds each mistake that needs no value of the run, also at a node that the run possibly does not reach:
	 * <ul>
	 * <li>A field with a fixed value is incorrect, also in an {@code operation} node with the data of its connector. The
	 * error has the code of {@link NodeAction#prepare}, in lower case with hyphens.</li>
	 * <li>A secret global variable is outside a header of a {@code request} node, also in the condition of an IF, or the
	 * address of such a node is no address of the secret. The error has a code of {@link NodeAction#prepare} too. An error of
	 * the place in an expression has the position of the reference to the secret.</li>
	 * <li>The engine cannot read an expression or a reference, or the node with a reference cannot read its data. The error
	 * has the code, the path and the position that the same mistake gets at the save of a workflow. So an error of the
	 * expression itself has a position, and an error of a reference in an expression has none.</li>
	 * <li>A LOOP node gives {@code loop-not-supported} with the path of the node.</li>
	 * <li>An input of a script reads a secret global variable, as a script node and at each place of a field, a condition or
	 * the items of a LOOP. The error has the code of {@link NodeAction#prepare} for a secret at an incorrect place.</li>
	 * <li>An input of a script has a fixed number with more than 1,000 digits, which can need only a few characters with an
	 * exponent. The error has the code of {@link NodeAction#prepare} for an incorrect value.</li>
	 * <li>The code of a script has a syntax error or closes its function, or its examination is above a limit of the run. The
	 * error has the code and the path that the same mistake gets at the save of a workflow. A syntax error has its line when
	 * the script engine gives it. After the first code above a limit, the script engine gets no more codes, because each of
	 * them could need the full time too.</li>
	 * <li>The Java of the engine does not know the time zone in the applied settings of a workflow with a script. This gives
	 * {@code incorrect-value} with the path {@code /settings/timeZone} and without an alias. It is 1 error for all scripts of
	 * the workflow, also after 100 other mistakes.</li>
	 * <li>A script without a mistake that gives the items of a LOOP gives {@code script-not-supported}, because the engine
	 * cannot run it there. Without a script engine, each script gives this error, also after 100 other mistakes. It is 1
	 * error for all scripts of the workflow, without an alias and without a path, and it is the first one.</li>
	 * </ul>
	 * An expression or a reference that the engine cannot read hides no mistake of a field, also not in the same text. But
	 * a secret global variable gives no error in 2 cases: in an expression that does not follow its language, because nobody
	 * can tell its references from its quoted texts, and in an expression that gives the items of a LOOP. The run fails in
	 * each case, with the error of the expression or with {@code loop-not-supported}.
	 * <p>
	 * An error with a very long path names only its node. A large workflow needs much time, so the thread gives the other
	 * runs time between 2 nodes, and between 2 texts of a node. The thread also waits when other scripts use the memory or
	 * the threads of the script engine, but only until the latest start time of the run. At this time, the script engine gets
	 * no more codes of the run, and the preparation ends without a result.
	 *
	 * @param message the data of the run, with a workflow that core examined at its save
	 * @param scripts the script runner of the run from {@link #scriptsOf}, which gets each script of the workflow
	 * @param clock   the clock for the latest start time
	 * @return the errors of all nodes together, 100 or less; an empty list for a correct workflow. No message shows a value
	 *         of the workflow. Nothing when the latest start time came before the script engine examined each code.
	 * @throws RuntimeException when a node has a part that no save accepts, for example an unknown node type, and when the
	 *                          script engine fails or closes
	 */
	Optional<List<ReportedError>> errorsOf(JobMessage message, Optional<ScriptRunner> scripts, Clock clock) {
		return WorkflowExamination.errorsOf(nodes, scripts, message, clock);
	}

}
