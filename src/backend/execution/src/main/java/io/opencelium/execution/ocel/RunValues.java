package io.opencelium.execution.ocel;

/**
 * Gives 1 node the value of each reference and of each placeholder at a run. The calculation of an expression asks only
 * this contract, so it does not know where a value comes from.
 * <p>
 * A calculation that needs much memory starts again when it has this memory, and it then asks its questions again. So the
 * same question of a node always gets an equal answer.
 * <p>
 * An answer is only data: a text in it, for example <code>{token}</code>, is never a placeholder or a reference.
 */
public interface RunValues {

	/**
	 * @param question the reference or the placeholder whose value the node needs
	 * @return the value, a missing value with its reason, or an error
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted while it waits for
	 *                                                    the answer, because the node is cancelled. The thread keeps its
	 *                                                    interrupt flag, and the exception shows no value.
	 */
	ValueAnswer answer(ValueQuestion question);

}
