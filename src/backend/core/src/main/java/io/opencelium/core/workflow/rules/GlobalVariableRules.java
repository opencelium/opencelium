package io.opencelium.core.workflow.rules;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.opencelium.core.variables.facts.VariableFacts;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;

/**
 * The rules of the references to global variables. {@link ReferenceRules} finds the texts with these references, and the
 * caller knows the facts of each name for the OpenCelium user:
 * <ul>
 * <li>The OpenCelium user can use the global variable. An unknown name and a global variable without a sufficient access
 * level are the same case here, and no other rule applies to them. So no finding shows that the global variable exists or
 * that it is secret.</li>
 * <li>The workflow limit of the global variable permits the workflow. The next rules also apply when it does not, so that
 * the OpenCelium user sees each reason together.</li>
 * <li>A secret global variable is only in a header of a raw request, and only when the secret can go to the address of
 * the node. These rules confirm no address, so they refuse each one.</li>
 * <li>The path of a reference finds something in the value. This is only a warning, because the value can change before a
 * run. A reference with {@code ?} at its end permits a missing value.</li>
 * </ul>
 * The facts can change after a save, so a finding of the first 3 rules is only a warning at a node without a change. A
 * text gives each code 1 time, as {@link ReferenceRules} says.
 */
final class GlobalVariableRules {

	private GlobalVariableRules() {
	}

	/**
	 * @param texts           the texts of the nodes that name a global variable
	 * @param globalVariables gives the facts of each name, from the names with the paths of their references; called 1
	 *                        time with all names, and not without a text, because a call can be a query of the database
	 */
	static void examine(List<GlobalVariableText> texts,
			Function<Map<String, Set<ReferencePath>>, Map<String, VariableFacts>> globalVariables, Findings findings) {
		if (texts.isEmpty()) {
			return;
		}
		Map<String, Set<ReferencePath>> pathsByName = new HashMap<>();
		texts.stream()
			.flatMap(text -> text.references().stream())
			.forEach(reference -> pathsByName.computeIfAbsent(reference.name(), _ -> new HashSet<>())
				.add(reference.path()));
		Map<String, VariableFacts> factsByName = globalVariables.apply(pathsByName);
		texts.forEach(text -> examineText(text, factsByName, findings));
	}

	/**
	 * The facts for an examination without an OpenCelium user: each name is a usable global variable without a workflow
	 * limit that is not secret, and each path finds a value.
	 */
	static Map<String, VariableFacts> eachUsable(Map<String, Set<ReferencePath>> pathsByName) {
		return pathsByName.keySet()
			.stream()
			.collect(Collectors.toMap(Function.identity(), _ -> new VariableFacts(true, true, false, Set.of())));
	}

	private static void examineText(GlobalVariableText text, Map<String, VariableFacts> factsByName,
			Findings findings) {
		Set<CheckCode> codes = EnumSet.noneOf(CheckCode.class);
		boolean pathEmpty = false;
		for (GlobalParam reference : text.references()) {
			VariableFacts facts = factsByName.get(reference.name());
			if (!facts.usable()) {
				codes.add(CheckCode.GLOBAL_VARIABLE_NOT_USABLE);
				continue;
			}
			if (!facts.insideLimit()) {
				codes.add(CheckCode.GLOBAL_VARIABLE_OUTSIDE_LIMIT);
			}
			if (facts.secret()) {
				codes.add(NodeRules.isHeaderOfARawRequest(text.nodePart()) ? CheckCode.SECRET_ADDRESS_REFUSED
						: CheckCode.SECRET_NOT_IN_HEADER);
			}
			pathEmpty |= !reference.optional() && facts.pathsWithoutValue().contains(reference.path());
		}
		codes.forEach(code -> findings.addByChange(text.text(), code));
		if (pathEmpty) {
			findings.addWarning(text.text(), CheckCode.GLOBAL_VARIABLE_PATH_EMPTY);
		}
	}

}
