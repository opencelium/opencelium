package io.opencelium.core.invoker.check;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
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
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.Response;
import io.opencelium.common.invoker.TypedValue;
import io.opencelium.common.invoker.ValueFormat;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.model.LocatedInvoker;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The invoker model of an element tree whose structure is correct, with the element that each record of the model
 * comes from. A part that the file does not give is {@code null} in the model, and a list element that the file gives
 * without a child is an empty list. An authentication step is an operation of the model, in the list
 * {@code authentication}, and it has no pagination, because the structure check refuses one there. The tree must
 * have passed the examination of {@link InvokerStructure}: the builder trusts each attribute and each value.
 * <p>
 * A builder makes 1 model: it keeps the origins of the records that it has made.
 */
final class InvokerModelBuilder {

	/** The element of each record of the model and of the element {@code operations}, found by identity. */
	private final Map<Object, XmlElement> origins = new IdentityHashMap<>();

	private InvokerModelBuilder() {
	}

	/**
	 * @param root the root element of a file whose structure is correct
	 * @return the invoker model of the file with the origin of each of its records
	 */
	static LocatedInvoker build(XmlElement root) {
		InvokerModelBuilder builder = new InvokerModelBuilder();
		Invoker invoker = builder.invoker(root);
		return new LocatedInvoker(invoker, builder.origins);
	}

	private Invoker invoker(XmlElement root) {
		XmlElement operations = root.child("operations");
		origin(LocatedInvoker.OPERATIONS, operations);
		return origin(new Invoker(Integer.parseInt(root.attribute(InvokerFormat.VERSION_ATTRIBUTE)),
				text(root.child("name")), text(root.child("description")), text(root.child("hint")),
				text(root.child("license")), list(root.child("tags"), "tag", InvokerModelBuilder::text),
				list(root.child("config"), "item", this::configItem),
				list(root.child("authentication"), "operation", this::operation), operations.attribute("test"),
				list(operations, "operation", this::operation)), root);
	}

	private ConfigItem configItem(XmlElement item) {
		return origin(new ConfigItem(item.attribute("name"), item.attribute("access"), flag(item, "required"),
				item.attribute("encode"), lifetime(item), item.value()), item);
	}

	private Operation operation(XmlElement operation) {
		return origin(new Operation(operation.attribute("id"), operation.attribute("name"),
				text(operation.child("description")), request(operation.child("request")),
				pagination(operation.child("pagination")),
				list(operation.child("responses"), "response", this::response)), operation);
	}

	private Pagination pagination(XmlElement pagination) {
		if (pagination == null) {
			return null;
		}
		return origin(new Pagination(pagination.attribute("kind"), pagination.attribute("param"),
				pagination.attribute("header"), pagination.attribute("field"), pagination.attribute("next"),
				pagination.attribute("items"), pagination.attribute("total"), pagination.attribute("more")),
				pagination);
	}

	private Request request(XmlElement request) {
		return origin(new Request(request.attribute("method"), request.attribute("url"),
				list(request.child("params"), "param", this::parameter),
				list(request.child("headers"), "header", this::header), body(request.child("body"))), request);
	}

	private Parameter parameter(XmlElement param) {
		return origin(new Parameter(param.attribute("name"), param.attribute("in"), param.attribute("type"),
				param.attribute("format"), flag(param, "required"), param.attribute("style"), flag(param, "explode"),
				items(param.child("items")), typedValue(param)), param);
	}

	private Header header(XmlElement header) {
		return origin(new Header(header.attribute("name"), flag(header, "required"), header.value()), header);
	}

	private Body body(XmlElement body) {
		if (body == null) {
			return null;
		}
		return origin(new Body(body.attribute("contentType"), body.attribute("type"), flag(body, "graphql"),
				fields(body), items(body.child("items"))), body);
	}

	private Field field(XmlElement field) {
		String index = field.attribute("index");
		return origin(new Field(field.attribute("name"), index == null ? null : Integer.valueOf(index),
				field.attribute("type"), field.attribute("format"), flag(field, "required"), flag(field, "nullable"),
				fields(field), items(field.child("items")), typedValue(field)), field);
	}

	private Items items(XmlElement items) {
		if (items == null) {
			return null;
		}
		return origin(new Items(items.attribute("type"), items.attribute("format"), flag(items, "nullable"),
				fields(items), items(items.child("items"))), items);
	}

	private Response response(XmlElement response) {
		List<XmlElement> conditions = response.children("errorIf");
		return origin(new Response(response.attribute("status"),
				list(response.child("headers"), "header", this::header), body(response.child("body")),
				conditions.isEmpty() ? null : conditions.stream().map(this::errorCondition).toList()), response);
	}

	private ErrorCondition errorCondition(XmlElement condition) {
		return origin(new ErrorCondition(condition.attribute("path"), flag(condition, "exists"),
				condition.attribute("equals"), condition.attribute("contains")), condition);
	}

	/** The child fields as a list; {@code null} when there is none. */
	private List<Field> fields(XmlElement parent) {
		List<XmlElement> fields = parent.children("field");
		return fields.isEmpty() ? null : fields.stream().map(this::field).toList();
	}

	/** Notes the element of a part of the model, so that a rule can name the part and the check find its line. */
	private <T> T origin(T part, XmlElement element) {
		origins.put(part, element);
		return part;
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

	/**
	 * The lifetime of an item: a whole number of seconds as an {@link Integer}, else the text of the file, for example
	 * a step reference. It is {@code null} when the item has none.
	 */
	private static Object lifetime(XmlElement item) {
		String text = item.attribute("lifetime");
		if (text == null) {
			return null;
		}
		return InvokerStructure.isInt32(text) ? Integer.valueOf(text) : text;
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
