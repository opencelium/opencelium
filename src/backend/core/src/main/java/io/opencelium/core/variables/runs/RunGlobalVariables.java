package io.opencelium.core.variables.runs;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.common.transport.GlobalVariableData;
import io.opencelium.common.transport.JobMessageForm;
import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.variables.store.GlobalVariableService;
import io.opencelium.execution.secrets.RunSecretCipher;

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
		// Not Map.copyOf at the end: a person can choose many names with 1 hash code, and only a HashMap stays fast then.
		Map<String, RunGlobalVariable> results = new HashMap<>();
		names.forEach(name -> results.put(name, new RunGlobalVariable.NotUsable()));
		Limit limit = new Limit(maxBytes);
		variables.forEachForRun(owner, workflowKey, names, variable -> {
			GlobalVariableData data = new GlobalVariableData(variable.value(), null, new HashSet<>(variable.addresses()));
			RunGlobalVariable.Usable usable = new RunGlobalVariable.Usable(data, variable.secret());
			results.put(variable.name(),
					limit.takes(sizeOf(variable.name(), usable)) ? usable : new RunGlobalVariable.AboveLimit());
		});
		return results;
	}

	/** A secret has the value {@code null} here, so it counts as 1 value, the same as a value that is not secret. */
	private static long sizeOf(String name, RunGlobalVariable.Usable variable) {
		GlobalVariableData data = variable.data();
		return name.length() + JobMessageForm.sizeOf(data)
				+ JobMessageForm.EXTRA_BYTES_IN_MEMORY * (data.addresses().size() + valuesOf(data.value()))
				+ (variable.secret() == null ? 0 : RunSecretCipher.lengthOf(0));
	}

	/** The number of values: the value itself and each value inside it. A save limits its levels, so the recursion ends. */
	private static long valuesOf(Object value) {
		return 1 + switch (value) {
			case Map<?, ?> object -> object.values().stream().mapToLong(RunGlobalVariables::valuesOf).sum();
			case List<?> list -> list.stream().mapToLong(RunGlobalVariables::valuesOf).sum();
			case null, default -> 0;
		};
	}

	/** The bytes that are still free during 1 call. */
	private static final class Limit {

		private long freeBytes;

		Limit(long maxBytes) {
			this.freeBytes = maxBytes;
		}

		/**
		 * @return {@code false} for the global variable that goes above the limit and for each later one, so that core keeps
		 *         no more data than the limit
		 */
		boolean takes(long bytes) {
			if (freeBytes >= 0) {
				freeBytes -= bytes;
			}
			return freeBytes >= 0;
		}

	}

}
