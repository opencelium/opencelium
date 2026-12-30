package io.opencelium.execution.reference;

import java.util.Iterator;
import java.util.NoSuchElementException;

import io.opencelium.common.workflow.Alias;
import io.opencelium.execution.reference.ConnectorValuePart.GlobalVariable;
import io.opencelium.execution.reference.ConnectorValuePart.Incorrect;
import io.opencelium.execution.reference.ConnectorValuePart.Text;

final class ConnectorValueText implements Iterator<ConnectorValuePart> {

	private static final String START = ReferenceText.START + Alias.GLOBAL + ReferenceForm.SEPARATOR;

	private final String text;

	private int position;

	ConnectorValueText(String text) {
		this.text = text;
	}

	@Override
	public boolean hasNext() {
		return position < text.length();
	}

	@Override
	public ConnectorValuePart next() {
		if (!hasNext()) {
			throw new NoSuchElementException();
		}
		int start = text.indexOf(START, position);
		if (start == position) {
			return reference();
		}
		int end = start < 0 ? text.length() : start;
		Text plain = new Text(text.substring(position, end));
		position = end;
		return plain;
	}

	private ConnectorValuePart reference() {
		int nameStart = position + START.length();
		int end = ReferenceText.endOf(text, position);
		if (end < 0) {
			position = text.length();
			return new Incorrect();
		}
		position = end;
		String name = text.substring(nameStart, end - 1);
		return Alias.hasIdForm(name) ? new GlobalVariable(name) : new Incorrect();
	}

}
