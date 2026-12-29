package io.opencelium.core.invoker.rules;

import java.util.List;
import java.util.Optional;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.BodyKind;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.LocatedInvoker;

final class TestOperationRules implements RuleSet {

	private static final String TEST = "test";

	private static final String PATH = "path";

	private static final String OBJECT_TYPE = ValueType.OBJECT.typeName();

	private static final String ARRAY_TYPE = ValueType.ARRAY.typeName();

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		if (invoker.authentication() != null) {
			for (Operation step : invoker.authentication()) {
				requiredValues(step.request(), CheckErrorCode.MISSING_STEP_DEFAULT, errors);
			}
		}
		testOperation(invoker, errors);
	}

	static boolean canBeTestOperation(LocatedInvoker model, Operation operation) {
		RuleErrors errors = new RuleErrors(model, 1);
		requiredValues(operation.request(), CheckErrorCode.MISSING_TEST_DEFAULT, errors);
		return errors.inFileOrder().isEmpty();
	}

	private static void testOperation(Invoker invoker, RuleErrors errors) {
		String test = invoker.test();
		if (test == null) {
			return;
		}
		Optional<Operation> operation = find(invoker.operations(), test);
		if (operation.isEmpty()) {
			errors.add(LocatedInvoker.OPERATIONS, TEST, CheckErrorCode.UNKNOWN_TEST_OPERATION);
			return;
		}
		requiredValues(operation.get().request(), CheckErrorCode.MISSING_TEST_DEFAULT, errors);
	}

	private static void requiredValues(Request request, CheckErrorCode missing, RuleErrors errors) {
		parameters(request.params(), missing, errors);
		headers(request.headers(), missing, errors);
		body(request.schema(), missing, errors);
	}

	private static Optional<Operation> find(List<Operation> operations, String id) {
		if (id.isEmpty()) {
			return Optional.empty();
		}
		return operations.stream().filter(operation -> id.equals(operation.id())).findFirst();
	}

	private static void parameters(List<Parameter> params, CheckErrorCode missing, RuleErrors errors) {
		if (params == null) {
			return;
		}
		for (Parameter parameter : params) {
			boolean required = PATH.equals(parameter.in()) || Boolean.TRUE.equals(parameter.required());
			if (required && parameter.value() == null) {
				errors.add(parameter, missing);
			}
		}
	}

	private static void headers(List<Header> headers, CheckErrorCode missing, RuleErrors errors) {
		if (headers == null) {
			return;
		}
		for (Header header : headers) {
			if (Boolean.TRUE.equals(header.required()) && header.value() == null) {
				errors.add(header, missing);
			}
		}
	}

	private static void body(Body body, CheckErrorCode missing, RuleErrors errors) {
		if (body == null) {
			return;
		}
		Optional<BodyKind> kind = BodyRules.kindOfRequest(body);
		if (kind.isEmpty() || kind.get() == BodyKind.TEXT) {
			return;
		}
		fields(body.fields(), missing, errors);
		items(body.items(), missing, errors);
	}

	private static void fields(List<Field> fields, CheckErrorCode missing, RuleErrors errors) {
		if (fields == null) {
			return;
		}
		for (Field field : fields) {
			boolean container = OBJECT_TYPE.equals(field.type()) || ARRAY_TYPE.equals(field.type());
			if (!container && Boolean.TRUE.equals(field.required()) && field.value() == null) {
				errors.add(field, missing);
			}
			fields(field.fields(), missing, errors);
			items(field.items(), missing, errors);
		}
	}

	private static void items(Items items, CheckErrorCode missing, RuleErrors errors) {
		if (items == null) {
			return;
		}
		fields(items.fields(), missing, errors);
		items(items.items(), missing, errors);
	}

}
