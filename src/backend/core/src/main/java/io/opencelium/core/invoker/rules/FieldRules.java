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

/**
 * The rules of the fields and of the {@code items} of a body, also of the child fields and of the {@code items} below
 * them, in an operation and in an authentication step. A body with a text or binary media type, or with a media type
 * that is not correct, has no field rule: the rules of the body, as {@link BodyRules} defines them, report it. A part
 * is the body, a field or an {@code items}:
 * <ul>
 * <li>Only an object or an array has child fields. A body without a type is an object, and a field or an
 * {@code items} without a type is a text.</li>
 * <li>Only an array has {@code items}, and an array always has {@code items}, also when it has indexed fields.</li>
 * <li>Only an array has indexed fields, and each field of an array is an indexed field. The indexes of the indexed
 * fields of 1 array start at 0 and have no gap and no repeat, in any order: an index that is not less than the number
 * of the indexed fields, or that an earlier indexed field of the array has, is an error.</li>
 * <li>A field has a name. Outside an XML body, an indexed field of an array has no name, because the index is in its
 * place. An indexed field outside an array has the error of its index, and the error of its name only when it has no
 * name. In an XML body, each field has a name, also an indexed field and the root element.</li>
 * <li>In an XML body, the name is a name as {@link XmlFieldName} defines it, and an attribute and {@code #text} have a
 * simple type: string, integer, number or boolean. Outside an XML body, such names are plain names.</li>
 * <li>Only a field of a multipart body, also a child field and {@code items}, has the format {@code binary}.</li>
 * </ul>
 * 2 defects of 1 part are 2 errors. An error of an attribute names the attribute, and an error of a part as a whole
 * names the part. The nesting of the model is at most as deep as the parser lets the file be, so the walk may recurse.
 */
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

	/**
	 * @param body the body of a request or of a response
	 * @param kind the kind of the body; empty when its media type is not correct
	 */
	private static void examine(Body body, Optional<BodyKind> kind, RuleErrors errors) {
		if (kind.isEmpty() || kind.get() == BodyKind.TEXT) {
			return;
		}
		Walk walk = new Walk(errors, kind.get() == BodyKind.XML, kind.get() == BodyKind.MULTIPART);
		walk.part(body, body.type(), true, body.fields(), body.items());
	}

	/** The walk through the parts of 1 body: the collector that gets the errors and the kind of the body. */
	private static final class Walk {

		private final RuleErrors errors;

		private final boolean xml;

		private final boolean multipart;

		Walk(RuleErrors errors, boolean xml, boolean multipart) {
			this.errors = errors;
			this.xml = xml;
			this.multipart = multipart;
		}

		/**
		 * The rules of the shape of a part and the walk to its child fields and its {@code items}.
		 *
		 * @param untypedIsObject {@code true} for a body, whose missing type is {@code object}; a field or an
		 *                        {@code items} without a type is a text
		 */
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

		/** The indexes of the indexed fields of 1 array: from 0, without a gap and without a repeat. */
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

		/** Only a multipart body has files, so only there a field or an {@code items} has the format binary. */
		private void binary(Object part, String format) {
			if (!multipart && ValueFormat.BINARY.formatName().equals(format)) {
				errors.add(part, FORMAT, CheckErrorCode.BINARY_NOT_ALLOWED);
			}
		}

	}

}
