package io.opencelium.core.invoker.check;

import java.util.Objects;

import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.XmlElement;

sealed interface ParsedFile {

	record Tree(XmlElement root) implements ParsedFile {

		public Tree {
			Objects.requireNonNull(root, "root");
		}

	}

	record Refused(CheckError error) implements ParsedFile {

	}

}
