package io.opencelium.core.invoker;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import org.apache.tomcat.util.http.fileupload.impl.FileCountLimitExceededException;
import org.apache.tomcat.util.http.fileupload.impl.SizeException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Gives the invoker files of a multipart request to the invoker service. Each part with a file name is 1 invoker file,
 * whatever the name of the part. The files are in the order of the request: the parts of the servlet container keep it,
 * and the file map of Spring groups the files by the name of their part. A file is read into memory and never written
 * to a disk by this class.
 * <p>
 * The reader holds the limits of an upload and examines them before it reads the content of a file, so that the invoker
 * service keeps nothing of an upload that breaks a limit. A request that is not multipart, a part that is not a file,
 * no file, and more than {@value #MAX_FILES} files each refuse the upload. The servlet container refuses a request
 * above its size limit and a request with more parts than its part limit, and the reader changes each of these 2
 * failures into its own refusal. The reader examines no rule of the invoker format.
 */
@Component
final class UploadReader {

	/** The largest number of invoker files in 1 upload. */
	static final int MAX_FILES = 100;

	/**
	 * @param request a request of an upload
	 * @return the invoker files of the request, in the order of the request; never empty
	 * @throws UploadRefusedException when the request breaks a limit of an upload or is not a multipart request
	 * @throws ServletException       when the container fails in a way that is no limit of an upload
	 * @throws IOException            when the container cannot read a part
	 */
	List<InvokerFile> read(HttpServletRequest request) throws IOException, ServletException {
		if (!isMultipartForm(request)) {
			throw new UploadRefusedException(InvokerError.UPLOAD_NOT_MULTIPART);
		}
		Collection<Part> parts = partsOf(request);
		for (Part part : parts) {
			if (part.getSubmittedFileName() == null) {
				throw new UploadRefusedException(InvokerError.UPLOAD_FILE_MIX);
			}
		}
		if (parts.isEmpty() || parts.size() > MAX_FILES) {
			throw new UploadRefusedException(InvokerError.INVOKER_FILE_COUNT);
		}
		List<InvokerFile> files = new ArrayList<>(parts.size());
		for (Part part : parts) {
			try (InputStream content = part.getInputStream()) {
				files.add(new InvokerFile(part.getSubmittedFileName(), content.readAllBytes()));
			}
		}
		return files;
	}

	private static boolean isMultipartForm(HttpServletRequest request) {
		return StringUtils.startsWithIgnoreCase(request.getContentType(), MediaType.MULTIPART_FORM_DATA_VALUE);
	}

	/**
	 * The container reads the parts at this call. It reports a limit as an {@link IllegalStateException} with the
	 * failure of its multipart parser as the cause.
	 */
	private static Collection<Part> partsOf(HttpServletRequest request) throws IOException, ServletException {
		try {
			return request.getParts();
		}
		catch (IllegalStateException failure) {
			for (Throwable cause = failure.getCause(); cause != null; cause = cause.getCause()) {
				if (cause instanceof FileCountLimitExceededException) {
					throw new UploadRefusedException(InvokerError.INVOKER_FILE_COUNT);
				}
				if (cause instanceof SizeException) {
					throw new UploadRefusedException(InvokerError.UPLOAD_TOO_LARGE);
				}
			}
			throw failure;
		}
	}

}
