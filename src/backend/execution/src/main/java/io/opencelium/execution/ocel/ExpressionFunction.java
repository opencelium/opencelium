package io.opencelium.execution.ocel;

/** The functions of an expression. */
public enum ExpressionFunction {

	/** {@code number(value)}: the value as a number. */
	NUMBER,

	/** {@code text(value)}: the value as a text. */
	TEXT,

	/** {@code boolean(value)}: the value as {@code true} or {@code false}. */
	BOOLEAN,

	/** {@code type(value)}: the name of the type of the value as a text. */
	TYPE,

	/** {@code lower(text)}: the text in small letters. */
	LOWER,

	/** {@code upper(text)}: the text in capital letters. */
	UPPER,

	/** {@code trim(text)}: the text without white space at its 2 ends. */
	TRIM,

	/** {@code replace(text, old, new)}: the text with the new text at each place of the old one. */
	REPLACE,

	/** {@code concat(text, text, ...)}: 1 text from 2 texts or more. */
	CONCAT,

	/** {@code split(text, separator)}: a list with the parts of the text. */
	SPLIT,

	/** {@code join(list, separator)}: 1 text from the elements of the list. */
	JOIN,

	/** {@code length(value)}: the number of characters or elements. */
	LENGTH,

	/** {@code first(list)}: the first element that is not {@code null}. */
	FIRST,

	/** {@code last(list)}: the last element that is not {@code null}. */
	LAST,

	/** {@code compact(list)}: the list without {@code null}. */
	COMPACT,

	/** {@code unique(list)}: the list without repeated elements. */
	UNIQUE,

	/** {@code flatten(list)}: the list with 1 level less. */
	FLATTEN,

	/** {@code sum(list)}: the sum of the numbers in the list. */
	SUM,

	/** {@code entries(object)}: a list with a key and a value for each field of the object. */
	ENTRIES,

	/** {@code parseJson(text)}: the value of a JSON text. */
	PARSE_JSON,

	/** {@code toJson(value)}: the JSON text of the value. */
	TO_JSON,

	/** {@code base64(text)}: the Base64 form of the text. */
	BASE64,

	/** {@code fromBase64(text)}: the text of a Base64 form. */
	FROM_BASE64

}
