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

@NamedInterface(name = "runs", propagate = false)
@Service
public final class RunGlobalVariables {

	private final GlobalVariableService variables;

	RunGlobalVariables(GlobalVariableService variables) {
		this.variables = variables;
	}

	/**
	 * After the limit, the method still examines each name, so that the run gets each reason against it, but it keeps
	 * no more data.
	 */
	public Map<String, RunGlobalVariable> findForRun(RunOwner owner, String workflowKey, Collection<String> names,
			long maxBytes) {
		// Not Map.copyOf at the end: a person can choose many names with 1 hash code, and only a HashMap stays fast
		// then.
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

	/**
	 * Counts the memory and not only the text: a JSON value with many small parts needs far more. A secret counts with
	 * the shortest ciphertext, because core decrypts it only after all checks.
	 */
	private static long sizeOf(String name, RunGlobalVariable.Usable variable) {
		GlobalVariableData data = variable.data();
		return name.length() + JobMessageForm.sizeOf(data)
				+ JobMessageForm.EXTRA_BYTES_IN_MEMORY * (data.addresses().size() + valuesOf(data.value()))
				+ (variable.secret() == null ? 0 : RunSecretCipher.lengthOf(0));
	}

	/** A save limits the levels of a value, so the recursion ends. */
	private static long valuesOf(Object value) {
		return 1 + switch (value) {
			case Map<?, ?> object -> object.values().stream().mapToLong(RunGlobalVariables::valuesOf).sum();
			case List<?> list -> list.stream().mapToLong(RunGlobalVariables::valuesOf).sum();
			case null, default -> 0;
		};
	}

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
