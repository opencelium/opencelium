package io.opencelium.core.secrets;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Base32 text of a TOTP secret has the alphabet and the padding of RFC 4648. The test vectors of section 10 of the
 * RFC examine the encoder; the bytes above 127 examine that the sign of a byte in Java changes no bit of the text.
 */
class Base32Test {

	@ParameterizedTest
	@CsvSource(textBlock = """
			'',       ''
			f,        MY======
			fo,       MZXQ====
			foo,      MZXW6===
			foob,     MZXW6YQ=
			fooba,    MZXW6YTB
			foobar,   MZXW6YTBOI======
			""")
	void encodeGivesTheTextOfRfc4648WhenTheBytesAreATestVectorOfTheRfc(String ascii, String expected) {
		assertThat(Base32.encode(ascii.getBytes(StandardCharsets.US_ASCII))).isEqualTo(expected);
	}

	@Test
	void encodeGivesTheKnownTextWhenTheBytesAreTheSha1SecretOfRfc6238() {
		byte[] secret = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

		assertThat(Base32.encode(secret)).isEqualTo("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
	}

	@Test
	void encodeKeepsEachBitWhenTheBytesAreAbove127() {
		assertThat(Base32.encode(new byte[] {(byte) 0xFF})).isEqualTo("74======");
		assertThat(Base32.encode(new byte[] {(byte) 0xF0, (byte) 0xF1, (byte) 0xF2, (byte) 0xF3, (byte) 0xF4,
				(byte) 0xF5, (byte) 0xF6, (byte) 0xF7, (byte) 0xF8, (byte) 0xF9, (byte) 0xFA, (byte) 0xFB, (byte) 0xFC,
				(byte) 0xFD, (byte) 0xFE, (byte) 0xFF})).isEqualTo("6DY7F47U6X3PP6HZ7L57Z7P674======");
	}

}
