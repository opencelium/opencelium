package io.opencelium.common.invoker;

/**
 * The pagination of an operation: how the external API gives a long list in pages. The paging kind decides which of
 * the other attributes the pagination needs. A component is the text of the attribute in the file, and {@code null}
 * when the file does not give the attribute. The record holds names of the request and paths in a response, and no
 * value of the file, so its text shows each component.
 *
 * @param kind   the paging kind: {@code offset}, {@code page}, {@code cursor} or {@code link}
 * @param param  the name of the query parameter of the operation that gets the next value, a target
 * @param header the name of the header of the operation that gets the next value, a target
 * @param field  the name of the field of the request body that gets the next value, a target; the names of its parent
 *               fields come before it, with {@code .} between them
 * @param next   the path in the response of a page that gives the next cursor or the next URL
 * @param items  the path in the response of a page that gives the page array
 * @param total  the path in the response of a page that gives the number of array elements of the full list
 * @param more   the path in the response of a page that gives {@code false} for the last page
 */
public record Pagination(String kind, String param, String header, String field, String next, String items,
		String total, String more) {

}
