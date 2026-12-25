package io.opencelium.execution.paging;

import java.net.URI;
import java.util.Optional;

import io.opencelium.execution.path.PageReading;
import io.opencelium.execution.request.PageUrl;

/**
 * Tells what the request of the next page of a list has. Each paging kind has 1 implementation. An object is for 1 list,
 * because it knows the requests of the pages before.
 */
sealed interface PageSequence {

	/**
	 * The most characters of a next value: of the JSON text of a cursor, and of the encoded path and query of a next URL.
	 * The external system decides these values. Without a limit, small pages can fill the memory or cause very large
	 * requests.
	 */
	int MAX_CHARACTERS = 65_536;

	/** @return the number of the array elements of the list that are before the first page */
	default long elementsBeforeTheFirstPage() {
		return 0;
	}

	/**
	 * @param page the next page, which has an array element, and which {@code more} and {@code total} do not make the last
	 *             one
	 * @return what the page gives for the next request; empty when the page is the last one, because it gives no next value
	 */
	Optional<PageResult> after(PageReading.Read page);

	/** The next value is the number of the array elements before the page. */
	final class ByOffset implements PageSequence {

		private final long start;

		private long offset;

		/** @param start the offset of the first page */
		ByOffset(long start) {
			this.start = start;
			this.offset = start;
		}

		@Override
		public long elementsBeforeTheFirstPage() {
			return start;
		}

		@Override
		public Optional<PageResult> after(PageReading.Read page) {
			offset += page.count();
			return Optional.of(new PageResult.Next(offset));
		}

	}

	/** The next value is the number of the page. */
	final class ByPageNumber implements PageSequence {

		private long number;

		/** @param start the number of the first page */
		ByPageNumber(long start) {
			this.number = start;
		}

		@Override
		public Optional<PageResult> after(PageReading.Read page) {
			number++;
			return Optional.of(new PageResult.Next(number));
		}

	}

	/** The next value is a value that only the external system can read, so it stays as it is. */
	final class ByCursor implements PageSequence {

		private final UsedValues used = new UsedValues();

		/** @param start the JSON value in the request of the first page; {@code null} when this request has none */
		ByCursor(Object start) {
			if (start != null) {
				// A start value above the limit is never equal to the cursor of a page.
				CursorText.of(start).ifPresent(used::add);
			}
		}

		@Override
		public Optional<PageResult> after(PageReading.Read page) {
			return isMissing(page.next()) ? Optional.empty() : Optional.of(resultOf(page.next()));
		}

		private PageResult resultOf(Object cursor) {
			Optional<String> text = CursorText.of(cursor);
			if (text.isEmpty()) {
				return new PageResult.TooLongValue();
			}
			return used.add(text.get()) ? new PageResult.NextCursor(cursor) : new PageResult.RepeatedPage();
		}

	}

	/** The next value is a URL, also a relative one. */
	final class ByUrl implements PageSequence {

		private final UsedValues used = new UsedValues();

		/** The URL of the request that gave the next page. */
		private URI url;

		/** @param first the URL of the request of the first page */
		ByUrl(URI first) {
			this.url = first;
			used.add(withoutTheAddress(first));
		}

		@Override
		public Optional<PageResult> after(PageReading.Read page) {
			if (isMissing(page.next())) {
				return Optional.empty();
			}
			return Optional.of(page.next() instanceof String next ? resultOf(next) : new PageResult.AnotherAddress());
		}

		private PageResult resultOf(String next) {
			Optional<PageUrl> resolved = PageUrl.of(next, url);
			if (resolved.isEmpty()) {
				return new PageResult.AnotherAddress();
			}
			Optional<URI> encoded = resolved.get().encoded(MAX_CHARACTERS);
			if (encoded.isEmpty()) {
				return new PageResult.TooLongValue();
			}
			url = encoded.get();
			return used.add(withoutTheAddress(url)) ? new PageResult.NextUrl(url) : new PageResult.RepeatedPage();
		}

		/** All URLs of a list have 1 address, but it has more than 1 form, for example with and without its port. */
		private static String withoutTheAddress(URI url) {
			String path = url.getRawPath().isEmpty() ? "/" : url.getRawPath();
			return url.getRawQuery() == null ? path : path + "?" + url.getRawQuery();
		}

	}

	private static boolean isMissing(Object next) {
		return next == null || "".equals(next);
	}

}
