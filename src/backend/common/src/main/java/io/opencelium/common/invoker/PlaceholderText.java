package io.opencelium.common.invoker;

import java.util.List;

/**
 * A text of an invoker file that can hold placeholders: the URL of a request, the value of a header, and the default
 * value of a parameter or of a field. A placeholder is an item name between an opening and a closing brace, and it
 * names an item of the config. An item name is not empty, has no brace and no white space character, and does not start
 * with {@code #}. A backslash before an opening brace or a colon gives that character, which then is no part of a
 * placeholder; a backslash before another character, and a closing brace without an opening brace, are plain text.
 * <p>
 * The constructor refuses a text with an incorrect placeholder, an opening brace without a closing brace or a
 * placeholder with an incorrect item name, with an {@link IllegalArgumentException}. The message of the refusal holds
 * no part of the text, and the text of the record shows no content of it, because a header value can hold a credential.
 *
 * @param text the text as the file gives it
 */
public record PlaceholderText(String text) {

	/** @return the item name of each placeholder, in the order of the text; empty when the text has no placeholder */
	public List<String> names() {
		throw new UnsupportedOperationException();
	}

}
