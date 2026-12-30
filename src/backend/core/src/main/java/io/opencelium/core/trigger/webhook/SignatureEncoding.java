package io.opencelium.core.trigger.webhook;

import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.Function;

/// The API and the stored webhooks hold these texts.
enum SignatureEncoding {

	HEX("hex", HexFormat.of()::parseHex),

	BASE64("base64", Base64.getDecoder()::decode);

	private final String text;

	private final Function<String, byte[]> decoder;

	SignatureEncoding(String text, Function<String, byte[]> decoder) {
		this.text = text;
		this.decoder = decoder;
	}

	static Optional<SignatureEncoding> of(String text) {
		return Arrays.stream(values()).filter(encoding -> encoding.text.equals(text)).findFirst();
	}

	String text() {
		return text;
	}

	/// Empty when the signature is not in this encoding.
	Optional<byte[]> decode(String signature) {
		try {
			return Optional.of(decoder.apply(signature));
		}
		catch (IllegalArgumentException _) {
			return Optional.empty();
		}
	}

}
