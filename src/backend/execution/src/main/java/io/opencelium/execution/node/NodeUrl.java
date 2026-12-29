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

final class NodeUrl {

	private NodeUrl() {
	}

	static NodeFields filled(NodeFields fields, NodeTexts texts) {
		Optional<NodeUrlText> url = fields.urlText().filter(NodeUrlText::isOpen);
		if (url.isEmpty()) {
			return fields;
		}
		Object given = texts.given(fields.url(), NodeField.URL);
		// Each value stays a part of the URL of its own, so nobody reads its characters as a placeholder, an escape or
		// a :name.
		Optional<List<String>> values = given instanceof RunText text ? Optional.of(text.textsOfTheRun())
				: texts.of(given, NodeField.URL).map(List::of);
		return values.map(found -> fields.withUrl(url.get().withValues(found))).orElse(fields);
	}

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

	static Optional<RequestAddress> addressOf(NodeFields fields, NodeConnector connector, NodeErrors errors) {
		Optional<NodeUrlText> url = textOf(fields, errors);
		if (url.isEmpty()) {
			return Optional.empty();
		}
		Optional<RequestAddress> address = url.get().address(connector.shared());
		if (address.isEmpty()) {
			errors.urlWithoutAddress();
		}
		else if (!connector.shared().acceptedAddresses().contains(address.get().text())) {
			errors.urlWithANewAddress();
			return Optional.empty();
		}
		else if (url.get().itemNames().isEmpty()) {
			withoutAPlaceholder(url.get(), fields, errors);
		}
		return address;
	}

	/**
	 * Of the items, only the public ones take part in the address of the fill. The value of another item in the user
	 * information can move the host, so the send must compare the address again.
	 */
	static Optional<RequestNodeUrl> ofASend(NodeFields fields, RequestAddress address, ItemValues values,
			NodeErrors errors) {
		return fields.urlText().flatMap(url -> examined(url, values::valueOf, address::equals, fields, errors));
	}

	private static Optional<NodeUrlText> textOf(NodeFields fields, NodeErrors errors) {
		if (fields.urlText().isEmpty()
				&& ValueText.of(fields.url(), UnaryOperator.identity(), NodeField.URL, errors).isPresent()) {
			errors.urlWithoutAddress();
		}
		return fields.urlText().filter(url -> !url.isOpen());
	}

	private static Optional<RequestNodeUrl> withoutAPlaceholder(NodeUrlText url, NodeFields fields,
			NodeErrors errors) {
		return examined(url, UnaryOperator.identity(), _ -> true, fields, errors);
	}

	private static Optional<RequestNodeUrl> examined(NodeUrlText url, UnaryOperator<String> valueOf,
			Predicate<RequestAddress> isExpected, NodeFields fields, NodeErrors errors) {
		Optional<RequestNodeUrl> filled;
		try {
			filled = url.filledWith(valueOf).filter(found -> isExpected.test(found.address()));
		}
		catch (ItemLimitException limit) {
			switch (limit.limit()) {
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
