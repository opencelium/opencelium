package io.opencelium.core.invoker.rules;

import java.util.List;
import java.util.Optional;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.BodyKind;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Response;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.execution.request.RequestHeaders;

final class BodyRules implements RuleSet {

	private static final String CONTENT_TYPE = "contentType";

	private static final String GRAPHQL = "graphql";

	private static final String TYPE = "type";

	private static final String ARRAY_TYPE = ValueType.ARRAY.typeName();

	private static final String STRING_TYPE = ValueType.STRING.typeName();

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		for (Operation operation : OperationsAndSteps.of(invoker)) {
			Body sent = operation.request().schema();
			if (sent != null) {
				examine(sent, kindOfRequest(sent), errors);
			}
			for (Response response : operation.responses()) {
				Body received = response.schema();
				if (received != null) {
					examine(received, BodyKind.of(received.contentType()), errors);
				}
			}
		}
	}

	/**
	 * The media type becomes the header {@code Content-Type}. {@link BodyKind} refuses a line break, which would start
	 * another header, but it accepts other characters that no header can have.
	 */
	static Optional<BodyKind> kindOfRequest(Body body) {
		return RequestHeaders.isValue(body.contentType()) ? BodyKind.of(body.contentType()) : Optional.empty();
	}

	private static void examine(Body body, Optional<BodyKind> found, RuleErrors errors) {
		if (found.isEmpty()) {
			errors.add(body, CONTENT_TYPE, CheckErrorCode.INVALID_MEDIA_TYPE);
			return;
		}
		BodyKind kind = found.get();
		if (body.graphql() != null && kind != BodyKind.JSON) {
			errors.add(body, GRAPHQL, CheckErrorCode.GRAPHQL_NOT_ALLOWED);
		}
		if (kind == BodyKind.TEXT && (body.type() != null || body.fields() != null || body.items() != null)) {
			errors.add(body, CheckErrorCode.BODY_FIELDS_NOT_ALLOWED);
		}
		if (kind == BodyKind.JSON && Boolean.TRUE.equals(body.graphql()) && !hasQuery(body.fields())) {
			errors.add(body, CheckErrorCode.MISSING_GRAPHQL_QUERY);
		}
		if (kind == BodyKind.XML) {
			examineXmlRoot(body, errors);
		}
	}

	private static boolean hasQuery(List<Field> fields) {
		if (fields == null) {
			return false;
		}
		for (Field field : fields) {
			boolean text = field.type() == null || STRING_TYPE.equals(field.type());
			if (PlaceholderAndUrlRules.GRAPHQL_QUERY.equals(field.name()) && text) {
				return true;
			}
		}
		return false;
	}

	private static void examineXmlRoot(Body body, RuleErrors errors) {
		if (ARRAY_TYPE.equals(body.type())) {
			errors.add(body, TYPE, CheckErrorCode.INVALID_XML_ROOT);
			return;
		}
		List<Field> fields = body.fields();
		if (fields == null || fields.size() != 1) {
			errors.add(body, CheckErrorCode.INVALID_XML_ROOT);
			return;
		}
		Field root = fields.get(0);
		if (XmlFieldName.isAttributeOrText(root.name()) || ARRAY_TYPE.equals(root.type())) {
			errors.add(body, CheckErrorCode.INVALID_XML_ROOT);
		}
	}

}
