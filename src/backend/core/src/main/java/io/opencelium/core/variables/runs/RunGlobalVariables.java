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
 * The global variables that the nodes of a workflow name, at the turn of a run. A run uses the access levels of the owner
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

		boolean takes(long bytes) {
			if (freeBytes >= 0) {
				freeBytes -= bytes;
			}
			return freeBytes >= 0;
		}

	}

}
