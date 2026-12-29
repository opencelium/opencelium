package io.opencelium.common.invoker;

public record Pagination(String kind, String param, String header, String field, String next, String items,
		String total, String more) {

}
