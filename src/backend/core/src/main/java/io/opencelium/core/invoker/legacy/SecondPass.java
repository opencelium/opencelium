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

final class SecondPass {

	private SecondPass() {
	}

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
			// The changes are in the order of the file, so each new warning moves the place of the later ones by 1.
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
