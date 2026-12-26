package io.opencelium.core.invoker.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.bson.Document;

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
import io.opencelium.common.invoker.TypedValue;
import io.opencelium.common.invoker.ValueFormat;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.invoker.model.DefaultValueText;

/**
 * The stored form of an invoker model: the parts of the invoker as 1 document, and the model again from that document.
 * It also reads the summary of an invoker for the list from a few of these fields, without the model. The fields of the
 * document have the names of the JSON form, and each default value is kept as its text, so that a decimal keeps each
 * digit and its scale, also beyond the 34 digits of a BSON decimal. The document holds only texts, whole numbers,
 * flags, lists and documents, and no Java class name, so that a rename of a class of the model does not break a stored
 * invoker. A flag with the value {@code false} and an empty list stay apart from a part that the model does not have: a
 * part that the model does not have is no field.
 * <p>
 * Each field name is written here, and not read from the model, so that a rename of a component of the model changes
 * no stored invoker. A new part of the model needs a line in both directions.
 */
final class InvokerStorageMapping {

	private static final String FORMAT_VERSION = "formatVersion";

	private static final String NAME = "name";

	private static final String DESCRIPTION = "description";

	private static final String HINT = "hint";

	private static final String LICENSE = "license";

	private static final String TAGS = "tags";

	private static final String CONFIG = "config";

	private static final String AUTHENTICATION = "authentication";

	private static final String TEST = "test";

	private static final String OPERATIONS = "operations";

	private static final String ACCESS = "access";

	private static final String REQUIRED = "required";

	private static final String ENCODE = "encode";

	private static final String LIFETIME = "lifetime";

	private static final String VALUE = "value";

	private static final String ID = "id";

	private static final String REQUEST = "request";

	private static final String PAGINATION = "pagination";

	private static final String RESPONSES = "responses";

	private static final String METHOD = "method";

	private static final String URL = "url";

	private static final String PARAMS = "params";

	private static final String HEADERS = "headers";

	private static final String SCHEMA = "schema";

	private static final String STATUS = "status";

	private static final String ERROR_IFS = "errorIfs";

	private static final String CONTENT_TYPE = "contentType";

	private static final String TYPE = "type";

	private static final String GRAPHQL = "graphql";

	private static final String FIELDS = "fields";

	private static final String ITEMS = "items";

	private static final String INDEX = "index";

	private static final String FORMAT = "format";

	private static final String NULLABLE = "nullable";

	private static final String PATH = "path";

	private static final String EXISTS = "exists";

	private static final String EQUALS = "equals";

	private static final String CONTAINS = "contains";

	private static final String KIND = "kind";

	private static final String PARAM = "param";

	private static final String HEADER = "header";

	private static final String FIELD = "field";

	private static final String NEXT = "next";

	private static final String TOTAL = "total";

	private static final String MORE = "more";

	private static final String IN = "in";

	private static final String STYLE = "style";

	private static final String EXPLODE = "explode";

	private InvokerStorageMapping() {
	}

	/**
	 * @param invoker the invoker model of a valid file
	 * @return the document of the parts of the invoker, with the invoker name of the model
	 */
	static Document toDocument(Invoker invoker) {
		return toDocument(invoker, invoker.name());
	}

	/**
	 * @param invoker the invoker model of a valid file
	 * @param name    the invoker name to store in place of the name of the model, for an invoker that core names with a
	 *                number
	 * @return the document of the parts of the invoker, with the given invoker name
	 */
	static Document toDocument(Invoker invoker, String name) {
		return new Fields().put(FORMAT_VERSION, invoker.formatVersion())
			.put(NAME, name)
			.put(DESCRIPTION, invoker.description())
			.put(HINT, invoker.hint())
			.put(LICENSE, invoker.license())
			.put(TAGS, invoker.tags())
			.put(CONFIG, each(invoker.config(), InvokerStorageMapping::configItem))
			.put(AUTHENTICATION, each(invoker.authentication(), InvokerStorageMapping::operation))
			.put(TEST, invoker.test())
			.put(OPERATIONS, each(invoker.operations(), InvokerStorageMapping::operation))
			.document();
	}

	/**
	 * @param document a document that {@link #toDocument(Invoker)} gave, as the database gives it back
	 * @return the invoker model of the document
	 */
	static Invoker toInvoker(Document document) {
		Stored stored = new Stored(document);
		return new Invoker(stored.integer(FORMAT_VERSION), stored.text(NAME), stored.text(DESCRIPTION),
				stored.text(HINT), stored.text(LICENSE), stored.texts(TAGS),
				stored.list(CONFIG, InvokerStorageMapping::configItem),
				stored.list(AUTHENTICATION, InvokerStorageMapping::operation), stored.text(TEST),
				stored.list(OPERATIONS, InvokerStorageMapping::operation));
	}

	/**
	 * The stored fields that {@link #toSummary} reads as they are: the invoker name, the owner and the ACL entries.
	 *
	 * @return the names, for a read of a few fields of an invoker document
	 */
	static String[] summaryFields() {
		return new String[] { InvokerDocument.NAME, InvokerDocument.OWNER, InvokerDocument.ACL };
	}

	/**
	 * The fields of a summary that the database calculates from the parts of the invoker, because an invoker can have a
	 * very long description, very many tags and very many operations: the start of the description, the first tags with
	 * the start of each, and the number of operations. An invoker without a description gets no such field. The
	 * description has 1 character more than the summary shows, so that {@link #toSummary} knows that the database cut
	 * it. The operations and the authentication steps are 2 lists, so the steps are never counted.
	 *
	 * @return the expression of the database for each field, by its path in the invoker document
	 */
	static Map<String, Document> calculatedSummaryFields() {
		String parts = InvokerDocument.INVOKER + ".";
		String description = "$" + parts + DESCRIPTION;
		Document isText = new Document("$eq", List.of(new Document("$type", description), "string"));
		Document firstTags = new Document("$slice", List.of(listOrEmpty(parts + TAGS), InvokerSummary.MAX_TAGS));
		return Map.of(parts + DESCRIPTION,
				new Document("$cond",
						List.of(isText, firstCharacters(description, InvokerSummary.MAX_DESCRIPTION_LENGTH + 1),
								"$$REMOVE")),
				parts + TAGS,
				new Document("$map",
						new Document("input", firstTags).append("in",
								firstCharacters("$$this", InvokerSummary.MAX_TAG_LENGTH))),
				parts + OPERATIONS, new Document("$size", listOrEmpty(parts + OPERATIONS)));
	}

	/** The expression for the first characters of a text; it counts code points and never cuts 1 in 2 parts. */
	private static Document firstCharacters(String text, int length) {
		return new Document("$substrCP", List.of(text, 0, length));
	}

	/** The expression for the stored list at the path, or an empty list without one. */
	private static Document listOrEmpty(String path) {
		return new Document("$cond", List.of(new Document("$isArray", "$" + path), "$" + path, List.of()));
	}

	/**
	 * @param fields a document with the fields of {@link #summaryFields()} and of {@link #calculatedSummaryFields()} as
	 *               the database gives them back, and the invoker key
	 * @return the summary of the invoker; a description that the database cut ends with {@code …}
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link StoredAclMapping#toRule} says
	 */
	static InvokerSummary toSummary(Document fields) {
		Stored parts = new Stored((Map<?, ?>) fields.get(InvokerDocument.INVOKER));
		return new InvokerSummary(fields.getString(InvokerDocument.ID), fields.getString(InvokerDocument.NAME),
				StoredAclMapping.toRule(fields), shortDescription(parts.text(DESCRIPTION)), parts.texts(TAGS),
				parts.integer(OPERATIONS));
	}

	private static String shortDescription(String description) {
		int length = InvokerSummary.MAX_DESCRIPTION_LENGTH;
		if (description == null || description.codePointCount(0, description.length()) <= length) {
			return description;
		}
		return description.substring(0, description.offsetByCodePoints(0, length)) + "…";
	}

	/**
	 * @return the path of the invoker name in the parts of the invoker, for a write of a new name that leaves the other
	 *         parts as they are: the read of an invoker gives the name of its parts
	 */
	static String nameField() {
		return InvokerDocument.INVOKER + "." + NAME;
	}

	/**
	 * @return the path of the stored field that {@link #toConfig} reads: the config in the parts of the invoker, for a
	 *         read that leaves the operations and the authentication steps in the database
	 */
	static String configField() {
		return InvokerDocument.INVOKER + "." + CONFIG;
	}

	/**
	 * @return the paths of the name, the access and the required flag of each item of the config, for a read that leaves
	 *         the default values and the other texts of the items in the database too
	 */
	static String[] itemAccessFields() {
		String item = configField() + ".";
		return new String[] { item + NAME, item + ACCESS, item + REQUIRED };
	}

	/**
	 * @param fields a document with the field of {@link #configField()} or with the fields of {@link #itemAccessFields()},
	 *               as the database gives it back
	 * @return the items of the config in their stored order, with {@code null} for each field that the read left out; empty
	 *         when the document has no config
	 */
	static List<ConfigItem> toConfig(Document fields) {
		Stored parts = new Stored(fields.get(InvokerDocument.INVOKER) instanceof Map<?, ?> stored ? stored : Map.of());
		List<ConfigItem> config = parts.list(CONFIG, InvokerStorageMapping::configItem);
		return config == null ? List.of() : config;
	}

	/**
	 * The paths of the stored fields that {@link #toTestSource} reads: the revision number of the invoker document, and
	 * the config, the authentication steps, the ID of the test operation and the operations of the parts of the
	 * invoker. The operations are read to find the test operation, and {@link #toTestSource} keeps only that one.
	 *
	 * @return the paths, for a read of a few fields of an invoker document
	 */
	static String[] testSourceFields() {
		String parts = InvokerDocument.INVOKER + ".";
		return new String[] { InvokerDocument.REVISION, parts + CONFIG, parts + AUTHENTICATION, parts + TEST,
				parts + OPERATIONS };
	}

	/**
	 * @param fields a document with the fields of {@link #testSourceFields()} as the database gives them back
	 * @return the config, the authentication steps, the test operation and the revision number; the test operation is
	 *         {@code null} when the parts name no test operation or name an operation that the parts do not have
	 */
	static InvokerTestSource toTestSource(Document fields) {
		Stored parts = new Stored(fields.get(InvokerDocument.INVOKER) instanceof Map<?, ?> stored ? stored : Map.of());
		List<ConfigItem> config = parts.list(CONFIG, InvokerStorageMapping::configItem);
		List<Operation> authentication = parts.list(AUTHENTICATION, InvokerStorageMapping::operation);
		List<Operation> operations = parts.list(OPERATIONS, InvokerStorageMapping::operation);
		String testId = parts.text(TEST);
		Operation test = testId == null || operations == null ? null
				: operations.stream().filter(operation -> testId.equals(operation.id())).findFirst().orElse(null);
		return new InvokerTestSource(config == null ? List.of() : config,
				authentication == null ? List.of() : authentication, test,
				fields.get(InvokerDocument.REVISION, Number.class).longValue());
	}

	private static Document configItem(ConfigItem item) {
		return new Fields().put(NAME, item.name())
			.put(ACCESS, item.access())
			.put(REQUIRED, item.required())
			.put(ENCODE, item.encode())
			.put(LIFETIME, item.lifetime())
			.put(VALUE, item.value())
			.document();
	}

	private static ConfigItem configItem(Stored stored) {
		return new ConfigItem(stored.text(NAME), stored.text(ACCESS), stored.flag(REQUIRED), stored.text(ENCODE),
				stored.integerOrText(LIFETIME), stored.text(VALUE));
	}

	private static Document operation(Operation operation) {
		return new Fields().put(ID, operation.id())
			.put(NAME, operation.name())
			.put(DESCRIPTION, operation.description())
			.put(REQUEST, one(operation.request(), InvokerStorageMapping::request))
			.put(PAGINATION, one(operation.pagination(), InvokerStorageMapping::pagination))
			.put(RESPONSES, each(operation.responses(), InvokerStorageMapping::response))
			.document();
	}

	private static Operation operation(Stored stored) {
		return new Operation(stored.text(ID), stored.text(NAME), stored.text(DESCRIPTION),
				stored.object(REQUEST, InvokerStorageMapping::request),
				stored.object(PAGINATION, InvokerStorageMapping::pagination),
				stored.list(RESPONSES, InvokerStorageMapping::response));
	}

	private static Document request(Request request) {
		return new Fields().put(METHOD, request.method())
			.put(URL, request.url())
			.put(PARAMS, each(request.params(), InvokerStorageMapping::parameter))
			.put(HEADERS, each(request.headers(), InvokerStorageMapping::header))
			.put(SCHEMA, one(request.schema(), InvokerStorageMapping::body))
			.document();
	}

	private static Request request(Stored stored) {
		return new Request(stored.text(METHOD), stored.text(URL), stored.list(PARAMS, InvokerStorageMapping::parameter),
				stored.list(HEADERS, InvokerStorageMapping::header),
				stored.object(SCHEMA, InvokerStorageMapping::body));
	}

	private static Document pagination(Pagination pagination) {
		return new Fields().put(KIND, pagination.kind())
			.put(PARAM, pagination.param())
			.put(HEADER, pagination.header())
			.put(FIELD, pagination.field())
			.put(NEXT, pagination.next())
			.put(ITEMS, pagination.items())
			.put(TOTAL, pagination.total())
			.put(MORE, pagination.more())
			.document();
	}

	private static Pagination pagination(Stored stored) {
		return new Pagination(stored.text(KIND), stored.text(PARAM), stored.text(HEADER), stored.text(FIELD),
				stored.text(NEXT), stored.text(ITEMS), stored.text(TOTAL), stored.text(MORE));
	}

	private static Document response(Response response) {
		return new Fields().put(STATUS, response.status())
			.put(HEADERS, each(response.headers(), InvokerStorageMapping::header))
			.put(SCHEMA, one(response.schema(), InvokerStorageMapping::body))
			.put(ERROR_IFS, each(response.errorIfs(), InvokerStorageMapping::errorCondition))
			.document();
	}

	private static Response response(Stored stored) {
		return new Response(stored.text(STATUS), stored.list(HEADERS, InvokerStorageMapping::header),
				stored.object(SCHEMA, InvokerStorageMapping::body),
				stored.list(ERROR_IFS, InvokerStorageMapping::errorCondition));
	}

	private static Document parameter(Parameter parameter) {
		return new Fields().put(NAME, parameter.name())
			.put(IN, parameter.in())
			.put(TYPE, parameter.type())
			.put(FORMAT, parameter.format())
			.put(REQUIRED, parameter.required())
			.put(STYLE, parameter.style())
			.put(EXPLODE, parameter.explode())
			.put(ITEMS, one(parameter.items(), InvokerStorageMapping::items))
			.put(VALUE, DefaultValueText.of(parameter.value()))
			.document();
	}

	private static Parameter parameter(Stored stored) {
		return new Parameter(stored.text(NAME), stored.text(IN), stored.text(TYPE), stored.text(FORMAT),
				stored.flag(REQUIRED), stored.text(STYLE), stored.flag(EXPLODE),
				stored.object(ITEMS, InvokerStorageMapping::items), stored.typedValue());
	}

	private static Document header(Header header) {
		return new Fields().put(NAME, header.name()).put(REQUIRED, header.required()).put(VALUE, header.value())
			.document();
	}

	private static Header header(Stored stored) {
		return new Header(stored.text(NAME), stored.flag(REQUIRED), stored.text(VALUE));
	}

	private static Document body(Body body) {
		return new Fields().put(CONTENT_TYPE, body.contentType())
			.put(TYPE, body.type())
			.put(GRAPHQL, body.graphql())
			.put(FIELDS, each(body.fields(), InvokerStorageMapping::field))
			.put(ITEMS, one(body.items(), InvokerStorageMapping::items))
			.document();
	}

	private static Body body(Stored stored) {
		return new Body(stored.text(CONTENT_TYPE), stored.text(TYPE), stored.flag(GRAPHQL),
				stored.list(FIELDS, InvokerStorageMapping::field), stored.object(ITEMS, InvokerStorageMapping::items));
	}

	private static Document field(Field field) {
		return new Fields().put(NAME, field.name())
			.put(INDEX, field.index())
			.put(TYPE, field.type())
			.put(FORMAT, field.format())
			.put(REQUIRED, field.required())
			.put(NULLABLE, field.nullable())
			.put(FIELDS, each(field.fields(), InvokerStorageMapping::field))
			.put(ITEMS, one(field.items(), InvokerStorageMapping::items))
			.put(VALUE, DefaultValueText.of(field.value()))
			.document();
	}

	private static Field field(Stored stored) {
		return new Field(stored.text(NAME), stored.integerOrNull(INDEX), stored.text(TYPE), stored.text(FORMAT),
				stored.flag(REQUIRED), stored.flag(NULLABLE), stored.list(FIELDS, InvokerStorageMapping::field),
				stored.object(ITEMS, InvokerStorageMapping::items), stored.typedValue());
	}

	private static Document items(Items items) {
		return new Fields().put(TYPE, items.type())
			.put(FORMAT, items.format())
			.put(NULLABLE, items.nullable())
			.put(FIELDS, each(items.fields(), InvokerStorageMapping::field))
			.put(ITEMS, one(items.items(), InvokerStorageMapping::items))
			.document();
	}

	private static Items items(Stored stored) {
		return new Items(stored.text(TYPE), stored.text(FORMAT), stored.flag(NULLABLE),
				stored.list(FIELDS, InvokerStorageMapping::field), stored.object(ITEMS, InvokerStorageMapping::items));
	}

	private static Document errorCondition(ErrorCondition condition) {
		return new Fields().put(PATH, condition.path())
			.put(EXISTS, condition.exists())
			.put(EQUALS, condition.equals())
			.put(CONTAINS, condition.contains())
			.document();
	}

	private static ErrorCondition errorCondition(Stored stored) {
		return new ErrorCondition(stored.text(PATH), stored.flag(EXISTS), stored.text(EQUALS), stored.text(CONTAINS));
	}

	/** @return the documents of the parts, in their order; {@code null} for a list that the model does not have */
	private static <T> List<Document> each(List<T> parts, Function<T, Document> toDocument) {
		if (parts == null) {
			return null;
		}
		List<Document> documents = new ArrayList<>(parts.size());
		for (T part : parts) {
			documents.add(toDocument.apply(part));
		}
		return documents;
	}

	/** @return the document of the part; {@code null} for a part that the model does not have */
	private static <T> Document one(T part, Function<T, Document> toDocument) {
		return part == null ? null : toDocument.apply(part);
	}

	/**
	 * The fields of 1 document in the order of the writes. A part that the model does not have is no field, so a reader
	 * finds no value for it.
	 */
	private static final class Fields {

		private final Document document = new Document();

		Fields put(String name, Object value) {
			if (value != null) {
				document.put(name, value);
			}
			return this;
		}

		Document document() {
			return document;
		}

	}

	/**
	 * The fields of 1 stored document or of a document inside it. The database can give a nested document as another
	 * kind of map than {@link Document}, so each nested level is read as a map.
	 */
	private static final class Stored {

		private final Map<?, ?> fields;

		Stored(Map<?, ?> fields) {
			this.fields = fields;
		}

		String text(String name) {
			return (String) fields.get(name);
		}

		Boolean flag(String name) {
			return (Boolean) fields.get(name);
		}

		/** A whole number that the document must have. */
		int integer(String name) {
			return ((Number) fields.get(name)).intValue();
		}

		Integer integerOrNull(String name) {
			return fields.get(name) instanceof Number number ? Integer.valueOf(number.intValue()) : null;
		}

		/** The value of an item that is a whole number or a text. */
		Object integerOrText(String name) {
			Object value = fields.get(name);
			return value instanceof Number number ? Integer.valueOf(number.intValue()) : value;
		}

		List<String> texts(String name) {
			List<?> values = (List<?>) fields.get(name);
			return values == null ? null : values.stream().map(String.class::cast).toList();
		}

		<T> List<T> list(String name, Function<Stored, T> toPart) {
			List<?> values = (List<?>) fields.get(name);
			if (values == null) {
				return null;
			}
			List<T> parts = new ArrayList<>(values.size());
			for (Object value : values) {
				parts.add(toPart.apply(new Stored((Map<?, ?>) value)));
			}
			return parts;
		}

		<T> T object(String name, Function<Stored, T> toPart) {
			Map<?, ?> value = (Map<?, ?>) fields.get(name);
			return value == null ? null : toPart.apply(new Stored(value));
		}

		/**
		 * The default value of a parameter or a field: the text of the field {@code value} in the JSON type of the type
		 * of the same document. The model builds the value in the same way when it reads a file.
		 */
		Object typedValue() {
			String text = text(VALUE);
			if (text == null) {
				return null;
			}
			return new TypedValue(ValueType.of(text(TYPE)).orElse(null), ValueFormat.of(text(FORMAT)).orElse(null), text)
				.value();
		}

	}

}
