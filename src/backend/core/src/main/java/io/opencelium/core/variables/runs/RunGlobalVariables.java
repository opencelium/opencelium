package io.opencelium.core.variables.runs;

import java.util.Collection;
import java.util.Map;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.variables.store.GlobalVariableService;

/**
 * The global variables that the nodes of a workflow name, at the start of a run. A run uses the access levels of the owner
 * of the workflow, whoever starts it. This class decrypts no secret: it gives the secret reference of a secret global
 * variable. The name {@code variables::runs} opens only this class and its result {@link RunGlobalVariable} to the
 * dispatcher.
 */
@NamedInterface(name = "runs", propagate = false)
@Service
public final class RunGlobalVariables {

	private final GlobalVariableService variables;

	RunGlobalVariables(GlobalVariableService variables) {
		this.variables = variables;
	}

	/**
	 * Finds the data of the global variables for a run, or the reason why the run cannot use one. The data counts as the job
	 * message has it, and an address, a value that is not secret and a secret count 100 bytes more, the same as for a
	 * connector. Each value inside a list or an object, at each level, counts 100 bytes more too, because a JSON value with
	 * many small parts needs far more memory than its text. A secret counts with the shortest ciphertext, because core
	 * decrypts it only after all checks. After the limit, the method still examines each name, but it keeps no more data.
	 *
	 * @param owner       the owner of the workflow, as the access control read it for this run
	 * @param workflowKey the key of the workflow, for the workflow limits
	 * @param names       the names of the global variables in the nodes; no name makes no query
	 * @param maxBytes    the most bytes that the data can have: the rest that the connectors of the run left of its limit,
	 *                    which is below 0 when they are already above it
	 * @return the result of each given name, by name
	 * @throws IllegalStateException when a stored ACL entry or a stored value of a global variable is unreadable
	 */
	public Map<String, RunGlobalVariable> findForRun(RunOwner owner, String workflowKey, Collection<String> names,
			long maxBytes) {
		throw new UnsupportedOperationException();
	}

}
