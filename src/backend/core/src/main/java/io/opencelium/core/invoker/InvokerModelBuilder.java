package io.opencelium.core.invoker;

import java.util.List;
import java.util.function.Function;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.Response;
import io.opencelium.common.invoker.TypedValue;
import io.opencelium.common.invoker.ValueFormat;
import io.opencelium.common.invoker.ValueType;

/**
 * The invoker model of an element tree whose structure is correct. A part that the file does not give is {@code null}
 * in the model, and a list element that the file gives without a child is an empty list. The tree must have passed the
 * examination of {@link InvokerStructure}: the builder trusts each attribute and each value.
 */
final class InvokerModelBuilder {

	private InvokerModelBuilder() {
	}

	/**
	 * @param root the root element of a file whose structure is correct
	 * @return the invoker model of the file
	 */
	static Invoker build(XmlElement root) {
		XmlElement operations = root.child("operations");
		return new Invoker(Integer.parseInt(root.attribute(InvokerFormat.VERSION_ATTRIBUTE)),
				text(root.child("name")), text(root.child("description")), text(root.child("hint")),
				text(root.child("license")), list(root.child("tags"), "tag", InvokerModelBuilder::text),
				list(root.child("config"), "item", InvokerModelBuilder::configItem), operations.attribute("test"),
				list(operations, "operation", InvokerModelBuilder::operation));
	}

	private static ConfigItem configItem(XmlElement item) {
		return new ConfigItem(item.attribute("name"), item.attribute("access"), flag(item, "required"), item.value());
	}

	private static Operation operation(XmlElement operation) {
		return new Operation(operation.attribute("id"), operation.attribute("name"),
				text(operation.child("description")), request(operation.child("request")),
				list(operation.child("responses"), "response", InvokerModelBuilder::response));
	}

	private static Request request(XmlElement request) {
		return new Request(request.attribute("method"), request.attribute("url"),
				list(request.child("params"), "param", InvokerModelBuilder::parameter),
				list(request.child("headers"), "header", InvokerModelBuilder::header),
				body(request.child("body")));
	}

	private static Parameter parameter(XmlElement param) {
		return new Parameter(param.attribute("name"), param.attribute("in"), param.attribute("type"),
				param.attribute("format"), flag(param, "required"), param.attribute("style"), flag(param, "explode"),
				items(param.child("items")), typedValue(param));
	}

	private static Header header(XmlElement header) {
		return new Header(header.attribute("name"), flag(header, "required"), header.value());
	}

	private static Body body(XmlElement body) {
		if (body == null) {
			return null;
		}
		return new Body(body.attribute("contentType"), body.attribute("type"), flag(body, "graphql"),
				fields(body), items(body.child("items")));
	}

	private static Field field(XmlElement field) {
		String index = field.attribute("index");
		return new Field(field.attribute("name"), index == null ? null : Integer.valueOf(index),
				field.attribute("type"), field.attribute("format"), flag(field, "required"), flag(field, "nullable"),
				fields(field), items(field.child("items")), typedValue(field));
	}

	private static Items items(XmlElement items) {
		if (items == null) {
			return null;
		}
		return new Items(items.attribute("type"), items.attribute("format"), flag(items, "nullable"), fields(items),
				items(items.child("items")));
	}

	private static Response response(XmlElement response) {
		List<XmlElement> conditions = response.children("errorIf");
		return new Response(response.attribute("status"), list(response.child("headers"), "header",
				InvokerModelBuilder::header), body(response.child("body")),
				conditions.isEmpty() ? null : conditions.stream().map(InvokerModelBuilder::errorCondition).toList());
	}

	private static ErrorCondition errorCondition(XmlElement condition) {
		return new ErrorCondition(condition.attribute("path"), flag(condition, "exists"),
				condition.attribute("equals"), condition.attribute("contains"));
	}

	/** The child fields as a list; {@code null} when there is none. */
	private static List<Field> fields(XmlElement parent) {
		List<XmlElement> fields = parent.children("field");
		return fields.isEmpty() ? null : fields.stream().map(InvokerModelBuilder::field).toList();
	}

	/** The default value in the JSON type of the type; {@code null} when the element has none. */
	private static Object typedValue(XmlElement element) {
		String text = element.value();
		if (text == null) {
			return null;
		}
		ValueType type = ValueType.of(element.attribute(InvokerFormat.TYPE_ATTRIBUTE)).orElse(null);
		ValueFormat format = ValueFormat.of(element.attribute(InvokerFormat.FORMAT_ATTRIBUTE)).orElse(null);
		return new TypedValue(type, format, text).value();
	}

	private static String text(XmlElement element) {
		return element == null ? null : element.text();
	}

	private static Boolean flag(XmlElement element, String attribute) {
		String value = element.attribute(attribute);
		return value == null ? null : Boolean.valueOf(value);
	}

	/** The child elements with the name as a list; {@code null} when the list element is not in the file. */
	private static <T> List<T> list(XmlElement listElement, String childName, Function<XmlElement, T> model) {
		return listElement == null ? null : listElement.children(childName).stream().map(model).toList();
	}

}
