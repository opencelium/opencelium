package io.opencelium.common.invoker;

/**
 * The pagination of an operation: how the external API gives a long list in pages. The paging kind decides which of
 * the other attributes the pagination needs. A component is the text of the attribute in the file, and {@code null}
 * when the file does not give the attribute. The record holds names of the request and paths in a response, and no
 * value of the file, so its text shows each component.
 */
public record Pagination(String kind, String param, String header, String field, String next, String items,
		String total, String more) {

}
