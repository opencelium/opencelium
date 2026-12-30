package io.opencelium.execution.paging;

import java.net.URI;
import java.util.Optional;

import io.opencelium.execution.path.PageReading;
import io.opencelium.execution.request.PageUrl;

sealed interface PageSequence {

	/** The external system decides the next value: small pages could fill the memory or cause very large requests. */
	int MAX_CHARACTERS = 65_536;

	default long elementsBeforeTheFirstPage() {
		return 0;
	}

	Optional<PageResult> after(PageReading.Read page, URI request);

	default Optional<URI> nextUrl(URI first) {
		return Optional.of(first);
	}

	final class ByOffset implements PageSequence {

		private final long start;

		private long offset;

		ByOffset(long start) {
			this.start = start;
			this.offset = start;
		}

		@Override
		public long elementsBeforeTheFirstPage() {
			return start;
		}

		@Override
		public Optional<PageResult> after(PageReading.Read page, URI request) {
			offset += page.count();
			return Optional.of(new PageResult.Next(offset));
		}

	}

	final class ByPageNumber implements PageSequence {

		private long number;

		ByPageNumber(long start) {
			this.number = start;
		}

		@Override
		public Optional<PageResult> after(PageReading.Read page, URI request) {
			number++;
			return Optional.of(new PageResult.Next(number));
		}

	}

	final class ByCursor implements PageSequence {

		private final UsedValues used = new UsedValues();

		ByCursor(Object start) {
			if (start != null) {
				// A start value above the limit is never equal to the cursor of a page.
				CursorText.of(start).ifPresent(used::add);
			}
		}

		@Override
		public Optional<PageResult> after(PageReading.Read page, URI request) {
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

	final class ByUrl implements PageSequence {

		private final UsedValues used = new UsedValues();

		private final NextUrlTexts texts = new NextUrlTexts();

		@Override
		public Optional<PageResult> after(PageReading.Read page, URI request) {
			// Not only for the first page, because new authentication steps can change the URL of the node.
			used.add(withoutTheAddress(request));
			if (isMissing(page.next())) {
				return Optional.empty();
			}
			return Optional
				.of(page.next() instanceof String next ? resultOf(next, request) : new PageResult.AnotherAddress());
		}

		@Override
		public Optional<URI> nextUrl(URI first) {
			return texts.resolvedAgainst(first);
		}

		private PageResult resultOf(String next, URI request) {
			Optional<PageUrl> resolved = PageUrl.of(next, request);
			if (resolved.isEmpty()) {
				return new PageResult.AnotherAddress();
			}
			Optional<URI> url = resolved.get().encoded(MAX_CHARACTERS);
			if (url.isEmpty()) {
				return new PageResult.TooLongValue();
			}
			if (!used.add(withoutTheAddress(url.get()))) {
				return new PageResult.RepeatedPage();
			}
			texts.add(next, request);
			return new PageResult.NextUrl(url.get());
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
