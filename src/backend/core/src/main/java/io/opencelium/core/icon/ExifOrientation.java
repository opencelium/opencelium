package io.opencelium.core.icon;

import java.awt.image.BufferedImage;

/**
 * The orientation of a photo in its EXIF data: the side of the shown image where the first row and the first column of
 * the stored image go. A camera stores a photo as its sensor reads it and writes in the field Orientation how to show
 * it, so a photo that a phone takes upright can have its stored rows on their side. The 8 constants are the values 1 to
 * 8 of the field, in that order: the tag 274 of the first directory of the TIFF structure in the EXIF data.
 */
enum ExifOrientation {

	/** 1: row 0 is the top, column 0 the left side: the stored image is upright. */
	TOP_LEFT,

	/** 2: row 0 is the top, column 0 the right side: the stored image is mirrored from left to right. */
	TOP_RIGHT,

	/** 3: row 0 is the bottom, column 0 the right side: the stored image is upside down. */
	BOTTOM_RIGHT,

	/** 4: row 0 is the bottom, column 0 the left side: the stored image is mirrored from top to bottom. */
	BOTTOM_LEFT,

	/** 5: row 0 is the left side, column 0 the top: the rows of the stored image are the columns of the shown image. */
	LEFT_TOP,

	/** 6: row 0 is the right side, column 0 the top: the stored image shows upright after a quarter turn clockwise. */
	RIGHT_TOP,

	/** 7: row 0 is the right side, column 0 the bottom. */
	RIGHT_BOTTOM,

	/**
	 * 8: row 0 is the left side, column 0 the bottom: the stored image shows upright after a quarter turn
	 * anticlockwise.
	 */
	LEFT_BOTTOM;

	/**
	 * Reads the orientation from the EXIF data of a JPEG file. Each read stays inside the segment, so a damaged segment
	 * gives no orientation and no exception.
	 *
	 * @param segment the data of an APP1 segment of a JPEG file, after its marker and its length. EXIF data start with
	 *                the identifier {@code Exif} and 2 bytes 00, and a TIFF structure follows.
	 * @return the orientation of the field; {@link #TOP_LEFT} when the segment holds no EXIF data, the first directory
	 *         has no orientation field, the value is not 1 to 8, or the field is not inside the segment
	 */
	static ExifOrientation of(byte[] segment) {
		throw new UnsupportedOperationException();
	}

	/**
	 * @param image the decoded image, with the rows and the columns as the file stores them
	 * @return the image as it shows: turned and mirrored as this orientation says, with the width and the height
	 *         swapped for the orientations 5 to 8
	 */
	BufferedImage upright(BufferedImage image) {
		throw new UnsupportedOperationException();
	}

}
