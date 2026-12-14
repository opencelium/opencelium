package io.opencelium.core.invoker.legacy;

import java.util.List;
import java.util.Set;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.model.BodyKind;
import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The conversion of the old element {@code body} of a request or of a response.
 * <ul>
 * <li>The media type {@code contentType} comes from the item {@code Content-Type} of the old header, when it has a text.
 * Else the attribute {@code format} gives it: {@code json}, {@code xml}, {@code text} and
 * {@code x-www-form-urlencoded} give {@code application/json}, {@code application/xml}, {@code text/plain} and
 * {@code application/x-www-form-urlencoded}, and a body without {@code format}, or with an empty one, gets
 * {@code application/json}. A {@code format} that is none of these gives no media type, so that the check names the
 * missing attribute: the converter does not guess a media type.</li>
 * <li>The attributes {@code format} and {@code data} go away. The attribute {@code type} stays when it is {@code object} or
 * {@code array}, and a text or binary body has no type. {@code data="graphql"} gives {@code graphql="true"} to a request
 * body, and a response body is no GraphQL body. The top-level field {@code query} of a GraphQL request body loses a
 * type other than {@code string}, which {@link FieldConversion} does.</li>
 * <li>A body with a text or binary media type loses its fields, with 1 warning {@code body-fields-removed} at the old
 * body, and the removed fields give no other warning. The invoker format has no fields in such a body, so the converted
 * body has the media type only. A child element of the old body that is no field stays, so that the check names it.</li>
 * <li>An old body without a child element and without a text gives no body.</li>
 * <li>{@link FieldConversion} converts the fields. A body of the type {@code array} has the child fields in its
 * {@code items}. The text of a body stays on the converted body, also the text of an array, which the check examines,
 * because a body of the invoker format has no text. Only the text of an array field gives indexed fields.</li>
 * </ul>
 * A conversion makes 1 object: it holds the names of the items of its file.
 */
final class BodyConversion {

	private static final String BODY = "body";

	private static final String FIELD = "field";

	private static final String FORMAT = InvokerFormat.FORMAT_ATTRIBUTE;

	private static final String DATA = "data";

	private static final String GRAPHQL = "graphql";

	private static final String CONTENT_TYPE = "contentType";

	private static final String ARRAY = ValueType.ARRAY.typeName();

	private static final String OBJECT = ValueType.OBJECT.typeName();

	private final Set<String> itemNames;

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	/**
	 * @param itemNames the names of the items of the old file
	 * @param warnings  the collector of the warnings of the file
	 * @param limit     the count of the bytes that the conversion adds to the XML form
	 */
	BodyConversion(Set<String> itemNames, ConversionWarnings warnings, SizeLimit limit) {
		this.itemNames = itemNames;
		this.warnings = warnings;
		this.limit = limit;
	}

	/**
	 * @param old       the old element {@code body}
	 * @param oldPath   the element path of the old body, in the XPath form
	 * @param mediaType the text of the old header item {@code Content-Type}; {@code null} when the header has none
	 * @param request   {@code true} for the body of a request
	 * @return the element {@code body} of the converted invoker, incomplete when the count passed the size limit;
	 *         {@code null} when the old body has no child element and no text
	 */
	XmlElement convert(XmlElement old, String oldPath, String mediaType, boolean request) {
		if (!old.hasText() && old.children().isEmpty()) {
			return null;
		}
		String contentType = mediaType != null ? mediaType : Format.mediaTypeOf(old.attribute(FORMAT));
		BodyKind kind = contentType == null ? null : BodyKind.of(contentType).orElse(null);
		String type = old.attribute(InvokerFormat.TYPE_ATTRIBUTE);
		boolean array = kind != BodyKind.TEXT && ARRAY.equals(type);
		boolean typed = array || kind != BodyKind.TEXT && OBJECT.equals(type);
		boolean graphql = request && GRAPHQL.equals(old.attribute(DATA));
		ElementBuilder body = new ElementBuilder(BODY, old.line());
		if (contentType != null) {
			body.attribute(CONTENT_TYPE, contentType);
		}
		if (typed) {
			body.attribute(InvokerFormat.TYPE_ATTRIBUTE, type);
		}
		if (graphql) {
			body.attribute(GRAPHQL, Boolean.TRUE.toString());
		}
		body.attributesOf(old, BodyConversion::convertedAttribute);
		if (kind == BodyKind.TEXT) {
			return textBody(body, old, oldPath);
		}
		FieldConversion fields = new FieldConversion(itemNames, kind == BodyKind.XML, graphql, warnings, limit);
		List<XmlElement> children = fields.fields(old, oldPath, true);
		body.text(old.text());
		if (array) {
			fields.items(body, old, children);
		}
		else {
			body.children(children);
		}
		return body.build();
	}

	/**
	 * @param body    the builder of the converted body, with its attributes
	 * @param old     the old body, whose media type is a text or binary media type
	 * @param oldPath the element path of the old body
	 * @return the converted body without the fields of the old one, which gives 1 warning when it has a field
	 */
	private XmlElement textBody(ElementBuilder body, XmlElement old, String oldPath) {
		boolean removed = false;
		for (XmlElement part : old.children()) {
			if (part.name().equals(FIELD)) {
				removed = true;
			}
			else {
				body.child(part);
			}
		}
		if (removed) {
			warnings.add(old, oldPath, WarningCode.BODY_FIELDS_REMOVED);
		}
		return body.text(old.text()).build();
	}

	/** @return the name of an attribute of an old body in the converted one; {@code null} drops the attribute */
	private static String convertedAttribute(String attribute) {
		return switch (attribute) {
			case FORMAT, DATA, InvokerFormat.TYPE_ATTRIBUTE -> null;
			default -> attribute;
		};
	}

	/** The values of the attribute {@code format} of an old body, and the media type that each gives. */
	private enum Format {

		JSON("json", "application/json"),

		XML("xml", "application/xml"),

		TEXT("text", "text/plain"),

		FORM("x-www-form-urlencoded", "application/x-www-form-urlencoded");

		private final String format;

		private final String mediaType;

		Format(String format, String mediaType) {
			this.format = format;
			this.mediaType = mediaType;
		}

		/**
		 * @param format the value of the attribute {@code format}; {@code null} when the body has none
		 * @return the media type of the format; the media type of JSON for no format or an empty one; {@code null} for
		 *         another format
		 */
		static String mediaTypeOf(String format) {
			if (format == null || format.isEmpty()) {
				return JSON.mediaType;
			}
			for (Format known : values()) {
				if (known.format.equals(format)) {
					return known.mediaType;
				}
			}
			return null;
		}

	}

}
