package io.opencelium.core.invoker.xml;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Objects;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.Response;
import io.opencelium.core.invoker.model.DefaultValueText;

/**
 * The XML form of an invoker model: the invoker file that a download gives. The file has equal content with the file
 * that gave the model, and the check reads it back to an equal model.
 * <p>
 * A part that is {@code null} in the model is no element and no attribute. An empty list is a list element without a
 * child, and a flag with the value {@code false} is an attribute with that value, so a file that gave an attribute with
 * its default value gets it back. The names of the elements and of the attributes are written here, and the elements
 * come in the order of the description of the format. An authentication step is an operation of the model, and it is
 * written as the same element; the element {@code operations} carries the attribute {@code test}.
 */
public final class InvokerXmlWriter {

	private final XmlOutput xml;

	private InvokerXmlWriter(XmlOutput xml) {
		this.xml = xml;
	}

	/**
	 * @param invoker the invoker model of a valid file
	 * @param out     the stream that gets the invoker file in UTF-8; the writer flushes it and does not close it
	 * @throws IOException when the stream refuses the bytes
	 */
	public static void write(Invoker invoker, OutputStream out) throws IOException {
		XmlOutput xml = new XmlOutput(out);
		xml.declaration();
		new InvokerXmlWriter(xml).invoker(invoker);
		xml.finish();
	}

	private void invoker(Invoker invoker) throws IOException {
		xml.start("invoker");
		xml.attribute("formatVersion", Integer.toString(invoker.formatVersion()));
		textElement("name", invoker.name());
		textElement("description", invoker.description());
		textElement("hint", invoker.hint());
		textElement("license", invoker.license());
		list("tags", invoker.tags(), tag -> textElement("tag", tag));
		list("config", invoker.config(), this::configItem);
		list("authentication", invoker.authentication(), this::operation);
		operations(invoker);
		xml.end();
	}

	private void operations(Invoker invoker) throws IOException {
		if (invoker.operations() == null) {
			return;
		}
		xml.start("operations");
		xml.attribute("test", invoker.test());
		for (Operation operation : invoker.operations()) {
			operation(operation);
		}
		xml.end();
	}

	private void configItem(ConfigItem item) throws IOException {
		xml.start("item");
		xml.attribute("name", item.name());
		xml.attribute("access", item.access());
		xml.attribute("required", Objects.toString(item.required(), null));
		xml.attribute("encode", item.encode());
		xml.attribute("lifetime", Objects.toString(item.lifetime(), null));
		xml.text(item.value());
		xml.end();
	}

	private void operation(Operation operation) throws IOException {
		xml.start("operation");
		xml.attribute("id", operation.id());
		xml.attribute("name", operation.name());
		textElement("description", operation.description());
		request(operation.request());
		pagination(operation.pagination());
		list("responses", operation.responses(), this::response);
		xml.end();
	}

	private void pagination(Pagination pagination) throws IOException {
		if (pagination == null) {
			return;
		}
		xml.start("pagination");
		xml.attribute("kind", pagination.kind());
		xml.attribute("param", pagination.param());
		xml.attribute("header", pagination.header());
		xml.attribute("field", pagination.field());
		xml.attribute("next", pagination.next());
		xml.attribute("items", pagination.items());
		xml.attribute("total", pagination.total());
		xml.attribute("more", pagination.more());
		xml.end();
	}

	private void request(Request request) throws IOException {
		if (request == null) {
			return;
		}
		xml.start("request");
		xml.attribute("method", request.method());
		xml.attribute("url", request.url());
		list("params", request.params(), this::param);
		list("headers", request.headers(), this::header);
		body(request.schema());
		xml.end();
	}

	private void param(Parameter param) throws IOException {
		xml.start("param");
		xml.attribute("name", param.name());
		xml.attribute("in", param.in());
		xml.attribute("type", param.type());
		xml.attribute("format", param.format());
		xml.attribute("required", Objects.toString(param.required(), null));
		xml.attribute("style", param.style());
		xml.attribute("explode", Objects.toString(param.explode(), null));
		xml.text(DefaultValueText.of(param.value()));
		items(param.items());
		xml.end();
	}

	private void header(Header header) throws IOException {
		xml.start("header");
		xml.attribute("name", header.name());
		xml.attribute("required", Objects.toString(header.required(), null));
		xml.text(header.value());
		xml.end();
	}

	private void body(Body body) throws IOException {
		if (body == null) {
			return;
		}
		xml.start("body");
		xml.attribute("contentType", body.contentType());
		xml.attribute("type", body.type());
		xml.attribute("graphql", Objects.toString(body.graphql(), null));
		fields(body.fields());
		items(body.items());
		xml.end();
	}

	private void fields(List<Field> fields) throws IOException {
		if (fields == null) {
			return;
		}
		for (Field field : fields) {
			field(field);
		}
	}

	private void field(Field field) throws IOException {
		xml.start("field");
		xml.attribute("name", field.name());
		xml.attribute("index", Objects.toString(field.index(), null));
		xml.attribute("type", field.type());
		xml.attribute("format", field.format());
		xml.attribute("required", Objects.toString(field.required(), null));
		xml.attribute("nullable", Objects.toString(field.nullable(), null));
		xml.text(DefaultValueText.of(field.value()));
		fields(field.fields());
		items(field.items());
		xml.end();
	}

	private void items(Items items) throws IOException {
		if (items == null) {
			return;
		}
		xml.start("items");
		xml.attribute("type", items.type());
		xml.attribute("format", items.format());
		xml.attribute("nullable", Objects.toString(items.nullable(), null));
		fields(items.fields());
		items(items.items());
		xml.end();
	}

	private void response(Response response) throws IOException {
		xml.start("response");
		xml.attribute("status", response.status());
		list("headers", response.headers(), this::header);
		body(response.schema());
		if (response.errorIfs() != null) {
			for (ErrorCondition condition : response.errorIfs()) {
				errorCondition(condition);
			}
		}
		xml.end();
	}

	private void errorCondition(ErrorCondition condition) throws IOException {
		xml.start("errorIf");
		xml.attribute("path", condition.path());
		xml.attribute("exists", Objects.toString(condition.exists(), null));
		xml.attribute("equals", condition.equals());
		xml.attribute("contains", condition.contains());
		xml.end();
	}

	/** An element with only a text; no element when the model has no text. */
	private void textElement(String name, String text) throws IOException {
		if (text == null) {
			return;
		}
		xml.start(name);
		xml.text(text);
		xml.end();
	}

	/** A list element with 1 child element for each part; no element when the model has no list. */
	private <T> void list(String name, List<T> parts, Part<T> part) throws IOException {
		if (parts == null) {
			return;
		}
		xml.start(name);
		for (T each : parts) {
			part.write(each);
		}
		xml.end();
	}

	/** The write of 1 part of a list. */
	@FunctionalInterface
	private interface Part<T> {

		void write(T part) throws IOException;

	}

}
