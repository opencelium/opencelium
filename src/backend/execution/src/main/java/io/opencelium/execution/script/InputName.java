package io.opencelium.execution.script;

import java.util.Optional;

/**
 * The name of 1 input of a script. The code reads the input as a variable with this name, so the name becomes a part of
 * the JavaScript text that the script engine reads. The constructor thus refuses each text that is no input name.
 * <p>
 * An input name has 1 to 100 characters: an ASCII letter first, and then ASCII letters, digits and {@code _}. It is not a
 * reserved word of the strict mode of JavaScript, and it is not {@code eval} or {@code arguments}. Capital letters and
 * small letters are different.
 *
 * @param text the name, as the code of the script has it
 */
public record InputName(String text) {

	/**
	 * @param text a text from outside, for example a key of the field {@code inputs} of a script node
	 * @return the input name; empty when the text is no input name
	 */
	public static Optional<InputName> of(String text) {
		throw new UnsupportedOperationException();
	}

}
