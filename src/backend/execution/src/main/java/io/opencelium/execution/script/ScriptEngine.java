package io.opencelium.execution.script;

import java.util.List;

/** An implementation must show no part of the code in an exception or a log line: it can hold user data. */
public interface ScriptEngine {

	/** Code that closes its function is incorrect, also when it is correct JavaScript with the text after it. */
	ScriptCheck check(String code, List<InputName> inputs, WaitBudget wait);

}
