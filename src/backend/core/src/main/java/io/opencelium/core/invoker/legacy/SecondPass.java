package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.invoker.model.LocatedInvoker;
import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;
import io.opencelium.core.invoker.rules.InvokerRules;

/**
 * The second pass of the conversion, for the rules that need the check. The first pass records each part that these
 * rules decide, with the place that its warning has in the order of the file, and this pass decides them for the model
 * of the converted invoker. The rules part answers, so the converter has no copy of a rule:
 * <ul>
 * <li>A pagination that breaks a rule of the pagination goes away, with the warning
 * {@link WarningCode#PAGINATION_REMOVED} at its old {@code pagination} ({@link PaginationRemoval}).</li>
 * <li>When the old test operation became an authentication step, the first operation of the converted invoker that a
 * connector test can execute becomes the test operation, with the warning {@link WarningCode#TEST_OPERATION_CHANGED}
 * at the old test operation, and without such an operation the invoker keeps no test operation, with the warning
 * {@link WarningCode#TEST_OPERATION_REMOVED} ({@link TestOperationChoice}).</li>
 * </ul>
 * Each warning goes to its place in the order of the file. The changes come in the order in which the first pass met
 * them, so their places grow, and a warning that comes after the others at 1 place stays after them. The list of the
 * warnings keeps its largest size: the first warnings in the order of the file stay. A change whose warning is not
 * among the first ones still changes the converted invoker.
 * <p>
 * The caller examines the converted invoker of the result again, because it can differ from the invoker of the
 * conversion.
 */
final class SecondPass {

	private SecondPass() {
	}

	/**
	 * @param conversion a conversion that made an invoker
	 * @param model      the invoker model of the converted invoker of the conversion, with its origins
	 * @param rules      the rules of the check
	 * @return the conversion itself when the first pass left nothing to decide; else a conversion with the warnings of
	 *         the decisions and the converted invoker without the paginations that break a rule and with the test
	 *         operation, which is the invoker of the conversion itself when no decision changes it
	 */
	static Conversion apply(Conversion conversion, LocatedInvoker model, InvokerRules rules) {
		if (conversion.changes().isEmpty()) {
			return conversion;
		}
		Map<String, Operation> operations = new HashMap<>();
		model.invoker().operations().forEach(operation -> operations.put(operation.id(), operation));
		Set<String> removedPaginations = new HashSet<>();
		Optional<Operation> testOperation = Optional.empty();
		List<InvokerWarning> warnings = new ArrayList<>(conversion.warnings());
		int inserted = 0;
		for (Conversion.Change change : conversion.changes()) {
			WarningCode code = switch (change) {
				case Conversion.PaginationChange pagination -> {
					Operation operation = operations.get(pagination.operationId());
					boolean removed = operation != null && rules.paginationBreaksARule(model, operation);
					if (removed) {
						removedPaginations.add(pagination.operationId());
					}
					yield removed ? WarningCode.PAGINATION_REMOVED : null;
				}
				case Conversion.TestOperationChange ignored -> {
					testOperation = TestOperationChoice.replacement(model, rules);
					yield testOperation.isPresent() ? WarningCode.TEST_OPERATION_CHANGED
							: WarningCode.TEST_OPERATION_REMOVED;
				}
			};
			int place = change.warningIndex() + inserted;
			if (code != null && place < Conversion.MAX_WARNINGS) {
				warnings.add(place, new InvokerWarning(change.line(), change.path(), code));
				inserted++;
			}
		}
		while (warnings.size() > Conversion.MAX_WARNINGS) {
			warnings.removeLast();
		}
		XmlElement invoker = removedPaginations.isEmpty() ? conversion.invoker()
				: PaginationRemoval.without(conversion.invoker(), removedPaginations);
		if (testOperation.isPresent()) {
			invoker = TestOperationChoice.withTestOperation(invoker, testOperation.get().id());
		}
		return Conversion.of(invoker, warnings, List.of());
	}

}
