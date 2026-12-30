package io.opencelium.core.trigger.webhook;

import java.util.Arrays;
import java.util.Optional;

/// The API and the stored webhooks hold these texts.
enum SignatureEncoding {

	HEX("hex"),

	BASE64("base64");

	private final String text;

	SignatureEncoding(String text) {
		this.text = text;
	}

	static Optional<SignatureEncoding> of(String text) {
		return Arrays.stream(values()).filter(encoding -> encoding.text.equals(text)).findFirst();
	}

	String text() {
		return text;
	}

}
