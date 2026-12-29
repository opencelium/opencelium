package io.opencelium.core.invoker.rules;

import java.util.BitSet;
import java.util.List;
import java.util.Optional;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.BodyKind;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Response;
import io.opencelium.common.invoker.ValueFormat;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.model.CheckErrorCode;

final class FieldRules implements RuleSet {

	private static final String NAME = "name";

	private static final String TYPE = "type";

	private static final String FORMAT = "format";

	private static final String ARRAY_TYPE = ValueType.ARRAY.typeName();

	private static final String OBJECT_TYPE = ValueType.OBJECT.typeName();

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		for (Operation operation : OperationsAndSteps.of(invoker)) {
			Body sent = operation.request().schema();
			if (sent != null) {
				examine(sent, BodyRules.kindOfRequest(sent), errors);
			}
			for (Response response : operation.responses()) {
				Body received = response.schema();
				if (received != null) {
					examine(received, BodyKind.of(received.contentType()), errors);
				}
			}
		}
	}

	private static void examine(Body body, Optional<BodyKind> kind, RuleErrors errors) {
		if (kind.isEmpty() || kind.get() == BodyKind.TEXT) {
			return;
		}
		Walk walk = new Walk(errors, kind.get() == BodyKind.XML, kind.get() == BodyKind.MULTIPART);
		walk.part(body, body.type(), true, body.fields(), body.items());
	}

	private static final class Walk {

		private final RuleErrors errors;

		private final boolean xml;

		private final boolean multipart;

		Walk(RuleErrors errors, boolean xml, boolean multipart) {
			this.errors = errors;
			this.xml = xml;
			this.multipart = multipart;
		}

		void part(Object part, String type, boolean untypedIsObject, List<Field> fields, Items items) {
			boolean array = ARRAY_TYPE.equals(type);
			boolean object = OBJECT_TYPE.equals(type) || type == null && untypedIsObject;
			if (!array && !object && fields != null) {
				errors.add(part, CheckErrorCode.FIELDS_NOT_ALLOWED);
			}
			if (!array && items != null) {
				errors.add(part, CheckErrorCode.ITEMS_NOT_ALLOWED);
			}
			if (array && items == null) {
				errors.add(part, CheckErrorCode.MISSING_ITEMS);
			}
			if (fields != null) {
				if (array) {
					indexes(fields);
				}
				for (Field field : fields) {
					field(field, array);
				}
			}
			if (items != null) {
				binary(items, items.format());
				part(items, items.type(), false, items.fields(), items.items());
			}
		}

		private void indexes(List<Field> fields) {
			int count = 0;
			for (Field field : fields) {
				if (field.index() != null) {
					count++;
				}
			}
			BitSet seen = new BitSet(count);
			for (Field field : fields) {
				Integer index = field.index();
				if (index == null) {
					continue;
				}
				// Without the test against the count, the index 2,147,483,647 of a file would make the BitSet 256 MB
				// large.
				if (index >= count || seen.get(index)) {
					errors.add(field, InvokerFormat.INDEX_ATTRIBUTE, CheckErrorCode.INVALID_INDEX);
				}
				else {
					seen.set(index);
				}
			}
		}

		private void field(Field field, boolean inArray) {
			boolean indexed = field.index() != null;
			if (indexed && !inArray) {
				errors.add(field, InvokerFormat.INDEX_ATTRIBUTE, CheckErrorCode.INDEXED_FIELD_NOT_ALLOWED);
			}
			if (inArray && !indexed) {
				errors.add(field, CheckErrorCode.MISSING_INDEX);
			}
			if (inArray && indexed && field.name() != null && !xml) {
				errors.add(field, NAME, CheckErrorCode.NAME_WITH_INDEX_NOT_ALLOWED);
			}
			if (field.name() == null) {
				if (xml || !inArray) {
					errors.add(field, CheckErrorCode.MISSING_NAME);
				}
			}
			else if (xml && !XmlFieldName.isValid(field.name())) {
				errors.add(field, NAME, CheckErrorCode.INVALID_XML_NAME);
			}
			boolean simple = !OBJECT_TYPE.equals(field.type()) && !ARRAY_TYPE.equals(field.type());
			if (xml && XmlFieldName.isAttributeOrText(field.name()) && !simple) {
				errors.add(field, TYPE, CheckErrorCode.XML_VALUE_NOT_SIMPLE);
			}
			binary(field, field.format());
			part(field, field.type(), false, field.fields(), field.items());
		}

		private void binary(Object part, String format) {
			if (!multipart && ValueFormat.BINARY.formatName().equals(format)) {
				errors.add(part, FORMAT, CheckErrorCode.BINARY_NOT_ALLOWED);
			}
		}

	}

}
