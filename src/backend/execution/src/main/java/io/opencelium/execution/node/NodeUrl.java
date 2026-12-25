package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

import io.opencelium.execution.request.ItemLimitException;
import io.opencelium.execution.request.ItemValues;
import io.opencelium.execution.request.NodeUrlText;
import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestNodeUrl;

/** Examines the address of the URL of a node. The URL gets 1 error or none. */
final class NodeUrl {

	private NodeUrl() {
	}

	/**
	 * @param texts gives the values of the run. The URL gets the error of a value that it does not accept.
	 * @return the fields with the URL of this execution; the fields themselves for a URL without a value of the run, with
	 *         an error, and outside a fill
	 */
	static NodeFields filled(NodeFields fields, NodeTexts texts) {
		Optional<NodeUrlText> url = fields.urlText().filter(NodeUrlText::isOpen);
		if (url.isEmpty()) {
			return fields;
		}
		Object given = texts.given(fields.url(), NodeField.URL);
		// The value of a reference stays a part of the URL of its own, so nobody reads its characters as a part of the form.
		Optional<List<String>> values = given instanceof RunText text ? Optional.of(text.textsOfTheRun())
				: texts.of(given, NodeField.URL).map(List::of);
		return values.map(found -> fields.withUrl(url.get().withValues(found))).orElse(fields);
	}

	/**
	 * Examines the URL of a {@code request} node. With a secret global variable in a header, the URL must have an address
	 * that this global variable accepts.
	 *
	 * @return the URL; its request goes out only when the URL has no error
	 */
	static Optional<RequestNodeUrl> ofRequestNode(NodeFields fields, NodeErrors errors) {
		Optional<RequestNodeUrl> url = textOf(fields, errors)
			.flatMap(text -> withoutAPlaceholder(text, fields, errors));
		if (url.filter(found -> isNewForASecret(found.address(), fields)).isPresent()) {
			errors.urlWithANewAddressForASecret();
			return Optional.empty();
		}
		return url;
	}

	private static boolean isNewForASecret(RequestAddress address, NodeFields fields) {
		return fields.secretVariables().values().stream().anyMatch(accepted -> !accepted.contains(address.text()));
	}

	/**
	 * Examines the URL of an {@code operation} node with the values of the run and with the public values alone.
	 *
	 * @return the address that each request of the node must have; empty when the URL has no address or an address that the
	 *         connector does not accept, and when only a fill can give the URL
	 */
	static Optional<RequestAddress> addressOf(NodeFields fields, NodeConnector connector, NodeErrors errors) {
		Optional<NodeUrlText> url = textOf(fields, errors);
		if (url.isEmpty()) {
			return Optional.empty();
		}
		Optional<RequestAddress> address = url.get().address(connector.config(), connector.publicValues());
		if (address.isEmpty()) {
			errors.urlWithoutAddress();
		}
		else if (!connector.acceptedAddresses().contains(address.get().text())) {
			errors.urlWithANewAddress();
			return Optional.empty();
		}
		else if (url.get().itemNames().isEmpty()) {
			withoutAPlaceholder(url.get(), fields, errors);
		}
		return address;
	}

	/**
	 * @param address the address of the node since its fill. A value of the user information can move the host, so a URL
	 *                with another address has an error.
	 * @param values  the values of the items in this send
	 * @return the URL with its values; its request goes out only when the URL has no error. Empty also when the URL of the
	 *         node is no text.
	 */
	static Optional<RequestNodeUrl> ofASend(NodeFields fields, RequestAddress address, ItemValues values,
			NodeErrors errors) {
		return fields.urlText().flatMap(url -> examined(url, values::valueOf, address::equals, fields, errors));
	}

	/** @return the URL that has no open value */
	private static Optional<NodeUrlText> textOf(NodeFields fields, NodeErrors errors) {
		if (fields.urlText().isEmpty()
				&& ValueText.of(fields.url(), UnaryOperator.identity(), NodeField.URL, errors).isPresent()) {
			// A number, true or false.
			errors.urlWithoutAddress();
		}
		return fields.urlText().filter(url -> !url.isOpen());
	}

	private static Optional<RequestNodeUrl> withoutAPlaceholder(NodeUrlText url, NodeFields fields,
			NodeErrors errors) {
		return examined(url, UnaryOperator.identity(), _ -> true, fields, errors);
	}

	/**
	 * @param valueOf    gives the value of an item by its name
	 * @param isExpected tells if the URL can have this address
	 */
	private static Optional<RequestNodeUrl> examined(NodeUrlText url, UnaryOperator<String> valueOf,
			Predicate<RequestAddress> isExpected, NodeFields fields, NodeErrors errors) {
		Optional<RequestNodeUrl> filled;
		try {
			filled = url.filledWith(valueOf).filter(found -> isExpected.test(found.address()));
		}
		catch (ItemLimitException limit) {
			switch (limit.limit()) {
				// The values of the URL are the first ones of the request, so they alone are above the limit.
				case CHARACTERS -> errors.tooLongUrl();
				case SEQUENCE -> errors.aboveAnItemLimit(NodeField.URL, limit.limit());
			}
			return Optional.empty();
		}
		if (filled.isEmpty()) {
			errors.urlWithoutAddress();
		}
		else if (filled.get().hasUserInformation()) {
			errors.urlWithACredential();
		}
		else if (fields.pageTarget().filter(target -> target.isInTheQueryOf(filled.get())).isPresent()) {
			// The external system can read this value for each page, and the list then repeats its elements.
			errors.urlWithThePageParameter();
		}
		return filled;
	}

}
