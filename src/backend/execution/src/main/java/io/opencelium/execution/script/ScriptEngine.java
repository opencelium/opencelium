package io.opencelium.execution.script;

import java.util.List;
import java.util.concurrent.CancellationException;

/**
 * The program that reads the code of a script. The same script engine checks the code of a script at a save and runs it
 * later, so the 2 accept the same JavaScript.
 * <p>
 * The code can hold data of an OpenCelium user, so an implementation shows no part of it in an exception or in a log line.
 */
public interface ScriptEngine {

	/**
	 * Examines a code without a run of it. The code is the body of 1 function in the strict mode of JavaScript, and each
	 * input is a parameter of this function. Code that closes the function is incorrect.
	 * <p>
	 * The caller waits until the script engine has the memory for the check and a free thread. The check has its own limits
	 * of time and memory, which start when a thread starts with it.
	 *
	 * @param code   the code as the OpenCelium user wrote it
	 * @param inputs the names of the inputs of the script, each 1 time
	 * @param wait   the time that the caller can still wait for the memory and for a free thread; the method takes only its
	 *               waits from it, and not the time of the check
	 * @return the result of the check
	 * @throws CancellationException when the thread of the caller is interrupted before the end of the call. The thread
	 *                               keeps its interrupt flag, and the exception has no cause. Also when the script engine
	 *                               closes before the end of the call, and for each call after that.
	 * @throws IllegalStateException when the script engine fails for a different reason than the code or a limit. The message
	 *                               has only the class of the failure and the class of its cause, and the exception has no
	 *                               cause, because the text of the failure can hold a part of the code.
	 */
	ScriptCheck check(String code, List<InputName> inputs, WaitBudget wait);

}
