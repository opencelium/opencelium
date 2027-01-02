package io.opencelium.core.workflow.legacy;

import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.workflow.Alias;
import io.opencelium.core.invoker.names.OldOperationNames;

final class Aliases {

	private final Set<String> taken = new HashSet<>();

	/// The next number of each stem, for each number of digits. A counter for each base is not enough: long bases that
	/// differ only after the cut share their aliases, and the tries would grow with the square of their count.
	private final Map<String, Long> nextNumbers = new HashMap<>();

	private final Map<Map<?, ?>, String> aliasesOfTheMethods = new IdentityHashMap<>();

	/// Each method gets its alias before each other node, in the order of the steps: the comment of a stop script can
	/// name a later step.
	Aliases(List<OldStep> steps) {
		claimForTheMethods(steps);
	}

	/// `null` for a step that is no operation and no request.
	@Nullable String ofMethod(OldStep method) {
		return aliasesOfTheMethods.get(method.fields());
	}

	String claim(String base) {
		long first = 1;
		for (int digits = 1;; digits++) {
			long last = first * 10 - 1;
			String stem = base.substring(0, Math.min(base.length(), Alias.MAX_LENGTH - 1 - digits));
			// A base has no space, so 2 numbers of digits never share a counter.
			String counter = stem + " " + digits;
			for (long number = nextNumbers.getOrDefault(counter, first); number <= last; number++) {
				String alias = stem + "_" + number;
				if (taken.add(alias)) {
					nextNumbers.put(counter, number + 1);
					return alias;
				}
			}
			nextNumbers.put(counter, last + 1);
			first = last + 1;
		}
	}

	private void claimForTheMethods(List<OldStep> steps) {
		for (OldStep step : steps) {
			if (step.kind() == OldStep.Kind.OPERATION || step.kind() == OldStep.Kind.REQUEST) {
				aliasesOfTheMethods.put(step.fields(), claim(OldOperationNames.idOf(step.name())));
			}
			claimForTheMethods(step.steps());
		}
	}

}
