package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

final class OperationConversion {

	private static final String OPERATIONS = "operations";

	private static final String OPERATION = "operation";

	private static final String AUTHENTICATION = "authentication";

	private static final String TEST = "test";

	private static final String PAGE = "page";

	private static final String ID = "id";

	private static final String REQUEST = "request";

	private static final String RESPONSE = "response";

	private static final String PAGINATION = "pagination";

	private final XmlElement operations;

	private final String operationsPath;

	private final OldOperations oldOperations;

	private final RequestConversion requests;

	private final ResponseConversion responses;

	private final OldPagination rootPagination;

	private final Set<String> itemNames;

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	private final List<Conversion.Change> changes = new ArrayList<>();

	OperationConversion(XmlElement operations, String operationsPath, OldOperations oldOperations,
			RequestConversion requests, ResponseConversion responses, OldPagination rootPagination,
			Set<String> itemNames, ConversionWarnings warnings, SizeLimit limit) {
		this.operations = operations;
		this.operationsPath = operationsPath;
		this.oldOperations = oldOperations;
		this.requests = requests;
		this.responses = responses;
		this.rootPagination = rootPagination;
		this.itemNames = itemNames;
		this.warnings = warnings;
		this.limit = limit;
	}

	void convertInto(ElementBuilder invoker) {
		ElementBuilder converted = new ElementBuilder(OPERATIONS, operations.line())
			.attributesOf(operations, UnaryOperator.identity())
			.text(operations.text());
		ElementBuilder steps = null;
		boolean testFound = false;
		int position = 0;
		for (XmlElement part : operations.children()) {
			if (limit.passed()) {
				break;
			}
			if (!part.name().equals(OPERATION)) {
				converted.child(part);
				continue;
			}
			position++;
			String oldPath = OldPath.child(operationsPath, OPERATION, position);
			String id = oldOperations.idOf(part);
			boolean step = oldOperations.isStep(id);
			if (TEST.equals(part.attribute(InvokerFormat.TYPE_ATTRIBUTE))) {
				if (testFound) {
					warnings.add(part, oldPath, WarningCode.EXTRA_TEST_OPERATION);
				}
				else if (step) {
					changes.add(new Conversion.TestOperationChange(part.line(), oldPath, warnings.count()));
				}
				else {
					converted.attribute(TEST, id);
				}
				testFound = true;
			}
			boolean page = !step && PAGE.equals(part.attribute(InvokerFormat.TYPE_ATTRIBUTE));
			XmlElement operation = operation(part, id, oldPath, page);
			if (step) {
				steps = steps == null ? new ElementBuilder(AUTHENTICATION, part.line()) : steps;
				steps.child(operation);
			}
			else {
				converted.child(operation);
			}
		}
		if (steps != null) {
			invoker.child(steps.build());
		}
		invoker.child(converted.build());
	}

	List<Conversion.Change> changes() {
		return changes;
	}

	private XmlElement operation(XmlElement old, String id, String oldPath, boolean page) {
		ElementBuilder operation = new ElementBuilder(OPERATION, old.line()).attribute(ID, id)
			.attributesOf(old, OperationConversion::convertedAttribute)
			.text(old.text());
		OperationPagination pagination = new OperationPagination(id, old, oldPath, page, rootPagination, itemNames,
				warnings, limit, changes);
		for (XmlElement part : old.children()) {
			if (limit.passed()) {
				break;
			}
			switch (part.name()) {
				case REQUEST -> pagination.request(requests.convert(part, oldPath + "/" + REQUEST), operation);
				case RESPONSE -> operation.child(responses.convert(part, oldPath + "/" + RESPONSE));
				case PAGINATION -> pagination.pagination(part, oldPath + "/" + PAGINATION, operation);
				default -> operation.child(part);
			}
		}
		pagination.finish(operation);
		return operation.build();
	}

	private static String convertedAttribute(String attribute) {
		return switch (attribute) {
			case InvokerFormat.TYPE_ATTRIBUTE, "method", "protocol" -> null;
			default -> attribute;
		};
	}

}
