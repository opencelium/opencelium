package io.opencelium.core.invoker.legacy;

import java.util.List;
import java.util.Set;

import io.opencelium.common.invoker.BodyKind;
import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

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

	BodyConversion(Set<String> itemNames, ConversionWarnings warnings, SizeLimit limit) {
		this.itemNames = itemNames;
		this.warnings = warnings;
		this.limit = limit;
	}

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

	private static String convertedAttribute(String attribute) {
		return switch (attribute) {
			case FORMAT, DATA, InvokerFormat.TYPE_ATTRIBUTE -> null;
			default -> attribute;
		};
	}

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

		/** Gives {@code null} for an unknown format and does not guess: the check then names the missing media type. */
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
