package io.opencelium.execution.testsupport.fixture;

import java.net.URI;
import java.util.Optional;

import io.opencelium.execution.paging.PageResult;
import io.opencelium.execution.paging.PagedResponse;
import io.opencelium.execution.path.ReceivedResponse;

/// The pages of a list with the URL of the request of each page. As in the engine, the first URL and the pages before
/// give this URL.
public final class RequestedPages {

	private static final URI ITEMS = URI.create("https://api.example.com/items");

	private final PagedResponse pages;

	private final URI first;

	public RequestedPages(PagedResponse pages) {
		this(pages, ITEMS);
	}

	/// The request of the first page goes to `first`.
	public RequestedPages(PagedResponse pages, URI first) {
		this.pages = pages;
		this.first = first;
	}

	public PageResult add(ReceivedResponse page) {
		return pages.add(page, nextUrl(first).orElseThrow());
	}

	public Optional<URI> nextUrl(URI ofTheFirstPage) {
		return pages.nextUrl(ofTheFirstPage);
	}

}
