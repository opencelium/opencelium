package io.opencelium.core.testsupport.fixture;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/// Old template files with invented names and values. In OpenCelium 5, 1 container holds each step, and each method
/// names its connector. In OpenCelium 4, the steps are in the containers of 2 connectors, and a method names none.
public final class OldTemplateFiles {

	public static final String NAME = "Tickets to CMDB";

	public static final String DESCRIPTION = "Makes a CI for each open ticket.";

	public static final int DESK = 7;

	public static final int CMDB = 9;

	/// The script of a field binding that only copies the value of its first reference.
	public static final String COPY = "RESULT_VAR = VAR_0;";

	/// The container of OpenCelium 5 is no connector.
	private static final int NO_CONNECTOR = -1;

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private OldTemplateFiles() {
	}

	public static ObjectNode correct() {
		return withSteps(method("0", "tickets.read"), condition("1"), cmdbMethod("1_0", "cmdb.objects.create"),
				loop("2"), method("2_0", "tickets.read"), httpRequest("2_1", "notify"));
	}

	public static ObjectNode withSteps(ObjectNode... steps) {
		ObjectNode file = file("5.3.1", container(NO_CONNECTOR, null, steps));
		((ObjectNode) file.get("connection")).putNull("toConnector");
		return file;
	}

	public static ObjectNode withFromAndTo(ObjectNode from, ObjectNode to) {
		ObjectNode file = file("4.8", from);
		((ObjectNode) file.get("connection")).set("toConnector", to);
		return file;
	}

	public static ObjectNode container(int connectorId, @Nullable String invoker, ObjectNode... steps) {
		ObjectNode container = connector(connectorId);
		if (invoker == null) {
			container.putNull("invoker");
		}
		else {
			container.putObject("invoker").put("name", invoker);
		}
		ArrayNode methods = container.putArray("methods");
		ArrayNode operators = container.putArray("operators");
		for (ObjectNode step : steps) {
			(step.has("type") ? operators : methods).add(step);
		}
		return container;
	}

	public static ObjectNode method(String index, String name) {
		return methodWith(index, name, "CONNECTOR", "{url}/tickets", connectorOfAMethod(DESK, "Service Desk"));
	}

	public static ObjectNode cmdbMethod(String index, String name) {
		return methodWith(index, name, "CONNECTOR", "{url}/objects", connectorOfAMethod(CMDB, "CMDB"));
	}

	public static ObjectNode httpRequest(String index, String name) {
		return methodWith(index, name, "HTTP_REQUEST", "https://api.example.com/messages", null);
	}

	public static ObjectNode webhook(String index, String name) {
		return methodWith(index, name, "WEBHOOK", "https://api.example.com/webhooks/4711", null);
	}

	/// Its connector is the one of its container.
	public static ObjectNode methodOfOpenCelium4(String index, String name) {
		ObjectNode method = method(index, name);
		method.remove("connector");
		method.remove("methodType");
		return method;
	}

	public static ObjectNode condition(String index) {
		return condition(index, "{%#FFCFB5.(response).body.$.state%} = 'open'");
	}

	public static ObjectNode condition(String index, String expression) {
		return object("""
				{ "index": "%s", "type": "if", "dataAggregator": 0 }
				""".formatted(index)).put("expression", expression);
	}

	public static ObjectNode loop(String index) {
		return object("""
				{ "index": "%s", "type": "loop", "iterator": "i", "dataAggregator": 0,
				  "expression": "for #FFCFB5.(response).body.$.result[]" }
				""".formatted(index));
	}

	/// A reference in the LOOP can use the letter as an index.
	public static ObjectNode loopOver(String index, String letter, String reference) {
		return loop(index).put("iterator", letter).put("expression", "for " + reference);
	}

	public static ObjectNode loopOverFields(String index, String letter, String reference) {
		return loop(index).put("iterator", letter).put("expression", "forin " + reference);
	}

	/// The old engine reads only a reference in braces here.
	public static ObjectNode loopOverParts(String index, String letter, String reference, String separator) {
		return loop(index).put("iterator", letter).put("expression", reference + " SplitString '" + separator + "'");
	}

	/// Changes the step, as each `with` operation with a step does.
	public static ObjectNode withEndpoint(ObjectNode step, String endpoint) {
		requestOf(step).put("endpoint", endpoint);
		return step;
	}

	public static ObjectNode withHeader(ObjectNode step, String json) {
		requestOf(step).set("header", JSON.readTree(json));
		return step;
	}

	public static ObjectNode withFields(ObjectNode step, String json) {
		((ObjectNode) requestOf(step).get("body")).set("fields", JSON.readTree(json));
		return step;
	}

	public static ObjectNode withoutABody(ObjectNode step) {
		requestOf(step).putNull("body");
		return step;
	}

	public static ObjectNode withXmlBody(ObjectNode step) {
		((ObjectNode) requestOf(step).get("body")).put("format", "xml");
		return step;
	}

	public static ObjectNode withXmlResponse(ObjectNode step) {
		((ObjectNode) step.at("/response/success/body")).put("format", "xml");
		return step;
	}

	/// 1 field binding fills each field, so each field gets a script with the same old code.
	public static ObjectNode withAScriptForManyFields(int fields, String script) {
		return withManyTargets(fields, fieldBinding("#9EC798", "body.$.limit", script));
	}

	/// `binding` fills the field `limit` of the method `#9EC798`, and the other fields too.
	public static ObjectNode withManyTargets(int fields, ObjectNode binding) {
		ObjectNode method = method("1", "objects.make").put("color", "#9EC798");
		for (int i = 0; i < fields; i++) {
			((ObjectNode) method.at("/request/body/fields")).put("f" + i, 5);
			((ArrayNode) binding.get("to")).addObject()
				.put("color", "#9EC798")
				.put("type", "request")
				.put("field", "body.$.f" + i);
		}
		return withFieldBindings(withSteps(method("0", "tickets.read").put("color", "#FFCFB5"), method), binding);
	}

	/// Changes the file.
	public static ObjectNode withFieldBindings(ObjectNode file, ObjectNode... bindings) {
		ArrayNode all = (ArrayNode) file.at("/connection/fieldBinding");
		for (ObjectNode binding : bindings) {
			all.add(binding);
		}
		return file;
	}

	/// The script of this binding only copies the value of its reference.
	public static ObjectNode fieldBinding(String color, String field) {
		return fieldBinding(color, field, COPY);
	}

	public static ObjectNode fieldBinding(String color, String field, String script) {
		return fieldBindingFrom(List.of("#FFCFB5.(response).body.$.result[0].id"), color, field, script);
	}

	/// An old file has each reference 2 times: in `from`, and as a variable of the script. Without a script, it has no
	/// variable.
	public static ObjectNode fieldBindingFrom(List<String> references, String color, String field,
			@Nullable String script) {
		ObjectNode binding = object("""
				{ "from": [], "to": [ { "type": "request" } ],
				  "enhancement": { "name": "Old name", "description": "Old text", "language": "js",
				    "simpleCode": null } }
				""");
		references.forEach(reference -> ((ArrayNode) binding.get("from")).addObject()
			.put("color", reference.substring(0, reference.indexOf(".(")))
			.put("type", reference.substring(reference.indexOf(".(") + 2, reference.indexOf(").")))
			.put("field", reference.substring(reference.indexOf(").") + 2)));
		((ObjectNode) binding.at("/to/0")).put("color", color).put("field", field);
		String variables = IntStream.range(0, references.size())
			.mapToObj(i -> "\n//var VAR_" + i + " = " + references.get(i) + ";")
			.collect(Collectors.joining("", "//var RESULT_VAR = " + color + ".(request)." + field + ";", ""));
		enhancementOf(binding).put("expertCode", script)
			.put("expertVar", script == null ? null : variables);
		return binding;
	}

	/// The lines for the variables of the script. The old engine reads them, and not the references of `from`.
	public static ObjectNode withVariables(ObjectNode binding, @Nullable String variables) {
		enhancementOf(binding).put("expertVar", variables);
		return binding;
	}

	/// An old file has for example `js`, `python2`, `python3` or `ruby`.
	public static ObjectNode withLanguage(ObjectNode binding, @Nullable String language) {
		enhancementOf(binding).put("language", language);
		return binding;
	}

	private static ObjectNode enhancementOf(ObjectNode binding) {
		return (ObjectNode) binding.get("enhancement");
	}

	private static ObjectNode requestOf(ObjectNode step) {
		return (ObjectNode) step.get("request");
	}

	private static ObjectNode file(String version, ObjectNode fromConnector) {
		ObjectNode file = object("""
				{ "templateId": "5f2c", "name": "%s", "description": "%s", "version": "%s", "link": "/template/5f2c",
				  "license": "free",
				  "connection": { "connectionId": 42, "title": "Title of the connection", "description": "Old text",
				    "fieldBinding": [],
				    "ui": { "flowcharts": [ { "flowId": "0", "x": 80, "y": 120 } ] } } }
				""".formatted(NAME, DESCRIPTION, version));
		((ObjectNode) file.get("connection")).set("fromConnector", fromConnector);
		return file;
	}

	private static ObjectNode connector(int connectorId) {
		return JSON.createObjectNode().put("connectorId", connectorId).put("title", "Old title");
	}

	/// Its invoker is a text, and the invoker of a container is an object.
	private static ObjectNode connectorOfAMethod(int connectorId, String invoker) {
		return connector(connectorId).put("invoker", invoker);
	}

	private static ObjectNode methodWith(String index, String name, String type, String endpoint,
			@Nullable ObjectNode connector) {
		ObjectNode method = object("""
				{ "index": "%s", "name": "%s", "color": "#%06X", "label": null, "methodType": "%s",
				  "dataAggregator": null,
				  "request": { "method": "GET", "endpoint": "%s", "header": { "Accept": "application/json" },
				    "body": { "type": "object", "format": "json", "data": "raw", "fields": { "limit": 50 } } },
				  "response": {
				    "success": { "status": "200", "header": { "Server": "sample" },
				      "body": { "type": "object", "format": "json", "data": "raw", "fields": { "id": "4711" } } },
				    "fail": { "status": "500", "header": {},
				      "body": { "type": "object", "format": "json", "data": "raw", "fields": {} } } } }
				""".formatted(index, name, (index + name).hashCode() & 0xFFFFFF, type, endpoint));
		method.set("connector", connector);
		return method;
	}

	private static ObjectNode object(String json) {
		return (ObjectNode) JSON.readTree(json);
	}

}
