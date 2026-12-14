package io.opencelium.core.invoker.rules;

import java.util.List;
import java.util.Optional;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.model.BodyKind;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.LocatedInvoker;

/**
 * The rules of the test operation, which the attribute {@code test} of the operations names. A connector test executes
 * the test operation without input, so the request of the operation must not wait for a value from the workflow:
 * <ul>
 * <li>The attribute names the ID of an operation of the file, in the same case. An empty attribute names no operation.
 * The error is at the attribute, and a test operation that does not exist has no other error. A file without the
 * attribute has no test operation and no error of this rule set.</li>
 * <li>Each required parameter, header and field of the request has a default value, and the error is at the parameter,
 * the header or the field without it. A path parameter is always required, and a query parameter is required with
 * {@code required="true"}. A header and a field are required with {@code required="true"}. A header has a value in
 * place of a default value. A placeholder is a default value, and a field that can be null needs one too. An array
 * parameter and an object parameter have no default value, so each of them that is required has the error.</li>
 * <li>A required object or an array gets its value from its child fields and its {@code items}, so it has no error
 * itself and the rule examines the fields below it, at each depth, also those of the {@code items} and the indexed
 * fields of an array.</li>
 * <li>No workflow gives input to an authentication step, so the same rule applies to the request of each
 * authentication step, with the error {@link CheckErrorCode#MISSING_STEP_DEFAULT}. It applies also when the file has
 * no attribute {@code test} and when the attribute names no operation, and the test operation keeps its own error
 * {@link CheckErrorCode#MISSING_TEST_DEFAULT}.</li>
 * </ul>
 * The responses of the test operation, of the steps and of the other operations are not examined, because the
 * connector test sends no response and executes no other operation. The body of a text or binary media type and the
 * body of an incorrect media type have no field rules, so their fields are not examined, as in {@link FieldRules}. The
 * nesting of the model is at most as deep as the parser lets the file be, so the walk may recurse.
 */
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

	/**
	 * Tells whether a connector test can execute an operation of the model as the test operation, by the rule of its
	 * required parameters, headers and fields. It is the same rule that {@link #examine} applies to the test operation,
	 * so the answer and the error {@link CheckErrorCode#MISSING_TEST_DEFAULT} always agree.
	 *
	 * @param model     the invoker model of a file whose structure is correct, with its origins
	 * @param operation an operation of the model, not an authentication step
	 * @return {@code true} when each required parameter, header and field of the request has a default value
	 */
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

	/** @param missing the error code of a required parameter, header or field without a default value */
	private static void requiredValues(Request request, CheckErrorCode missing, RuleErrors errors) {
		parameters(request.params(), missing, errors);
		headers(request.headers(), missing, errors);
		body(request.schema(), missing, errors);
	}

	/** @return the operation with the ID, in the same case; empty for an empty ID and for an ID that no operation has */
	private static Optional<Operation> find(List<Operation> operations, String id) {
		if (id.isEmpty()) {
			return Optional.empty();
		}
		return operations.stream().filter(operation -> id.equals(operation.id())).findFirst();
	}

	/** @param params the parameters of the request; {@code null} when the file gives no list */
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

	/** @param headers the headers of the request; {@code null} when the file gives no list */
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

	/** @param body the body of the request; {@code null} when the file gives none */
	private static void body(Body body, CheckErrorCode missing, RuleErrors errors) {
		if (body == null) {
			return;
		}
		Optional<BodyKind> kind = BodyKind.of(body.contentType());
		if (kind.isEmpty() || kind.get() == BodyKind.TEXT) {
			return;
		}
		fields(body.fields(), missing, errors);
		items(body.items(), missing, errors);
	}

	/** @param fields the child fields of a part; {@code null} when it has none */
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

	/** @param items the shape of each element of an array; {@code null} when there is none */
	private static void items(Items items, CheckErrorCode missing, RuleErrors errors) {
		if (items == null) {
			return;
		}
		fields(items.fields(), missing, errors);
		items(items.items(), missing, errors);
	}

}
