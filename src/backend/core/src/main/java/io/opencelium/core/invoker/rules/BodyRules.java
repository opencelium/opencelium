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

/**
 * The rules of the body of a request and of a response as a whole, in an operation and in an authentication step. The
 * media type of the body, {@code contentType}, gives its kind, as {@link BodyKind} defines it:
 * <ul>
 * <li>A media type that is no type and subtype, that has a wildcard, or that has a control character, also in a
 * parameter, is an error, and the body has no other error: without a kind, no rule of a kind and no rule of the fields
 * can examine it. The media type becomes the header {@code Content-Type} of a request, and a line break in it would
 * start another header. So the media type of a request has only characters that a header can have, as
 * {@link RequestHeaders} defines them.</li>
 * <li>A text or binary body has no type, no fields and no items: it has 1 error at the body, whichever of them it has.
 * The rules of the fields do not examine such a body.</li>
 * <li>Only a JSON body has the attribute {@code graphql}, with the value {@code true} or {@code false}. A GraphQL body
 * has the top-level field {@code query}, a text: the type {@code string} or no type.</li>
 * <li>An XML body is an object with exactly 1 top-level field, the root element. The root element is no attribute, no
 * {@code #text} and no array. A body of the type {@code array} has the error at its type, and no other error of the
 * root. The root element without a name has no error here: the rules of the fields report it.</li>
 * </ul>
 * The rules of the fields, as {@link FieldRules} defines them, also examine the {@code type} and the {@code items} of
 * the body.
 */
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
	 * @param body the body of a request
	 * @return the kind of the body; empty when its media type is not correct or has a character that a header cannot have
	 */
	static Optional<BodyKind> kindOfRequest(Body body) {
		return RequestHeaders.isValue(body.contentType()) ? BodyKind.of(body.contentType()) : Optional.empty();
	}

	/**
	 * @param body  the body of a request or of a response
	 * @param found the kind of the body; empty when its media type is not correct
	 */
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

	/** @return {@code true} when a top-level field has the name {@code query} and a text as its type */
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
