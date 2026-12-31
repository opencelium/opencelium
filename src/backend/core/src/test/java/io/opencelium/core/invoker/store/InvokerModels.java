package io.opencelium.core.invoker.store;

import java.util.ArrayList;
import java.util.List;

import org.bson.Document;
import org.bson.RawBsonDocument;
import org.bson.codecs.DocumentCodec;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.RefusalRule;
import io.opencelium.common.invoker.Request;
import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

/**
 * Invoker models for the tests of the storage mapping: the model that the check gives for a file, a model with each
 * element and each attribute of the format, and a document as the database gives it back. The model of a file comes
 * from {@link InvokerCheckRun}. Only the tests of the stored invokers use the helper, so it is in their package and not
 * in {@code testsupport}.
 */
final class InvokerModels {

	/** Writes a document as BSON and reads it back, with the codecs of the MongoDB driver. */
	private static final DocumentCodec BSON = new DocumentCodec();

	private InvokerModels() {
	}

	/** @return the invoker model in the check result of the file; the file must be valid */
	static Invoker of(String file) {
		return InvokerCheckRun.modelOf(file);
	}

	/**
	 * The model of {@link InvokerFiles#eachPart(String)} with 2 refusal rules, and with 2 more parts in its first
	 * operation: a pagination with each attribute of the element {@code pagination}, and in the parameter {@code ids} an
	 * element {@code items} with the attribute {@code nullable} and its own element {@code items}. The file with each
	 * part has no refusal rule, no pagination and no element {@code items} in an element {@code items}, and the example
	 * file of the paging gives only some attributes of its pagination. The model is not a valid invoker, and the storage
	 * mapping does not examine a model.
	 *
	 * @return a model with each element and each attribute of the format at least once
	 */
	static Invoker withEachPart() {
		Invoker invoker = of(InvokerFiles.eachPart(""));
		Operation first = invoker.operations().get(0);
		Pagination pagination = new Pagination("cursor", "limit", "X-Cursor", "after", "body.$.next", "body.$.tickets",
				"body.$.total", "body.$.more");
		Request request = first.request();
		List<Parameter> params = request.params().stream().map(InvokerModels::withNestedItems).toList();
		Request changed = new Request(request.method(), request.url(), params, request.headers(), request.schema());
		List<Operation> operations = new ArrayList<>(invoker.operations());
		operations.set(0, new Operation(first.id(), first.name(), first.description(), changed, pagination,
				first.responses()));
		return new Invoker(invoker.formatVersion(), invoker.name(), invoker.description(), invoker.hint(),
				invoker.license(), invoker.tags(), invoker.config(), invoker.authentication(),
				List.of(new RefusalRule("403", "rateLimitExceeded"), new RefusalRule("503", null)), invoker.test(),
				operations);
	}

	/** The parameter {@code ids} with an array of nullable arrays of its elements; each other parameter as it is. */
	private static Parameter withNestedItems(Parameter param) {
		if (!param.name().equals("ids")) {
			return param;
		}
		Items nested = new Items("array", null, true, null, param.items());
		return new Parameter(param.name(), param.in(), param.type(), param.format(), param.required(), param.style(),
				param.explode(), nested, param.value());
	}

	/**
	 * The document as the database gives it back: the codecs of the driver write it as BSON and read it again. A value
	 * that BSON cannot hold as it is fails here, for example a decimal of more than 34 digits or a record of the model.
	 */
	static Document throughBson(Document document) {
		return new RawBsonDocument(document, BSON).decode(BSON);
	}

}
